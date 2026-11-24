package com.voiceagent.mobile.tts

import android.content.Context
import java.io.File

/** Plays mapped prompts from WAV recordings, with no synthesis or network access. */
class PrerecordedTtsEngine(private val roots: List<File>) : TtsEngine {
    constructor(context: Context) : this(PrerecordedTtsEngine.directories(context))

    override val id: String = "recorded"

    override fun initialize(language: String): Boolean {
        val code = TtsLanguages.code(language)
        return roots.any { File(it, code).isDirectory }
    }

    override fun synthesize(text: String, language: String): TtsResult {
        val entry = TtsPhraseCatalog.forText(text, language)
            ?: return TtsResult.failure("no recording mapped to this phrase")
        val file = resolve(language, entry.fileName)
            ?: return TtsResult.failure("missing recording ${entry.fileName}")
        return try {
            TtsResult.success(WavDecoder.decode(file.readBytes()))
        } catch (e: Exception) {
            TtsResult.failure("cannot decode ${entry.fileName}: ${e.message ?: "unknown error"}")
        }
    }

    override fun stop() = Unit

    override fun release() = Unit

    private fun resolve(language: String, fileName: String): File? {
        val code = TtsLanguages.code(language)
        return roots.map { File(File(it, code), fileName) }.firstOrNull { it.isFile }
    }

    companion object {
        /** Internal files survive uninstall; external files are convenient for adb push. */
        fun directories(context: Context): List<File> = listOfNotNull(
            File(context.applicationContext.filesDir, "tts"),
            context.getExternalFilesDir("tts"),
        )

        fun installedCount(context: Context, language: String): Int {
            val code = TtsLanguages.code(language)
            val dirs = directories(context)
            return TtsPhraseCatalog.entries(code).count { entry ->
                dirs.any { File(File(it, code), entry.fileName).isFile }
            }
        }
    }
}
