package com.erikraft.soundstickers

import android.content.Context
import java.io.File
import java.text.Normalizer
import java.util.Locale

/** Local, permission-free storage for the rendered clip and its exports. */
internal object ClipFiles {
    private const val SHARE_DIRECTORY = "shared"

    fun shareDirectory(context: Context): File {
        val directory = File(context.cacheDir, SHARE_DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Não foi possível criar o diretório temporário.")
        }
        return directory
    }

    fun newClipFile(context: Context, displayName: String): File {
        val baseName = sanitizedBaseName(displayName)
        return File(
            shareDirectory(context),
            "$baseName-${System.currentTimeMillis()}.mp4"
        )
    }

    fun cleanupExpired(context: Context, ttlMs: Long) {
        val directory = File(context.cacheDir, SHARE_DIRECTORY)
        val cutoff = System.currentTimeMillis() - ttlMs
        directory.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) file.delete()
        }
    }

    fun sanitizedBaseName(displayName: String): String {
        val withoutExtension = displayName.substringBeforeLast('.', displayName)
        val normalized = Normalizer.normalize(withoutExtension, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-', '_')
            .take(48)
        return normalized.ifBlank { "erikraft-sound-clip" }
    }

    fun suggestedFileName(displayName: String): String =
        sanitizedBaseName(displayName) + "-com-som.mp4"
}
