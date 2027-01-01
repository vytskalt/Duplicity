package duplicity.app.svc

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.util.Log
import duplicity.app.Duplicity
import duplicity.app.DuplicityClient
import duplicity.app.RelayHistoryStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

fun isPackageValid(ctx: Context, packageName: String): Boolean {
    val uid = Binder.getCallingUid()
    val packages = ctx.packageManager.getPackagesForUid(uid) ?: return false
    return packages.any { it == packageName }
}

fun readPlayCoreVersion(request: Bundle): DuplicityClient.PlayCoreVersion? {
    val major = request.getInt("playcore.integrity.version.major", -1)
    val minor = request.getInt("playcore.integrity.version.minor", -1)
    val patch = request.getInt("playcore.integrity.version.patch", -1)
    if (major == -1 || minor == -1 || patch == -1) {
        return null
    }
    return DuplicityClient.PlayCoreVersion(major, minor, patch)
}

enum class RelayResult {
    OK,
    INTERNAL_ERROR,
    NETWORK_ERROR,
    INVALID_CLOUD_PROJECT_ID,
    TOO_MANY_REQUESTS
}

private const val ERROR_NETWORK = "network_error"
private const val ERROR_PROTOCOL = "protocol_error"
private const val ERROR_UNCAUGHT = "uncaught_exception"

suspend fun runRelayTask(
    ctx: Context,
    name: String,
    event: RelayHistoryStorage.Event,
    task: suspend () -> String?
): RelayResult {
    val app = ctx.applicationContext as Duplicity

    suspend fun finish(row: RelayHistoryStorage.Row) {
        withContext(Dispatchers.IO) {
            app.historyStorage.insertRow(row)
            app.markHistoryUpdate()
        }
    }

    val progress = ProgressDisplay(ctx, event)
    progress.show()

    var resultToken: String?
    try {
        resultToken = task()
    } catch (e: Exception) {
        val errorCode: String
        val errorMessage: String
        val relayResult: RelayResult
        when (e) {
            is IOException -> {
                Log.e(Duplicity.TAG, "$name io error", e)
                errorCode = ERROR_NETWORK
                errorMessage = e.message.toString()
                relayResult = RelayResult.NETWORK_ERROR
            }

            is DuplicityClient.ProtocolException -> {
                Log.e(Duplicity.TAG, "$name protocol error", e)
                errorCode = ERROR_PROTOCOL
                errorMessage = e.message.toString()
                relayResult = RelayResult.INTERNAL_ERROR
            }

            is DuplicityClient.UserException -> {
                Log.e(Duplicity.TAG, "$name user error", e)
                errorCode = e.errorCode
                errorMessage = e.errorMessage
                relayResult = when (e.errorCode) {
                    DuplicityClient.ERROR_INVALID_CLOUD_PROJECT_ID -> RelayResult.INVALID_CLOUD_PROJECT_ID
                    DuplicityClient.ERROR_TOO_MANY_REQUESTS -> RelayResult.TOO_MANY_REQUESTS
                    else -> RelayResult.INTERNAL_ERROR
                }
            }

            else -> {
                Log.e(Duplicity.TAG, "$name internal error", e)
                errorCode = ERROR_UNCAUGHT
                errorMessage = "${e.javaClass.simpleName}: ${e.message}"
                relayResult = RelayResult.INTERNAL_ERROR
            }
        }

        progress.finishError(errorMessage)
        finish(
            RelayHistoryStorage.Row(
                event = event,
                isSuccess = false,
                resultToken = null,
                errorCode = errorCode,
                errorMessage = errorMessage,
            )
        )
        return relayResult
    }

    progress.finishSuccess()
    finish(
        RelayHistoryStorage.Row(
            event = event,
            isSuccess = true,
            resultToken = resultToken,
            errorCode = null,
            errorMessage = null,
        )
    )
    return RelayResult.OK
}