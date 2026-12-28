package dev.johnrinehart.fsend

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

class FsendFileProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = resolveAllowedFile(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return file?.let { f ->
            MatrixCursor(cols, 1).apply {
                val row = cols.map { col ->
                    when (col) {
                        OpenableColumns.DISPLAY_NAME -> f.name
                        OpenableColumns.SIZE -> f.length()
                        else -> null
                    }
                }
                addRow(row)
            }
        }
    }

    override fun getType(uri: Uri): String {
        val file = resolveAllowedFile(uri)
        return guessMimeType(file?.name.orEmpty())
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolveAllowedFile(uri) ?: throw FileNotFoundException("Unpermitted URI: $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private fun resolveAllowedFile(uri: Uri): File? {
        val ctx = context
        val rawPath = uri.getQueryParameter(PARAM_PATH).orEmpty()
        val candidate =
            if (ctx != null && rawPath.isNotEmpty()) {
                runCatching { File(rawPath).canonicalFile }.getOrNull()
            } else {
                null
            }
        val allowedRoots =
            if (ctx != null) {
                listOfNotNull(ctx.filesDir, ctx.cacheDir, ctx.getExternalFilesDir(null))
                    .mapNotNull { root -> runCatching { root.canonicalPath }.getOrNull() }
            } else {
                emptyList()
            }
        val permitted =
            candidate != null &&
                candidate.isFile &&
                allowedRoots.any { root ->
                    candidate.path == root || candidate.path.startsWith("$root/")
                }
        return if (permitted) candidate else null
    }

    companion object {
        const val AUTHORITY = "dev.johnrinehart.fsend.files"
        private const val PARAM_PATH = "path"

        fun uriForFile(file: File): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("item")
                .appendQueryParameter(PARAM_PATH, file.absolutePath)
                .build()

        fun guessMimeType(fileName: String): String {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val resolved =
                if (ext.isNotEmpty()) {
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                } else {
                    null
                }
            return resolved ?: "application/octet-stream"
        }

        fun hasProviderContext(context: Context): Boolean = context.packageName.isNotEmpty()
    }
}
