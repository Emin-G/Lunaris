package studio.arite.lunaris.runtime

import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A file published by its maker, known by its size and hash (SHA-256 unless the maker only gives another). */
internal class Download(val id: String, val url: String, val size: Long, val hash: String, val algorithm: String = "SHA-256")

internal object Downloads {
    private const val TAG = "LunarisDownloads"

    /** Fetches [download] into [file] unless it is already there. Blocks; [onProgress] gets 0..1. */
    fun fetch(download: Download, file: File, onProgress: (Float) -> Unit) {
        if (matches(download, file)) return
        Log.i(TAG, "downloading ${download.url}")
        file.parentFile?.mkdirs()
        val connection = URL(download.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("${download.url}: HTTP ${connection.responseCode}")
            var done = 0L
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        onProgress((done.toFloat() / download.size).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (!matches(download, file)) {
            file.delete()
            throw IOException("${download.id} doesn't match the file its maker published")
        }
    }

    /** Reads a small text file, such as a list of what to download. */
    fun text(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("$url: HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun matches(download: Download, file: File) =
        file.length() == download.size && digest(file, download.algorithm) == download.hash

    fun sha256(file: File) = digest(file, "SHA-256")

    private fun digest(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
