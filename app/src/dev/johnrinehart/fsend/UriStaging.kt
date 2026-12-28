package dev.johnrinehart.fsend

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import dev.johnrinehart.fsend.core.BridgeCodec
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

data class StagedBatch(
    val paths: List<String>,
    val items: List<TransferFileItem>,
)

internal object FileMetadata {
    fun describeDirectFiles(paths: List<String>): List<TransferFileItem> = paths.mapNotNull { raw ->
        val f = File(raw)
        if (!f.exists()) {
            null
        } else {
            TransferFileItem(
                label = f.name,
                sizeBytes = f.length(),
                openUri = FsendFileProvider.uriForFile(f).toString(),
                mimeType = FsendFileProvider.guessMimeType(f.name),
            )
        }
    }

    fun describePickedUris(context: Context, uris: List<Uri>): List<TransferFileItem> {
        val resolver = context.contentResolver
        return uris.mapIndexed { idx, uri ->
            val name = queryDisplayName(resolver, uri) ?: "item-${idx + 1}.bin"
            val size = querySize(resolver, uri)
            val mime = resolver.getType(uri) ?: FsendFileProvider.guessMimeType(name)
            TransferFileItem(
                label = name,
                sizeBytes = size,
                openUri = uri.toString(),
                mimeType = mime,
            )
        }
    }

    fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor
            ->
            val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (col >= 0 && cursor.moveToFirst()) cursor.getString(col) else null
        }

    private fun querySize(resolver: ContentResolver, uri: Uri): Long =
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val col = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (col >= 0 && cursor.moveToFirst() && !cursor.isNull(col)) cursor.getLong(col) else 0L
        } ?: 0L
}

object UriStaging {
    private const val COPY_BUFFER_BYTES = 64 * 1024

    fun stageUris(context: Context, sessionId: Long, uris: List<Uri>): StagedBatch {
        val stagingRoot = File(context.filesDir, "sent-staging")
        pruneOldStaging(stagingRoot, keepSessionId = sessionId)
        val sessionDir = File(stagingRoot, "session-$sessionId").apply { mkdirs() }

        val resolver = context.contentResolver
        val stagedPaths = ArrayList<String>(uris.size)
        val stagedItems = ArrayList<TransferFileItem>(uris.size)
        for ((idx, uri) in uris.withIndex()) {
            val rawName = FileMetadata.queryDisplayName(resolver, uri) ?: "item-${idx + 1}.bin"
            val cleanName = BridgeCodec.sanitizeFileName(rawName)
            val target = uniqueTarget(sessionDir, cleanName)
            copyUriToFile(resolver, uri, target)
            stagedPaths.add(target.absolutePath)
            val mime = resolver.getType(uri) ?: FsendFileProvider.guessMimeType(cleanName)
            stagedItems.add(
                TransferFileItem(
                    label = cleanName,
                    sizeBytes = target.length(),
                    openUri = FsendFileProvider.uriForFile(target).toString(),
                    mimeType = mime,
                )
            )
        }
        return StagedBatch(paths = stagedPaths, items = stagedItems)
    }

    fun exportToDownloads(
        context: Context,
        destDir: String,
        sourcePaths: List<String>,
    ): List<TransferFileItem> {
        val baseDir = if (destDir.isNotEmpty()) File(destDir) else null
        return sourcePaths.mapNotNull { rawPath ->
            val src = File(rawPath)
            if (src.isFile) publishSingleFile(context, baseDir, src) else null
        }
    }

    private fun pruneOldStaging(root: File, keepSessionId: Long) {
        val keepName = "session-$keepSessionId"
        root.listFiles()?.forEach { child ->
            if (child.name != keepName) {
                child.deleteRecursively()
            }
        }
    }

    private fun copyUriToFile(resolver: ContentResolver, uri: Uri, target: File) {
        val stream =
            resolver.openInputStream(uri) ?: throw IOException("Unable to open shared URI: $uri")
        stream.use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output, COPY_BUFFER_BYTES) }
        }
    }

    private fun resolveRelativeSubdir(baseDir: File?, src: File): String {
        val relParent =
            baseDir
                ?.let { base -> src.parentFile?.relativeToOrNull(base)?.invariantSeparatorsPath }
                .orEmpty()
        val segments =
            relParent
                .split('/')
                .filter { it.isNotEmpty() && it != "." && it != ".." }
                .map(BridgeCodec::sanitizeFileName)
        return if (segments.isEmpty()) "fsend" else "fsend/" + segments.joinToString("/")
    }

    private fun publishSingleFile(context: Context, baseDir: File?, src: File): TransferFileItem {
        val displayName = BridgeCodec.sanitizeFileName(src.name)
        val mime = FsendFileProvider.guessMimeType(displayName)
        val size = src.length()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return TransferFileItem(
                label = src.absolutePath,
                sizeBytes = size,
                openUri = FsendFileProvider.uriForFile(src).toString(),
                mimeType = mime,
            )
        }
        val relSubdir = resolveRelativeSubdir(baseDir, src)
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + relSubdir,
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        val itemUri = writeMediaStoreDownload(context.contentResolver, values, src)
        return if (itemUri != null) {
            TransferFileItem(
                label = "Downloads/$relSubdir/$displayName",
                sizeBytes = size,
                openUri = itemUri.toString(),
                mimeType = mime,
            )
        } else {
            TransferFileItem(
                label = src.name,
                sizeBytes = size,
                openUri = FsendFileProvider.uriForFile(src).toString(),
                mimeType = mime,
            )
        }
    }

    private fun writeMediaStoreDownload(
        resolver: ContentResolver,
        values: ContentValues,
        src: File,
    ): Uri? {
        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (itemUri != null) {
            resolver.openOutputStream(itemUri)?.use { out ->
                FileInputStream(src).use { input -> input.copyTo(out, COPY_BUFFER_BYTES) }
            }
            val ready = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(itemUri, ready, null, null)
        }
        return itemUri
    }

    private fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        var suffix = 1
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($suffix)$ext")
            suffix++
        }
        return candidate
    }
}
