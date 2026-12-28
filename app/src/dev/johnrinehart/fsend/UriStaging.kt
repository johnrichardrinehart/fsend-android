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

object UriStaging {
    private const val COPY_BUFFER_BYTES = 64 * 1024

    fun stageUris(context: Context, sessionId: Long, uris: List<Uri>): List<String> {
        val sessionDir = File(File(context.cacheDir, "staging"), "session-$sessionId")
        if (sessionDir.exists()) {
            sessionDir.deleteRecursively()
        }
        sessionDir.mkdirs()

        val resolver = context.contentResolver
        val staged = ArrayList<String>(uris.size)
        for ((idx, uri) in uris.withIndex()) {
            val rawName = queryDisplayName(resolver, uri) ?: "item-${idx + 1}.bin"
            val cleanName = BridgeCodec.sanitizeFileName(rawName)
            val target = uniqueTarget(sessionDir, cleanName)
            copyUriToFile(resolver, uri, target)
            staged.add(target.absolutePath)
        }
        return staged
    }

    fun cleanupStaging(context: Context, sessionId: Long) {
        File(File(context.cacheDir, "staging"), "session-$sessionId").deleteRecursively()
    }

    fun exportToDownloads(
        context: Context,
        destDir: String,
        sourcePaths: List<String>,
    ): List<String> {
        val baseDir = if (destDir.isNotEmpty()) File(destDir) else null
        return sourcePaths.mapNotNull { rawPath ->
            val src = File(rawPath)
            if (src.isFile) publishSingleFile(context, baseDir, src) else null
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

    private fun publishSingleFile(context: Context, baseDir: File?, src: File): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return src.absolutePath
        }
        val displayName = BridgeCodec.sanitizeFileName(src.name)
        val relSubdir = resolveRelativeSubdir(baseDir, src)
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + relSubdir,
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        val written = writeMediaStoreDownload(context.contentResolver, values, src)
        return if (written) "Downloads/$relSubdir/$displayName" else src.absolutePath
    }

    private fun writeMediaStoreDownload(
        resolver: ContentResolver,
        values: ContentValues,
        src: File,
    ): Boolean {
        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (itemUri == null) {
            return false
        }
        resolver.openOutputStream(itemUri)?.use { out ->
            FileInputStream(src).use { input -> input.copyTo(out, COPY_BUFFER_BYTES) }
        }
        val ready = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(itemUri, ready, null, null)
        return true
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor
            ->
            val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (col >= 0 && cursor.moveToFirst()) cursor.getString(col) else null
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
