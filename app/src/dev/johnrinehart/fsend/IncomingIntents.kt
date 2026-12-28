package dev.johnrinehart.fsend

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast

internal sealed interface UiAction {
    data class SelectTab(val isSend: Boolean) : UiAction

    data object PickFiles : UiAction

    data object ClearFiles : UiAction

    data class CopyText(val labelText: String, val value: String) : UiAction

    data class ShareCode(val code: String) : UiAction

    data object PasteCode : UiAction

    data object Primary : UiAction
}

internal object ActivityPlatform {
    fun copyToClipboard(activity: Activity, labelText: String, value: String) {
        activity
            .getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(labelText, value))
        Toast.makeText(activity, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    fun readClipboardText(activity: Activity): String? {
        val clip = activity.getSystemService(ClipboardManager::class.java)?.primaryClip
        val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)
        return item?.toString()?.trim()?.takeIf(String::isNotEmpty)
    }

    fun sharePlainText(activity: Activity, code: String) {
        val share =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, code)
            }
        activity.startActivity(Intent.createChooser(share, activity.getString(R.string.share_code)))
    }

    fun openDocumentIntent(): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
}

internal sealed interface IncomingCommand {
    val serverOverride: String?
    val localOnlyOverride: Boolean?

    data class StageUris(
        val uris: List<Uri>,
        override val serverOverride: String?,
        override val localOnlyOverride: Boolean?,
    ) : IncomingCommand

    data class StageText(
        val text: String,
        val autoStart: Boolean,
        override val serverOverride: String?,
        override val localOnlyOverride: Boolean?,
    ) : IncomingCommand

    data class SendDirectPath(
        val path: String,
        override val serverOverride: String?,
        override val localOnlyOverride: Boolean?,
    ) : IncomingCommand

    data class StartReceive(
        val code: String,
        val autoAccept: Boolean,
        override val serverOverride: String?,
        override val localOnlyOverride: Boolean?,
    ) : IncomingCommand

    data class ConfigureServer(
        val passwordFile: String,
        override val serverOverride: String?,
        override val localOnlyOverride: Boolean?,
    ) : IncomingCommand
}

internal object IncomingIntents {
    private const val ACTION_ADB_SEND_FILE = "dev.johnrinehart.fsend.ACTION_SEND_FILE"
    private const val ACTION_ADB_SEND_TEXT = "dev.johnrinehart.fsend.ACTION_SEND_TEXT"
    private const val ACTION_ADB_RECEIVE = "dev.johnrinehart.fsend.ACTION_RECEIVE"
    private const val ACTION_ADB_CONFIGURE_SERVER = "dev.johnrinehart.fsend.ACTION_CONFIGURE_SERVER"

    fun parse(incoming: Intent?): IncomingCommand? {
        val action = incoming?.action ?: return null
        val server = incoming.getStringExtra("server")
        val localOnly =
            if (incoming.hasExtra("local_only")) {
                incoming.getBooleanExtra("local_only", false)
            } else {
                null
            }
        return when (action) {
            Intent.ACTION_SEND -> parseSingleShare(incoming, server, localOnly)
            Intent.ACTION_SEND_MULTIPLE -> parseMultipleShare(incoming, server, localOnly)
            ACTION_ADB_SEND_FILE ->
                incoming.getStringExtra("path")?.takeIf(String::isNotEmpty)?.let { path ->
                    IncomingCommand.SendDirectPath(path, server, localOnly)
                }
            ACTION_ADB_SEND_TEXT ->
                incoming.getStringExtra("text")?.takeIf(String::isNotEmpty)?.let { text ->
                    IncomingCommand.StageText(text, autoStart = true, server, localOnly)
                }
            ACTION_ADB_RECEIVE -> {
                val code = incoming.getStringExtra("code").orEmpty()
                val autoAccept = incoming.getBooleanExtra("auto_accept", true)
                IncomingCommand.StartReceive(code, autoAccept, server, localOnly)
            }
            ACTION_ADB_CONFIGURE_SERVER ->
                incoming.getStringExtra("password_file")?.takeIf(String::isNotEmpty)?.let { file ->
                    IncomingCommand.ConfigureServer(file, server, localOnly)
                }
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun parseSingleShare(
        incoming: Intent,
        server: String?,
        localOnly: Boolean?,
    ): IncomingCommand? {
        val streamUri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)
        return when {
            streamUri != null -> IncomingCommand.StageUris(listOf(streamUri), server, localOnly)
            !sharedText.isNullOrEmpty() ->
                IncomingCommand.StageText(sharedText, autoStart = false, server, localOnly)
            else -> null
        }
    }

    @Suppress("DEPRECATION")
    private fun parseMultipleShare(
        incoming: Intent,
        server: String?,
        localOnly: Boolean?,
    ): IncomingCommand? {
        val list = incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
        return if (!list.isNullOrEmpty()) {
            IncomingCommand.StageUris(list, server, localOnly)
        } else {
            null
        }
    }
}
