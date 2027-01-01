package duplicity.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class DuplicityClient(val baseUrl: String, val authKey: String) {
    companion object {
        //const val ERROR_UNAUTHORIZED = "unauthorized"
        const val ERROR_BAD_REQUEST = "bad_request"
        //const val ERROR_INTERNAL_ERROR = "internal_error"
        //const val ERROR_OTHER = "other"

        //const val ERROR_APP_NOT_INSTALLED = "app_not_installed"
        const val ERROR_INVALID_CLOUD_PROJECT_ID = "invalid_cloud_project_id"
        const val ERROR_TOO_MANY_REQUESTS = "too_many_requests"
    }

    private data class HttpResponse(val code: Int, val body: JSONObject)

    class ProtocolException(
        message: String? = null,
        cause: Throwable? = null,
    ) : Exception(message, cause)

    class UserException(
        val errorCode: String,
        val errorMessage: String,
    ) : Exception("duplicity error code ${errorCode}: $errorMessage")

    data class PlayCoreVersion(val major: Int, val minor: Int, val patch: Int) {
        override fun toString(): String = "$major.$minor.$patch"
    }

    private fun putVer(ver: PlayCoreVersion, obj: JSONObject) {
        val verObj = JSONObject()
        verObj.put("major", ver.major)
        verObj.put("minor", ver.minor)
        verObj.put("patch", ver.patch)
        obj.put("playCoreVersion", verObj)
    }

    private suspend fun doHttpRequest(path: String, method: String, payload: JSONObject? = null): HttpResponse =
        withContext(Dispatchers.IO) {
            val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer $authKey")
                if (payload != null) {
                    val payloadStr = payload.toString().toByteArray()
                    conn.setFixedLengthStreamingMode(payloadStr.size)
                    conn.getOutputStream().use { it.write(payloadStr) }
                }

                val code = conn.responseCode // this fires the request
                val isOk = code in 200..299
                val stream = if (isOk) conn.inputStream else conn.errorStream

                if (stream == null) {
                    throw ProtocolException("Server responded with no body")
                }

                val resp = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val obj: JSONObject
                try {
                    obj = JSONObject(resp)

                    val type = obj.getString("type")
                    if (type == "error") {
                        val code = obj.getString("errorCode")
                        val message = obj.getString("errorMessage")

                        when (code) {
                            ERROR_BAD_REQUEST -> throw ProtocolException("Server responded with bad request: $message")
                        }

                        throw UserException(code, message)
                    }
                } catch (e: JSONException) {
                    throw ProtocolException(cause = e)
                }

                HttpResponse(code, obj)
            } finally {
                conn.disconnect()
            }
        }


    /**
     * @throws [IOException]
     * @throws [ProtocolException]
     */
    suspend fun ping(): String = withContext(Dispatchers.IO) {
        val resp = doHttpRequest("/ping", "GET")
        try {
            resp.body.getString("message")
        } catch (e: JSONException) {
            throw ProtocolException(cause = e)
        }
    }

    /**
     * @throws [IOException]
     * @throws [ProtocolException]
     * @throws [UserException]
     */
    suspend fun requestClassicToken(
        packageName: String,
        nonceB64: String,
        cloudProjectId: Long?,
        playCoreVersion: PlayCoreVersion,
    ): String = withContext(Dispatchers.IO) {
        val req = JSONObject()
        req.put("packageName", packageName)
        req.put("nonceB64", nonceB64)
        if (cloudProjectId != null) {
            req.put("cloudProjectId", cloudProjectId.toString())
        }
        putVer(playCoreVersion, req)

        val resp = doHttpRequest("/integrity-classic-token", "POST", req)
        if (resp.code != 200) {
            throw ProtocolException("Expected status 200 from integrity classic, got ${resp.code}: ${resp.body}")
        }

        try {
            resp.body.getString("token")
        } catch (e: JSONException) {
            throw ProtocolException(cause = e)
        }
    }

    /**
     * @throws [IOException]
     * @throws [ProtocolException]
     * @throws [UserException]
     */
    suspend fun warmupStandardToken(
        packageName: String,
        cloudProjectId: Long,
        playCoreVersion: PlayCoreVersion,
        webViewRequestMode: Int,
    ): Unit = withContext(Dispatchers.IO) {
        val req = JSONObject()
        req.put("packageName", packageName)
        req.put("cloudProjectId", cloudProjectId.toString())
        putVer(playCoreVersion, req)
        req.put("webViewRequestMode", webViewRequestMode)

        doHttpRequest("/integrity-standard-warmup", "POST", req)
    }

    /**
     * @throws [IOException]
     * @throws [ProtocolException]
     * @throws [UserException]
     */
    suspend fun requestStandardToken(
        packageName: String,
        cloudProjectId: Long,
        playCoreVersion: PlayCoreVersion,
        webViewRequestMode: Int,
        requestHash: String,
        verdictOptOut: List<Int>,
    ): String = withContext(Dispatchers.IO) {
        val req = JSONObject()
        req.put("packageName", packageName)
        req.put("cloudProjectId", cloudProjectId.toString())
        putVer(playCoreVersion, req)
        req.put("webViewRequestMode", webViewRequestMode)
        req.put("requestHash", requestHash)
        req.put("verdictOptOut", JSONArray(verdictOptOut))

        val resp = doHttpRequest("/integrity-standard-token", "POST", req)
        try {
            resp.body.getString("token")
        } catch (e: JSONException) {
            throw ProtocolException(cause = e)
        }
    }
}
