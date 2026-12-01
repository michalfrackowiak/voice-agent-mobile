package com.voiceagent.mobile.speech

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/** Manages on-device Vosk models. No model is bundled with the APK. */
object SpeechModelManager {
    data class Status(val language: String, val installed: Boolean, val path: String)

    private const val PL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-pl-0.22.zip"
    private const val EN_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    private val downloadsInProgress = ConcurrentHashMap.newKeySet<String>()

    fun status(context: Context, language: String): Status {
        val path = modelPath(context, language)
        return Status(language, File(path).listFiles()?.isNotEmpty() == true, path)
    }

    fun modelPath(context: Context, language: String): String =
        File(modelsDir(context), normalized(language)).absolutePath

    fun isInstalled(context: Context, language: String): Boolean =
        status(context, language).installed

    /** Process-wide download state, so a recreated screen cannot restart an in-flight download. */
    fun isDownloading(language: String): Boolean = normalized(language) in downloadsInProgress

    /** Removes a downloaded model; the next call reports it as missing. */
    fun delete(context: Context, language: String) {
        runCatching { File(modelPath(context, language)).deleteRecursively() }
    }

    fun urlFor(language: String): String = when (normalized(language)) {
        "pl" -> PL_URL
        "en" -> EN_URL
        else -> throw IllegalArgumentException("unsupported language: $language")
    }

    /** Downloads a model zip and extracts it into the app-private models directory. */
    fun download(context: Context, language: String, onProgress: (download: Long, total: Long) -> Unit) {
        val lang = normalized(language)
        check(downloadsInProgress.add(lang)) { "$lang model download already in progress" }
        var connection: HttpURLConnection? = null
        val target = File(modelsDir(context), lang)
        val archive = File(context.cacheDir, "vosk-$lang.zip")
        try {
            connection = (URL(urlFor(lang)).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
            }
            connection.inputStream.use { input ->
                FileOutputStream(archive).use { output ->
                    val total = connection.contentLengthLong.coerceAtLeast(0)
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
            installFromZip(archive, target)
        } finally {
            downloadsInProgress.remove(lang)
            connection?.disconnect()
            runCatching { archive.delete() }
        }
    }

    private fun installFromZip(archive: File, target: File) {
        val staging = File(target.parentFile, "${target.name}-staging-${System.currentTimeMillis()}")
        ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val destination = File(staging, entry.name)
                val canonicalRoot = staging.canonicalPath + File.separator
                require(destination.canonicalPath.startsWith(canonicalRoot)) { "unsafe model archive path" }
                if (entry.isDirectory) {
                    destination.mkdirs()
                } else {
                    destination.parentFile?.mkdirs()
                    FileOutputStream(destination).use { copy(zip, it) }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        // Vosk archives contain one top-level model folder; flatten it if needed.
        val content = staging.listFiles() ?: error("empty model archive")
        val installed = if (content.size == 1 && content[0].isDirectory) content[0] else staging
        if (target.exists()) target.deleteRecursively()
        require(installed.renameTo(target)) { "could not install model to ${target.absolutePath}" }
        if (installed != staging && staging.exists()) staging.deleteRecursively()
    }

    private fun copy(input: InputStream, output: FileOutputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
    }

    private fun modelsDir(context: Context): File =
        File(context.applicationContext.filesDir, "stt").apply { mkdirs() }

    private fun normalized(language: String): String = when (language.lowercase()) {
        "pl", "pl-pl", "polish" -> "pl"
        "en", "en-us", "english" -> "en"
        else -> throw IllegalArgumentException("unsupported language: $language")
    }
}
