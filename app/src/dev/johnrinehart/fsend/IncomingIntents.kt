package dev.johnrinehart.fsend

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import dev.johnrinehart.fsend.core.QrCodec
import dev.johnrinehart.fsend.core.QrShareTarget

internal enum class AppTab {
    SEND,
    RECEIVE,
    SETTINGS,
}

internal sealed interface UiAction {
    data class SelectTab(val tab: AppTab) : UiAction

    data object PickFiles : UiAction

    data object ClearFiles : UiAction

    data class OpenFile(val item: TransferFileItem) : UiAction

    data class CopyText(val labelText: String, val value: String) : UiAction

    data class ShareCode(val code: String) : UiAction

    data object ShowFullscreenQr : UiAction

    data object OpenQrScanner : UiAction

    data object PasteCode : UiAction

    data object PrimarySend : UiAction

    data object PrimaryReceive : UiAction

    data class SaveServerConfig(val server: String, val password: String) : UiAction

    data object ClearServerPassword : UiAction

    data object PreferencesChanged : UiAction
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

    fun openFileItem(activity: Activity, item: TransferFileItem) {
        if (item.openUri.isEmpty()) {
            return
        }
        val uri = Uri.parse(item.openUri)
        val viewIntent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, item.mimeType.ifEmpty { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        try {
            activity.startActivity(Intent.createChooser(viewIntent, item.label))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, "No app installed to open ${item.label}", Toast.LENGTH_SHORT)
                .show()
        } catch (_: SecurityException) {
            Toast.makeText(activity, "Permission expired for ${item.label}", Toast.LENGTH_SHORT)
                .show()
        }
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
            Intent.ACTION_VIEW -> parseDeepLink(incoming.data)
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
            ACTION_ADB_RECEIVE -> parseAdbReceive(incoming, server, localOnly)
            ACTION_ADB_CONFIGURE_SERVER ->
                incoming.getStringExtra("password_file")?.takeIf(String::isNotEmpty)?.let { file ->
                    IncomingCommand.ConfigureServer(file, server, localOnly)
                }
            else -> null
        }
    }

    private fun parseDeepLink(data: Uri?): IncomingCommand? {
        val target: QrShareTarget = QrCodec.parsePayload(data?.toString().orEmpty()) ?: return null
        return IncomingCommand.StartReceive(
            code = target.code,
            autoAccept = false,
            serverOverride = target.server.takeIf(String::isNotEmpty),
            localOnlyOverride = if (target.localOnly) true else null,
        )
    }

    private fun parseAdbReceive(
        incoming: Intent,
        server: String?,
        localOnly: Boolean?,
    ): IncomingCommand {
        val rawCode = incoming.getStringExtra("code").orEmpty()
        val parsed = QrCodec.parsePayload(rawCode)
        val autoAccept = incoming.getBooleanExtra("auto_accept", true)
        return IncomingCommand.StartReceive(
            code = parsed?.code ?: rawCode,
            autoAccept = autoAccept,
            serverOverride = server ?: parsed?.server?.takeIf(String::isNotEmpty),
            localOnlyOverride = localOnly ?: parsed?.localOnly?.takeIf { it },
        )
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
