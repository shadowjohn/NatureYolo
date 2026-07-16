package tw.gis.natureapp.detector

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.net.ssl.HttpsURLConnection

class ModelStore(context: Context) {
    private val directory = File(context.filesDir, "models").apply { mkdirs() }

    fun model(filename: String): File = File(directory, validateFilename(filename))

    fun download(
        url: String,
        filename: String,
        expectedLength: Long,
        labels: List<String>,
        onProgress: (received: Long, total: Long) -> Unit,
    ): File {
        val final = model(filename)
        return replaceAtomically(final) { part ->
            val connection = URL(url).openConnection() as? HttpsURLConnection
                ?: throw IOException("模型網址必須使用 HTTPS")
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = true
                connection.connect()
                if (connection.responseCode !in 200..299) throw IOException("下載失敗：HTTP ${connection.responseCode}")
                val total = connection.contentLengthLong
                if (total <= 0) throw IOException("伺服器未提供有效的 Content-Length")
                validateLength(expectedLength, total)
                var received = 0L
                connection.inputStream.use { input ->
                    part.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            received += count
                            onProgress(received, total)
                        }
                    }
                }
                validateLength(expectedLength, received)
                YoloDetector(part.absolutePath, labels).use { }
            } finally {
                connection.disconnect()
            }
        }
    }

    companion object {
        @Throws(IOException::class)
        internal fun validateLength(expected: Long, actual: Long) {
            if (expected <= 0 || expected != actual) {
                throw IOException("模型檔案大小不符：預期 $expected，收到 $actual")
            }
        }

        internal fun replaceAtomically(final: File, writeAndValidate: (File) -> Unit): File {
            final.parentFile?.mkdirs()
            val part = File(final.parentFile, "${final.name}.part")
            part.delete()
            try {
                writeAndValidate(part)
                try {
                    Files.move(part.toPath(), final.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    throw IOException("裝置不支援安全的模型檔案替換")
                }
                return final
            } catch (error: Throwable) {
                part.delete()
                throw error
            }
        }

        internal fun validateFilename(filename: String): String {
            if (filename.isBlank() || filename == "." || filename == ".." || File(filename).name != filename) {
                throw IOException("模型檔名無效")
            }
            return filename
        }
    }
}
