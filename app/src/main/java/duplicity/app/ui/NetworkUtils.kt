package duplicity.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.InetAddresses
import android.os.Build
import android.util.Log
import duplicity.app.Duplicity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.MalformedURLException
import java.net.URISyntaxException
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel

fun isValidBaseUrl(url: String): Boolean {
    if (url.isEmpty()) return true
    try {
        val uri = URL(url).toURI()
        return uri.scheme == "http" || uri.scheme == "https"
    } catch (_: MalformedURLException) {
        return false
    } catch (_: URISyntaxException) {
        return false
    }
}

private fun isLocalNetworkBlocked(ctx: Context): Boolean {
    return Build.VERSION.SDK_INT >= 37 &&
            ctx.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
}

suspend fun checkUrlBlocked(ctx: Context, urlStr: String): Boolean {
    var url: URL
    try {
        url = URL(urlStr)
    } catch (_: MalformedURLException) {
        return false
    }
    if (!isLocalNetworkBlocked(ctx) || !InetAddresses.isNumericAddress(url.host)) {
        return false
    }

    val target = InetAddresses.parseNumericAddress(url.host)
    return withContext(Dispatchers.IO) {
        DatagramChannel.open().use { ch ->
            Log.i(Duplicity.TAG, "Probing $target for local network block")
            ch.connect(InetSocketAddress(target, 9))
            try {
                ch.write(ByteBuffer.wrap(byteArrayOf(0)))
                false
            } catch (e: IOException) {
                if (e.message?.contains("Operation not permitted") == true) {
                    Log.i(Duplicity.TAG, "$target is blocked")
                    true
                } else {
                    Log.i(Duplicity.TAG, "$target is not blocked")
                    false
                }
            }
        }
    }
}
