package dev.johnrinehart.fsend

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import dev.johnrinehart.fsend.core.BridgeCodec
import dev.johnrinehart.fsend.core.NativeBridge
import dev.johnrinehart.fsend.core.ReceiveRequest
import dev.johnrinehart.fsend.core.SendRequest
import java.io.File
import java.io.IOException

class MainActivity : Activity() {
    private val pickedUris = ArrayList<Uri>()
    private val directPaths = ArrayList<String>()
    private var sendTabSelected = true
    private lateinit var views: MainViews

    private val stateListener: (TransferSnapshot) -> Unit = { views.render(it, sendTabSelected) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getExternalFilesDir(null)?.mkdirs()
        val versionLabel = TransferService.ensureEngineInitialized(applicationContext)
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        views = MainViews(this, ::handleUiAction)
        setContentView(views.buildRoot(versionLabel))
        views.refreshServerPasswordHint(ServerAuthStore.hasSavedPassword(this))
        views.render(TransferController.current(), sendTabSelected)
        applyIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        TransferController.addListener(stateListener)
    }

    override fun onStop() {
        TransferController.removeListener(stateListener)
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_FILES && resultCode == RESULT_OK && data != null) {
            pickedUris.clear()
            directPaths.clear()
            val clip = data.clipData
            if (clip != null) {
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i).uri?.let(pickedUris::add)
                }
            } else {
                data.data?.let(pickedUris::add)
            }
            views.updateSelectedFiles(directPaths, pickedUris)
        }
    }

    @Suppress("DEPRECATION")
    private fun handleUiAction(action: UiAction) {
        when (action) {
            is UiAction.SelectTab -> {
                sendTabSelected = action.isSend
                views.render(TransferController.current(), sendTabSelected)
            }
            UiAction.PickFiles ->
                startActivityForResult(ActivityPlatform.openDocumentIntent(), REQ_PICK_FILES)
            UiAction.ClearFiles -> {
                pickedUris.clear()
                directPaths.clear()
                views.updateSelectedFiles(directPaths, pickedUris)
            }
            is UiAction.CopyText ->
                ActivityPlatform.copyToClipboard(this, action.labelText, action.value)
            is UiAction.ShareCode -> ActivityPlatform.sharePlainText(this, action.code)
            UiAction.PasteCode ->
                ActivityPlatform.readClipboardText(this)?.let(views.recvCodeInput::setText)
            UiAction.Primary ->
                when {
                    TransferController.current().active ->
                        startService(
                            Intent(this, TransferService::class.java)
                                .setAction(TransferService.ACTION_CANCEL)
                        )
                    sendTabSelected -> startSendSession()
                    else -> startReceiveSession()
                }
        }
    }

    private fun startSendSession() {
        val sessionId = TransferController.allocateSessionId()
        val textMsg = views.sendTextInput.text?.toString().orEmpty()
        val stagedPaths =
            try {
                when {
                    directPaths.isNotEmpty() -> directPaths.toList()
                    pickedUris.isNotEmpty() -> UriStaging.stageUris(this, sessionId, pickedUris)
                    else -> emptyList()
                }
            } catch (err: IOException) {
                Toast.makeText(this, "Failed reading file: ${err.message}", Toast.LENGTH_LONG)
                    .show()
                return
            }

        if (stagedPaths.isEmpty() && textMsg.isBlank()) {
            Toast.makeText(this, "Select a file or enter text to send", Toast.LENGTH_SHORT).show()
            return
        }
        val serverOverride = views.serverInput.text?.toString().orEmpty().trim()
        val serverPw = consumeResolvedServerPassword(serverOverride)
        val req =
            SendRequest(
                paths = stagedPaths,
                text = if (stagedPaths.isEmpty()) textMsg else "",
                password = views.passwordInput.text?.toString().orEmpty(),
                server = serverOverride,
                serverPassword = serverPw,
                deviceName = Build.MODEL.orEmpty(),
                localOnly = views.localOnlySwitch.isChecked,
            )
        val stagedExtra = if (pickedUris.isNotEmpty()) sessionId else 0L
        val svc =
            Intent(this, TransferService::class.java)
                .setAction(TransferService.ACTION_START_SEND)
                .putExtra(TransferService.EXTRA_SESSION_ID, sessionId)
                .putExtra(TransferService.EXTRA_STAGED_ID, stagedExtra)
                .putExtra(TransferService.EXTRA_REQUEST_JSON, BridgeCodec.encodeSendRequest(req))
        startForegroundService(svc)
    }

    private fun startReceiveSession() {
        val code = BridgeCodec.normalizeCode(views.recvCodeInput.text?.toString().orEmpty())
        if (!NativeBridge.nativeValidateCode(code)) {
            Toast.makeText(this, "Enter a valid fsend share code", Toast.LENGTH_SHORT).show()
            return
        }
        val sessionId = TransferController.allocateSessionId()
        val destDir = File(File(filesDir, "received"), "session-$sessionId").apply { mkdirs() }
        val serverOverride = views.serverInput.text?.toString().orEmpty().trim()
        val serverPw = consumeResolvedServerPassword(serverOverride)
        val req =
            ReceiveRequest(
                code = code,
                destDir = destDir.absolutePath,
                password = views.passwordInput.text?.toString().orEmpty(),
                server = serverOverride,
                serverPassword = serverPw,
                deviceName = Build.MODEL.orEmpty(),
                localOnly = views.localOnlySwitch.isChecked,
                autoAccept = views.autoAcceptSwitch.isChecked,
            )
        val svc =
            Intent(this, TransferService::class.java)
                .setAction(TransferService.ACTION_START_RECEIVE)
                .putExtra(TransferService.EXTRA_SESSION_ID, sessionId)
                .putExtra(TransferService.EXTRA_REQUEST_JSON, BridgeCodec.encodeReceiveRequest(req))
        startForegroundService(svc)
    }

    private fun applyIncomingIntent(incoming: Intent?) {
        val cmd = IncomingIntents.parse(incoming) ?: return
        cmd.serverOverride?.let(views.serverInput::setText)
        cmd.localOnlyOverride?.let { views.localOnlySwitch.isChecked = it }
        when (cmd) {
            is IncomingCommand.StageUris -> {
                sendTabSelected = true
                pickedUris.clear()
                directPaths.clear()
                pickedUris.addAll(cmd.uris)
                views.updateSelectedFiles(directPaths, pickedUris)
                views.render(TransferController.current(), sendTabSelected)
            }
            is IncomingCommand.StageText -> {
                sendTabSelected = true
                pickedUris.clear()
                directPaths.clear()
                views.sendTextInput.setText(cmd.text)
                views.render(TransferController.current(), sendTabSelected)
                if (cmd.autoStart) startSendSession()
            }
            is IncomingCommand.SendDirectPath -> {
                sendTabSelected = true
                pickedUris.clear()
                directPaths.clear()
                directPaths.add(cmd.path)
                views.updateSelectedFiles(directPaths, pickedUris)
                views.render(TransferController.current(), sendTabSelected)
                startSendSession()
            }
            is IncomingCommand.StartReceive -> {
                sendTabSelected = false
                views.autoAcceptSwitch.isChecked = cmd.autoAccept
                views.recvCodeInput.setText(cmd.code)
                views.render(TransferController.current(), sendTabSelected)
                if (cmd.code.isNotEmpty()) startReceiveSession()
            }
            is IncomingCommand.ConfigureServer -> {
                val ok = ServerAuthStore.importFromFileAndShred(this, cmd.passwordFile)
                views.refreshServerPasswordHint(ServerAuthStore.hasSavedPassword(this))
                val msg = if (ok) "Saved server password in KeyStore" else "Server password failed"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun consumeResolvedServerPassword(serverOverride: String): String {
        val typed = views.serverPasswordInput.text?.toString().orEmpty()
        val resolved = ServerAuthStore.resolveForTransfer(this, typed, serverOverride)
        if (typed.isNotEmpty()) {
            views.serverPasswordInput.setText("")
            views.refreshServerPasswordHint(ServerAuthStore.hasSavedPassword(this))
        }
        return resolved
    }

    companion object {
        private const val REQ_PICK_FILES = 401
        private const val REQ_NOTIF = 402
    }
}
