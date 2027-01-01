package duplicity.app.ui

import android.content.Context
import android.net.Uri
import duplicity.apkverifier.ApkVerificationReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

suspend fun verifyApk(ctx: Context, uri: Uri): ApkVerificationReport = withContext(Dispatchers.IO) {
    val file = copyUriToCache(ctx, uri)
    try {
        ApkVerificationReport.createReport(file)
    } finally {
        file.delete()
    }
}

private suspend fun copyUriToCache(ctx: Context, uri: Uri): File = withContext(Dispatchers.IO) {
    val randomName = "verify_${System.currentTimeMillis()}"
    val outFile = File(ctx.cacheDir, randomName)

    ctx.contentResolver.openInputStream(uri).use { input ->
        if (input == null) {
            throw IOException("Provider crashed")
        }
        outFile.outputStream().use { output -> input.copyTo(output) }
    }

    outFile
}