package com.looplearn.player

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

object FolderScanner {
    private val SUPPORTED_EXTENSIONS = setOf(
        "mp3", "mp4", "m4a", "wav", "mkv", "aac", "flac", "ogg", "webm"
    )

    fun getFolderName(context: Context, treeUri: Uri): String {
        val dir = DocumentFile.fromTreeUri(context, treeUri)
        return dir?.name?.takeIf { it.isNotBlank() } ?: "未命名書櫃"
    }

    fun scanFolder(context: Context, treeUri: Uri): List<ScannedMediaFile> {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        if (!dir.exists() || !dir.isDirectory) return emptyList()

        val result = mutableListOf<ScannedMediaFile>()
        val children = dir.listFiles()
        for (doc in children) {
            if (!doc.isFile) continue
            val name = doc.name ?: continue
            if (name.startsWith(".")) continue
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext in SUPPORTED_EXTENSIONS) {
                result.add(
                    ScannedMediaFile(
                        fileUri = doc.uri.toString(),
                        displayName = name,
                        lastModified = doc.lastModified(),
                        fileSize = doc.length()
                    )
                )
            }
        }
        return result
    }
}
