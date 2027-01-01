package duplicity.app.svc

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import android.util.Base64
import android.util.Log
import android.widget.Toast
import com.google.android.play.core.integrity.protocol.IIntegrityService
import com.google.android.play.core.integrity.protocol.IIntegrityServiceCallback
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

class ClassicIntegrityService : Service() {
    companion object {
        // https://developer.android.com/google/play/integrity/reference/com/google/android/play/core/integrity/model/IntegrityErrorCode.html
        private const val SUCCESS = 0
        private const val API_NOT_AVAILABLE = -1
        private const val NETWORK_ERROR = -3
        private const val APP_UID_MISMATCH = -7
        private const val TOO_MANY_REQUESTS = -8
        private const val NONCE_TOO_SHORT = -10
        private const val NONCE_TOO_LONG = -11
        private const val CLOUD_PROJECT_NUMBER_IS_INVALID = -16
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

    private val binder = object : IIntegrityService.Stub() {
        override fun requestIntegrityToken(
            request: Bundle,
            callback: IIntegrityServiceCallback
        ) {
            Log.d(Duplicity.TAG, "Handling IIntegrityService.requestIntegrityToken")

            val tokenSid = request.getLong("request.token.sid", 0)

            fun respondError(code: Int) {
                callback.onRequestIntegrityToken(
                    Bundle().apply {
                        putInt("error", code)
                        putBoolean("is.error.remediable", false)
                        putLong("request.token.sid", tokenSid)
                    }
                )
            }

            val packageName = request.getString("package.name")
            val playCoreVersion = readPlayCoreVersion(request)
            val cloudProjectId = request.getLong("cloud.prj", -1)
            val nonce = request.getByteArray("nonce")

            if (packageName == null || playCoreVersion == null || nonce == null) {
                respondError(INTERNAL_ERROR)
                return
            }

            if (nonce.size < 16) {
                respondError(NONCE_TOO_SHORT)
                return
            }
            if (nonce.size > 500) {
                respondError(NONCE_TOO_LONG)
                return
            }

            if (!isPackageValid(this@ClassicIntegrityService, packageName)) {
                respondError(APP_UID_MISMATCH)
                return
            }
            val nonceB64 = Base64.encodeToString(nonce, Base64.DEFAULT)

            val event = RelayHistoryStorage.Event(
                createdAt = System.currentTimeMillis(),
                type = RelayHistoryStorage.EventType.CLASSIC_TOKEN,
                packageName = packageName,
                cloudProjectId = if (cloudProjectId != -1L) cloudProjectId else null,
                playCoreVersion = playCoreVersion,
                webviewRequestMode = null,
                cacheLevel = null,
                verdictOptOut = listOf(),
                nonce = nonceB64
            )

            val prefs = UserPrefs(this@ClassicIntegrityService)
            if (!prefs.isServerEnabled) {
                ProgressDisplay(this@ClassicIntegrityService, event).showServerNotConfigured()
                respondError(API_NOT_AVAILABLE)
                return
            }

            serviceScope.launch {
                val result = runRelayTask(
                    ctx = this@ClassicIntegrityService,
                    name = "IIntegrityService.requestIntegrityToken",
                    event = event,
                ) {
                    val server = DuplicityClient(prefs.baseUrl, prefs.authKey)
                    val token = server.requestClassicToken(
                        packageName = packageName,
                        nonceB64 = nonceB64,
                        cloudProjectId = if (cloudProjectId != -1L) cloudProjectId else null,
                        playCoreVersion = playCoreVersion,
                    )

                    Log.d(Duplicity.TAG, "IIntegrityService.requestIntegrityToken success")
                    callback.onRequestIntegrityToken(Bundle().apply {
                        putInt("error", SUCCESS)
                        putString("token", token)
                        putLong("request.token.sid", tokenSid)
                    })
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

        override fun requestDialog(
            request: Bundle,
            callback: IRequestDialogCallback
        ) {
            Log.w(Duplicity.TAG, "IIntegrityService.requestDialog is not yet implemented")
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