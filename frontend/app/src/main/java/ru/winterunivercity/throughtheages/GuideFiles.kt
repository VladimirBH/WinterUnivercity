package ru.winterunivercity.throughtheages

import android.content.Context
import android.net.Uri
import android.util.Log
import io.github.sceneview.loaders.ModelLoader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class GuideFiles(context: Context) {
    private val app = context.applicationContext
    val origins = when {
        BuildConfig.BACKEND_URL.isNotEmpty() -> listOf(BuildConfig.BACKEND_URL)
        BuildConfig.DEBUG -> listOf("http://127.0.0.1:8080", "http://10.0.2.2:8080")
        else -> emptyList()
    }

    fun <T> request(origin: String, path: String, read: (InputStream) -> T): T {
        if (!isGuidePath(path)) throw IOException("Invalid catalog path")
        val connection = URL("$origin$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 2_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            return connection.inputStream.use(read)
        } finally {
            connection.disconnect()
        }
    }

    fun cached(origin: String, path: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest("$origin$path".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(app.cacheDir, "guide/$key")
    }

    fun cache(file: File, write: (File) -> Unit) {
        try {
            val directory = checkNotNull(file.parentFile)
            directory.mkdirs()
            val temporary = File.createTempFile("download-", ".tmp", directory)
            try {
                write(temporary)
                if (!temporary.renameTo(file)) throw IOException("Could not save guide cache")
            } finally {
                temporary.delete()
            }
        } catch (error: IOException) {
            Log.d("GuideFiles", "Could not cache guide data", error)
        }
    }

    fun bundledMedia(path: String): String? {
        if (!isGuideMedia(path)) return null
        val relative = Uri.decode(path.removePrefix("/media/"))
        val asset = "guide-media/" + if ('/' in relative) relative else "backend/media/$relative"
        return try {
            app.assets.open(asset).close()
            asset
        } catch (_: IOException) {
            null
        }
    }

    fun downloadedMedia(path: String, limit: Long, signature: ByteArray? = null): File? {
        if (!isGuideMedia(path)) return null
        for (origin in origins) {
            val file = cached(origin, path)
            if (!file.isFile) {
                cache(file) { temporary ->
                    request(origin, path) { input ->
                        temporary.outputStream().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > limit) throw IOException("Guide media exceeds size limit")
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    if (signature != null && temporary.inputStream().use {
                            !it.readNBytesCompat(signature.size).contentEquals(signature)
                        }) throw IOException("Unexpected guide media type")
                }
            }
            if (file.isFile) return file
        }
        return null
    }
}

internal fun isGuidePath(path: String): Boolean {
    val decoded = Uri.decode(path)
    return path.startsWith('/') && !decoded.startsWith("//") &&
        decoded.none { it == '\\' || it == '?' || it == '#' || it.isISOControl() } &&
        decoded.split('/').none { it == "." || it == ".." }
}

internal fun isGuideMedia(path: String) = path.startsWith("/media/") && isGuidePath(path)

private fun InputStream.readNBytesCompat(length: Int): ByteArray {
    val bytes = ByteArray(length)
    var offset = 0
    while (offset < length) {
        val count = read(bytes, offset, length - offset)
        if (count < 0) break
        offset += count
    }
    return bytes.copyOf(offset)
}

internal suspend fun ModelLoader.loadGuideModel(context: Context, model: ChurchModel) =
    loadModelInstance(withContext(Dispatchers.IO) {
        val files = GuideFiles(context)
        files.bundledMedia(model.url)
            ?: files.downloadedMedia(model.url, 64L * 1024 * 1024, "glTF".toByteArray())?.let { Uri.fromFile(it).toString() }
            ?: throw IOException("Guide model unavailable")
    }, resourceResolver = { throw IOException("Guide GLB must embed its resources") })
