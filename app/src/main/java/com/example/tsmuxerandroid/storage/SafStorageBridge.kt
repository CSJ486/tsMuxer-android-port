package com.example.tsmuxerandroid.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.example.tsmuxerandroid.model.InputMediaFile
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Bridges Android Storage Access Framework (SAF) URIs directly to native C++
 * via `androidfd://<fd>/<filename>` paths so multi-GB media files are NEVER
 * duplicated into cache.
 */
object SafStorageBridge {

    class FdLease(
        val nativePath: String,
        private val pfd: ParcelFileDescriptor
    ) : Closeable {
        override fun close() {
            try {
                pfd.close()
            } catch (_: IOException) {
            }
        }
    }

    fun takePersistablePermission(context: Context, uri: Uri, writable: Boolean) {
        val flags = if (writable) {
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        } else {
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        }
        try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            // Some transient document providers do not grant persistable permissions
        }
    }

    fun queryInputMediaFile(context: Context, uri: Uri): InputMediaFile {
        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "media_file"
        var sizeBytes = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx)
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        }
        val mime = try {
            context.contentResolver.getType(uri)
        } catch (_: Exception) {
            null
        }
        return InputMediaFile(
            uriString = uri.toString(),
            displayName = displayName,
            sizeBytes = sizeBytes,
            mimeType = mime
        )
    }

    fun sanitizeDisplayName(name: String): String {
        // Strip path separators & control characters while preserving Unicode, spaces, and extension.
        val cleaned = name.replace(Regex("[/\\\\\\x00-\\x1F]"), "_").trim()
        return cleaned.ifEmpty { "media.bin" }
    }

    fun openReadLease(context: Context, uri: Uri, displayName: String): FdLease {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("Cannot open read descriptor for $displayName ($uri)")
        val safeName = sanitizeDisplayName(displayName)
        return FdLease("androidfd://${pfd.fd}/$safeName", pfd)
    }

    fun openWriteLease(context: Context, uri: Uri, displayName: String): FdLease {
        val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
            ?: context.contentResolver.openFileDescriptor(uri, "w")
            ?: throw IOException("Cannot open write descriptor for $displayName ($uri)")
        val safeName = sanitizeDisplayName(displayName)
        return FdLease("androidfd://${pfd.fd}/$safeName", pfd)
    }

    fun getTempRootDir(context: Context): File {
        val base = context.getExternalFilesDir("tsmuxer_temp") ?: File(context.cacheDir, "tsmuxer_temp")
        if (!base.exists()) {
            base.mkdirs()
        }
        return base
    }

    fun getAvailableBytes(dir: File): Long {
        if (!dir.exists()) dir.mkdirs()
        return try {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes
        } catch (_: Throwable) {
            -1L
        }
    }

    fun clearTempDir(context: Context): Long {
        val root = getTempRootDir(context)
        val freed = directorySize(root)
        root.listFiles()?.forEach { it.deleteRecursively() }
        return freed
    }

    fun directorySize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        var sum = 0L
        file.listFiles()?.forEach { sum += directorySize(it) }
        return sum
    }

    /**
     * Copies a staged local directory (e.g., BDMV/AVCHD/Demux output) into a
     * user-selected SAF DocumentFile tree, preserving exact directory hierarchy.
     */
    fun copyDirectoryToSafTree(
        context: Context,
        sourceDir: File,
        targetTreeUri: Uri,
        subFolderName: String? = null,
        onFileCopied: (String) -> Unit = {}
    ): DocumentFile {
        val rootTree = DocumentFile.fromTreeUri(context, targetTreeUri)
            ?: throw IOException("Invalid output folder URI: $targetTreeUri")

        val destRoot = if (!subFolderName.isNullOrBlank()) {
            rootTree.findFile(subFolderName)?.takeIf { it.isDirectory }
                ?: rootTree.createDirectory(subFolderName)
                ?: throw IOException("Failed to create folder '$subFolderName' in selected destination.")
        } else {
            rootTree
        }

        copyRecursive(context, sourceDir, destRoot, onFileCopied)
        return destRoot
    }

    private fun copyRecursive(
        context: Context,
        src: File,
        destDir: DocumentFile,
        onFileCopied: (String) -> Unit
    ) {
        val children = src.listFiles() ?: return
        val buffer = ByteArray(1024 * 1024) // 1 MB streaming buffer
        for (child in children) {
            if (child.isDirectory) {
                val sub = destDir.findFile(child.name)?.takeIf { it.isDirectory }
                    ?: destDir.createDirectory(child.name)
                    ?: throw IOException("Cannot create subfolder ${child.name}")
                copyRecursive(context, child, sub, onFileCopied)
            } else if (child.isFile) {
                val existing = destDir.findFile(child.name)
                existing?.delete()
                val mime = guessMime(child.name)
                val doc = destDir.createFile(mime, child.name)
                    ?: throw IOException("Cannot create output file ${child.name}")
                context.contentResolver.openOutputStream(doc.uri, "w")?.use { out ->
                    FileInputStream(child).use { input ->
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                } ?: throw IOException("Failed to open output stream for ${child.name}")
                onFileCopied(child.name)
            }
        }
    }

    private fun guessMime(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "ts" -> "video/mp2t"
            "m2ts", "mts" -> "video/mp2t"
            "bdmv", "clpi", "mpls", "mpl" -> "application/octet-stream"
            "ac3", "eac3" -> "audio/ac3"
            "dts" -> "audio/vnd.dts"
            "aac" -> "audio/aac"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "sup" -> "application/octet-stream"
            "meta", "txt", "log" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Unknown size"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
