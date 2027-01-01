package duplicity.app.svc

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import com.google.android.play.core.integrity.protocol.IExpressIntegrityService
import com.google.android.play.core.integrity.protocol.IExpressIntegrityServiceCallback
import com.google.android.play.core.integrity.protocol.IRequestDialogCallback
import duplicity.app.Duplicity
import duplicity.app.DuplicityClient
import duplicity.app.RelayHistoryStorage
import duplicity.app.UserPrefs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ThreadLocalRandom

class ExpressIntegrityService : Service() {
    companion object {
        // https://developer.android.com/google/play/integrity/reference/com/google/android/play/core/integrity/model/StandardIntegrityErrorCode.html
        private const val SUCCESS = 0
        private const val API_NOT_AVAILABLE = -1
        private const val NETWORK_ERROR = -3
        private const val APP_UID_MISMATCH = -7
        private const val TOO_MANY_REQUESTS = -8
        private const val CLOUD_PROJECT_NUMBER_IS_INVALID = -16
        private const val REQUEST_HASH_TOO_LONG = -17
        private const val INTERNAL_ERROR = -100
    }

    private val serviceScope = CoroutineScope(
        SupervisorJob() +
                Dispatchers.IO.limitedParallelism(4) +
                CoroutineExceptionHandler { _, e -> Log.e(Duplicity.TAG, "unhandled", e) }
    )

