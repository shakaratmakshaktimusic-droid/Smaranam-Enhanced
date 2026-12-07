package com.example.assistant

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Downloads the optional on-device language model outside the APK. */
class LocalAssistantModelStore(context: Context) {
    private val appContext = context.applicationContext

    val modelFile: File
        get() = File(appContext.filesDir, MODEL_FILE_NAME)

    val isInstalled: Boolean
        get() = modelFile.isFile && modelFile.length() in MIN_MODEL_BYTES..MAX_MODEL_BYTES

    suspend fun download(onProgress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val destination = modelFile
        val partial = File(appContext.filesDir, "$MODEL_FILE_NAME.part")
        partial.delete()

        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Krishna-Smaranam-Android")
        }

        try {
            connection.connect()
            val response = connection.responseCode
            check(response in 200..299) { "Model download failed (HTTP $response)." }

            // Hugging Face may redirect to its own CDN, but never permit an HTTP downgrade
            // or an unexpected third-party host for executable model data.
            val finalUri = runCatching { connection.url.toURI() }.getOrNull()
                ?: throw IllegalStateException("The model download returned an invalid URL.")
            val finalHost = finalUri.host?.lowercase().orEmpty()
            check(finalUri.scheme.equals("https", ignoreCase = true) &&
                (finalHost == "huggingface.co" || finalHost.endsWith(".huggingface.co") ||
                    finalHost == "hf.co" || finalHost.endsWith(".hf.co"))
            ) { "The model download redirected to an untrusted destination." }

            val expected = connection.contentLengthLong.coerceAtLeast(0L)
            if (expected > 0L) {
                check(expected in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                    "Unexpected model size (${expected / (1024 * 1024)} MB). Download cancelled."
                }
            }

            var downloaded = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(partial.outputStream()).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        check(downloaded + count <= MAX_MODEL_BYTES) {
                            "The model exceeded the maximum allowed download size. Download cancelled."
                        }
                        output.write(buffer, 0, count)
                        downloaded += count
                        onProgress(downloaded, expected)
                    }
                    output.flush()
                }
            }

            check(downloaded in MIN_MODEL_BYTES..MAX_MODEL_BYTES) {
                "Downloaded model size is invalid (${downloaded / (1024 * 1024)} MB)."
            }
            if (expected > 0L) {
                check(downloaded == expected) { "Model download was incomplete. Please retry." }
            }

            // Keep an existing valid model until the new file has passed all size checks.
            val backup = File(appContext.filesDir, "$MODEL_FILE_NAME.previous")
            backup.delete()
            val hadPrevious = destination.isFile && destination.renameTo(backup)
            check(!destination.exists() || hadPrevious) {
                "Could not safely replace the existing model file."
            }
            if (!partial.renameTo(destination)) {
                if (hadPrevious) backup.renameTo(destination)
                throw IllegalStateException("Could not finalize the downloaded model.")
            }
            backup.delete()
            check(destination.isFile && destination.length() == downloaded) {
                "The saved model file failed its final integrity check."
            }
            destination
        } catch (error: Throwable) {
            partial.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val MODEL_FILE_NAME = "qwen3_0.6b_int4.litertlm"
        const val MODEL_DOWNLOAD_MB = 328
        const val MODEL_URL =
            "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
        private const val MIN_MODEL_BYTES = 300L * 1024L * 1024L
        private const val MAX_MODEL_BYTES = 400L * 1024L * 1024L
    }
}