    override fun onBind(intent: Intent): IBinder {
        return binder
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private val binder = object : IExpressIntegrityService.Stub() {
        override fun warmUpIntegrityToken(
            request: Bundle,
            callback: IExpressIntegrityServiceCallback
        ) {
            Log.d(Duplicity.TAG, "Handling IExpressIntegrityService.warmUpIntegrityToken")
            val tokenSid = request.getLong("request.token.sid", 0)

            fun respondError(code: Int) {
                callback.onWarmUpExpressIntegrityToken(
                    Bundle().apply {
                        putInt("error", code)
                        putBoolean("is.error.remediable", false)
                        putLong("request.token.sid", tokenSid)
                    }
                )
            }

            val packageName = request.getString("package.name")
            val cloudProjectId = request.getLong("cloud.prj")
            val playCoreVersion = readPlayCoreVersion(request)

            val webviewMode = request.getInt("webview.request.mode", 0)
            // sdk always sets 0 rn i think
            val cacheLevel = request.getInt("cache.level", 0)
            //val warmUpSid = request.getLong("warm.up.sid")

            if (packageName == null || cloudProjectId == 0L || playCoreVersion == null) {
                Log.d(Duplicity.TAG, "Invalid IExpressIntegrityService.warmUpIntegrityToken")
                respondError(INTERNAL_ERROR)
                return
            }

            if (!isPackageValid(this@ExpressIntegrityService, packageName)) {
                respondError(APP_UID_MISMATCH)
                return
            }

            val event = RelayHistoryStorage.Event(
                createdAt = System.currentTimeMillis(),
                type = RelayHistoryStorage.EventType.STANDARD_WARMUP,
                packageName = packageName,
                cloudProjectId = cloudProjectId,
                playCoreVersion = playCoreVersion,
                webviewRequestMode = webviewMode,
                cacheLevel = cacheLevel,
                verdictOptOut = listOf(),
                nonce = null
            )

            val prefs = UserPrefs(this@ExpressIntegrityService)
            if (!prefs.isServerEnabled) {
                ProgressDisplay(this@ExpressIntegrityService, event).showServerNotConfigured()
                respondError(API_NOT_AVAILABLE)
                return
            }

            serviceScope.launch {
                runRelayTask(
                    ctx = this@ExpressIntegrityService,
                    name = "IIntegrityService.requestIntegrityToken",
                    event = event,
                ) {
                    val prefs = UserPrefs(this@ExpressIntegrityService)
                    val server = DuplicityClient(prefs.baseUrl, prefs.authKey)
                    Log.d(Duplicity.TAG, "IExpressIntegrityService.warmUpIntegrityToken success")
                    server.warmupStandardToken(
                        packageName = packageName,
                        cloudProjectId = cloudProjectId,
                        playCoreVersion = playCoreVersion,
                        webViewRequestMode = webviewMode,
                    )
                    null
                }

                // even if it failed we return because warming up isn't necessary
                val response = Bundle().apply {
                    putInt("error", SUCCESS)
                    // gms also just creates random long locally
                    putLong("warm.up.sid", ThreadLocalRandom.current().nextLong())
                }
                callback.onWarmUpExpressIntegrityToken(response)
            }
        }

        override fun requestExpressIntegrityToken(
            request: Bundle,
            callback: IExpressIntegrityServiceCallback
        ) {
            Log.d(Duplicity.TAG, "Handling IExpressIntegrityService.requestExpressIntegrityToken")
            val tokenSid = request.getLong("request.token.sid", 0)

            fun respondError(code: Int) {
                callback.onRequestExpressIntegrityToken(
                    Bundle().apply {
                        putInt("error", code)
                        putBoolean("is.error.remediable", false)
                        putLong("request.token.sid", tokenSid)
                    }
                )
            }

            val packageName = request.getString("package.name")
            val cloudProjectId = request.getLong("cloud.prj")
            val playCoreVersion = readPlayCoreVersion(request)

            val webviewMode = request.getInt("webview.request.mode", 0)
            val cacheLevel = request.getInt("cache.level", 0)
            //val warmUpSid = request.getLong("warm.up.sid")
            val verdictOptOut = request.getIntegerArrayList("request.verdict.opt.out") ?: listOf<Int>()

            val requestHash = request.getString("nonce")
            if (packageName == null || cloudProjectId == 0L || playCoreVersion == null || requestHash == null) {
                Log.d(Duplicity.TAG, "Invalid IExpressIntegrityService.requestExpressIntegrityToken")
                respondError(INTERNAL_ERROR)
                return
            }

            if (requestHash.length > 500) {
                respondError(REQUEST_HASH_TOO_LONG)
                return
            }

            if (!isPackageValid(this@ExpressIntegrityService, packageName)) {
                respondError(APP_UID_MISMATCH)
                return
            }

            val event = RelayHistoryStorage.Event(
                createdAt = System.currentTimeMillis(),
                type = RelayHistoryStorage.EventType.STANDARD_TOKEN,
                packageName = packageName,
                cloudProjectId = cloudProjectId,
                playCoreVersion = playCoreVersion,
                webviewRequestMode = webviewMode,
                cacheLevel = cacheLevel,
                verdictOptOut = verdictOptOut,
                nonce = requestHash
            )

            val prefs = UserPrefs(this@ExpressIntegrityService)
            if (!prefs.isServerEnabled) {
                ProgressDisplay(this@ExpressIntegrityService, event).showServerNotConfigured()
                respondError(API_NOT_AVAILABLE)
                return
            }

            serviceScope.launch {
                val result = runRelayTask(
                    ctx = this@ExpressIntegrityService,
                    name = "IExpressIntegrityService.requestExpressIntegrityToken",
                    event = event,
                ) {
                    val server = DuplicityClient(prefs.baseUrl, prefs.authKey)
                    val token = server.requestStandardToken(
                        packageName = packageName,
                        cloudProjectId = cloudProjectId,
                        playCoreVersion = playCoreVersion,
                        webViewRequestMode = webviewMode,
                        requestHash = requestHash,
                        verdictOptOut = verdictOptOut,
                    )

                    Log.d(
                        Duplicity.TAG,
                        "IExpressIntegrityService.requestExpressIntegrityToken success"
                    )
                    val response = Bundle().apply {
                        putInt("error", SUCCESS)
                        putString("token", token)
                        putLong("request.token.sid", tokenSid)
                    }
                    callback.onRequestExpressIntegrityToken(response)
                    token
                }

                val code = when (result) {
                    RelayResult.OK -> return@launch
                    RelayResult.INTERNAL_ERROR -> INTERNAL_ERROR
                    RelayResult.NETWORK_ERROR -> NETWORK_ERROR
                    RelayResult.INVALID_CLOUD_PROJECT_ID -> CLOUD_PROJECT_NUMBER_IS_INVALID
                    RelayResult.TOO_MANY_REQUESTS -> TOO_MANY_REQUESTS
                }
                respondError(code)
            }
        }

        // noops
        override fun legacy3(callback: IExpressIntegrityServiceCallback) = Unit
        override fun legacy4(callback: IExpressIntegrityServiceCallback) = Unit

        override fun requestDialog(request: Bundle, callback: IRequestDialogCallback) {
            Log.w(Duplicity.TAG, "IExpressIntegrityService.requestDialog is not yet implemented")
            //val dialogType = request.getInt("dialog.intent.type", -1)
            callback.onRequestDialog(
                Bundle().apply {
                    putInt("error", API_NOT_AVAILABLE)
                    putBoolean("is.error.remediable", false)
                    putLong("request.token.sid", request.getLong("request.token.sid", 0))
                }
            )
        }
    }
}
