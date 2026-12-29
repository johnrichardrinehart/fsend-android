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
import dev.johnrinehart.fsend.core.QrCodec
import dev.johnrinehart.fsend.core.QrShareTarget
import dev.johnrinehart.fsend.core.ReceiveRequest
import dev.johnrinehart.fsend.core.SendRequest
import java.io.File
import java.io.IOException

class MainActivity : Activity() {
    private lateinit var views: MainViews
    private lateinit var coordinator: SessionCoordinator
    private var handledFinishedSendId: Long = 0L
    private val stateListener: (TransferSnapshot) -> Unit = { snap ->
        if (snap.lastFinishedSendId != 0L && snap.lastFinishedSendId != handledFinishedSendId) {
            handledFinishedSendId = snap.lastFinishedSendId
            coordinator.dispatch(UiAction.ClearFiles)
            views.sendTab.sendTextInput.setText("")
            views.sendTab.sendPasswordInput.setText("")
        }
        views.render(snap, coordinator.activeTab)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getExternalFilesDir(null)?.mkdirs()
        val versionLabel = TransferService.ensureEngineInitialized(applicationContext)
        val palette = ThemePalette.from(this)
        ThemePalette.applyWindowChrome(this, palette)
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }

        views = MainViews(this, palette) { action -> coordinator.dispatch(action) }
        coordinator = SessionCoordinator(this, views)
        setContentView(views.buildRoot(versionLabel))
        views.render(TransferController.current(), coordinator.activeTab)
        coordinator.applyIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        coordinator.applyIncomingIntent(intent)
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
            coordinator.onPickedDocuments(data)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (
            requestCode == REQ_CAMERA &&
                grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            coordinator.openCameraQrScanner()
        }
    }

    internal fun launchDocumentPicker() {
        @Suppress("DEPRECATION")
        startActivityForResult(ActivityPlatform.openDocumentIntent(), REQ_PICK_FILES)
    }

    internal fun requestCameraForQr() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            coordinator.openCameraQrScanner()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    companion object {
        private const val REQ_PICK_FILES = 401
        private const val REQ_NOTIF = 402
        private const val REQ_CAMERA = 403
    }
}

internal class SessionCoordinator(
    private val activity: MainActivity,
    private val views: MainViews,
) {
    private val pickedUris = ArrayList<Uri>()
    private val directPaths = ArrayList<String>()
    var activeTab: AppTab = AppTab.SEND
        private set

    private var transientServerOverride: String? = null
    private var transientLocalOverride: Boolean? = null

    fun dispatch(action: UiAction) {
        when (action) {
            is UiAction.SelectTab -> {
                activeTab = action.tab
                if (activeTab == AppTab.SETTINGS) views.settingsSection.syncFromStore()
                views.render(TransferController.current(), activeTab)
            }
            UiAction.PickFiles -> activity.launchDocumentPicker()
            UiAction.ClearFiles -> {
                pickedUris.clear()
                directPaths.clear()
                views.sendTab.updateSelectedFiles(emptyList())
            }
            is UiAction.OpenFile -> ActivityPlatform.openFileItem(activity, action.item)
            is UiAction.CopyText ->
                ActivityPlatform.copyToClipboard(activity, action.labelText, action.value)
            is UiAction.ReceiveCodeChanged -> clearOppositeSide(enteringSend = false)
            UiAction.ShowFullscreenQr -> {
                val snap = TransferController.current()
                if (snap.qrUri.isNotEmpty() && snap.shareCode.isNotEmpty()) {
                    QrBitmaps.showFullscreenDialog(
                        activity,
                        views.palette,
                        snap.qrUri,
                        snap.shareCode,
                    )
                }
            }
            UiAction.OpenQrScanner -> activity.requestCameraForQr()
            UiAction.PasteCode ->
                ActivityPlatform.readClipboardText(activity)
                    ?.let(views.receiveTab.recvCodeInput::setText)
            else -> dispatchSessionOrSettings(action)
        }
    }

    fun onPickedDocuments(data: Intent) {
        clearOppositeSide(enteringSend = true)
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
        views.sendTab.updateSelectedFiles(FileMetadata.describePickedUris(activity, pickedUris))
    }

    fun openCameraQrScanner() {
        QrScannerDialog(activity, views.palette, ::onScannedQr).show()
    }

    fun applyIncomingIntent(incoming: Intent?) {
        val cmd = IncomingIntents.parse(incoming) ?: return
        cmd.serverOverride?.let { transientServerOverride = it }
        cmd.localOnlyOverride?.let { transientLocalOverride = it }
        when (cmd) {
            is IncomingCommand.StageUris -> {
                clearOppositeSide(enteringSend = true)
                activeTab = AppTab.SEND
                pickedUris.clear()
                directPaths.clear()
                pickedUris.addAll(cmd.uris)
                views.sendTab.updateSelectedFiles(
                    FileMetadata.describePickedUris(activity, pickedUris)
                )
                views.render(TransferController.current(), activeTab)
            }
            is IncomingCommand.StageText -> {
                clearOppositeSide(enteringSend = true)
                activeTab = AppTab.SEND
                pickedUris.clear()
                directPaths.clear()
                views.sendTab.sendTextInput.setText(cmd.text)
                views.render(TransferController.current(), activeTab)
                if (cmd.autoStart) startSendSession()
            }
            is IncomingCommand.SendDirectPath -> {
                clearOppositeSide(enteringSend = true)
                activeTab = AppTab.SEND
                pickedUris.clear()
                directPaths.clear()
                directPaths.add(cmd.path)
                views.sendTab.updateSelectedFiles(FileMetadata.describeDirectFiles(directPaths))
                views.render(TransferController.current(), activeTab)
                startSendSession()
            }
            is IncomingCommand.StartReceive -> {
                clearOppositeSide(enteringSend = false)
                activeTab = AppTab.RECEIVE
                views.receiveTab.recvCodeInput.setText(cmd.code)
                views.render(TransferController.current(), activeTab)
                if (cmd.code.isNotEmpty()) startReceiveSession(cmd.autoAccept)
            }
            is IncomingCommand.ConfigureServer -> handleConfigureServerIntent(cmd)
        }
    }

    private fun dispatchSessionOrSettings(action: UiAction) {
        val cancelIntent =
            Intent(activity, TransferService::class.java).setAction(TransferService.ACTION_CANCEL)
        when (action) {
            UiAction.PrimarySend ->
                if (TransferController.current().let { it.active && it.isSend }) {
                    activity.startService(cancelIntent)
                } else {
                    startSendSession()
                }
            UiAction.PrimaryReceive ->
                if (TransferController.current().let { it.active && !it.isSend }) {
                    activity.startService(cancelIntent)
                } else {
                    startReceiveSession()
                }
            is UiAction.SaveServerConfig -> {
                AppPrefs.saveServer(activity, action.server)
                if (action.password.isNotEmpty()) ServerAuthStore.save(activity, action.password)
                views.settingsSection.syncFromStore()
                views.refreshTopServerChip()
                val toast = activity.getString(R.string.server_settings_saved_toast)
                Toast.makeText(activity, toast, Toast.LENGTH_SHORT).show()
            }
            UiAction.ClearServerPassword -> {
                ServerAuthStore.save(activity, "")
                views.settingsSection.syncFromStore()
                views.refreshTopServerChip()
                val toast = activity.getString(R.string.server_password_cleared_toast)
                Toast.makeText(activity, toast, Toast.LENGTH_SHORT).show()
            }
            UiAction.PreferencesChanged -> views.refreshTopServerChip()
            else -> Unit
        }
    }

    private fun onScannedQr(target: QrShareTarget) {
        clearOppositeSide(enteringSend = false)
        activeTab = AppTab.RECEIVE
        if (target.server.isNotEmpty()) transientServerOverride = target.server
        if (target.localOnly) transientLocalOverride = true
        views.receiveTab.recvCodeInput.setText(target.code)
        views.render(TransferController.current(), activeTab)
        startReceiveSession()
    }

    private fun handleConfigureServerIntent(cmd: IncomingCommand.ConfigureServer) {
        val ok = ServerAuthStore.importFromFileAndShred(activity, cmd.passwordFile)
        cmd.serverOverride?.let { AppPrefs.saveServer(activity, it) }
        views.settingsSection.syncFromStore()
        views.refreshTopServerChip()
        val msg = if (ok) "Saved server password in KeyStore" else "Server password failed"
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }

    private fun clearOppositeSide(enteringSend: Boolean) {
        val snap = TransferController.current()
        val oppositeActiveOrPopulated =
            if (enteringSend) {
                !snap.isSend && (snap.active || snap.phase != "idle")
            } else {
                snap.isSend && (snap.active || snap.shareCode.isNotEmpty() || snap.phase != "idle")
            }
        if (oppositeActiveOrPopulated) {
            val activeId = TransferController.resetToIdle()
            if (activeId != 0L) {
                activity.startService(
                    Intent(activity, TransferService::class.java)
                        .setAction(TransferService.ACTION_CANCEL)
                        .putExtra(TransferService.EXTRA_SESSION_ID, activeId)
                )
            }
        }
        if (enteringSend) {
            if (!views.receiveTab.recvCodeInput.text.isNullOrEmpty()) {
                views.receiveTab.recvCodeInput.setText("")
            }
            if (!views.receiveTab.recvPasswordInput.text.isNullOrEmpty()) {
                views.receiveTab.recvPasswordInput.setText("")
            }
        }
    }

    private fun startSendSession() {
        clearOppositeSide(enteringSend = true)
        val sessionId = TransferController.allocateSessionId()
        val textMsg = views.sendTab.sendTextInput.text?.toString().orEmpty()
        val batch =
            try {
                when {
                    directPaths.isNotEmpty() ->
                        StagedBatch(
                            directPaths.toList(),
                            FileMetadata.describeDirectFiles(directPaths),
                        )
                    pickedUris.isNotEmpty() -> UriStaging.stageUris(activity, sessionId, pickedUris)
                    else -> StagedBatch(emptyList(), emptyList())
                }
            } catch (err: IOException) {
                Toast.makeText(activity, "Failed reading file: ${err.message}", Toast.LENGTH_LONG)
                    .show()
                return
            }

        if (batch.paths.isEmpty() && textMsg.isBlank()) {
            Toast.makeText(activity, "Select a file or enter text to send", Toast.LENGTH_SHORT)
                .show()
            return
        }
        val serverOverride = transientServerOverride ?: AppPrefs.loadServer(activity)
        val localOnly = transientLocalOverride ?: AppPrefs.loadLocalOnly(activity)
        transientServerOverride = null
        transientLocalOverride = null
        val serverPw = ServerAuthStore.resolveForTransfer(activity, "", serverOverride)
        val qrServer = serverOverride.ifEmpty { AppPrefs.effectiveServer(activity) }

        TransferController.update { prev -> prev.copy(sentItems = batch.items) }
        views.sendTab.updateSelectedFiles(batch.items)

        val req =
            SendRequest(
                paths = batch.paths,
                text = if (batch.paths.isEmpty()) textMsg else "",
                password = views.sendTab.sendPasswordInput.text?.toString().orEmpty(),
                server = serverOverride,
                serverPassword = serverPw,
                deviceName = Build.MODEL.orEmpty(),
                localOnly = localOnly,
            )
        val svc =
            Intent(activity, TransferService::class.java)
                .setAction(TransferService.ACTION_START_SEND)
                .putExtra(TransferService.EXTRA_SESSION_ID, sessionId)
                .putExtra(TransferService.EXTRA_QR_SERVER, qrServer)
                .putExtra(TransferService.EXTRA_QR_LOCAL, localOnly)
                .putExtra(TransferService.EXTRA_REQUEST_JSON, BridgeCodec.encodeSendRequest(req))
        activity.startForegroundService(svc)
    }

    private fun startReceiveSession(autoAcceptOverride: Boolean? = null) {
        val rawInput = views.receiveTab.recvCodeInput.text?.toString().orEmpty()
        val parsed = QrCodec.parsePayload(rawInput)
        if (parsed == null) {
            Toast.makeText(activity, "Enter a valid fsend share code", Toast.LENGTH_SHORT).show()
            return
        }
        clearOppositeSide(enteringSend = false)
        val sessionId = TransferController.allocateSessionId()
        val destDir =
            File(File(activity.filesDir, "received"), "session-$sessionId").apply { mkdirs() }
        val serverOverride =
            parsed.server.ifEmpty { transientServerOverride ?: AppPrefs.loadServer(activity) }
        val localOnly =
            parsed.localOnly || (transientLocalOverride ?: AppPrefs.loadLocalOnly(activity))
        transientServerOverride = null
        transientLocalOverride = null
        val serverPw = ServerAuthStore.resolveForTransfer(activity, "", serverOverride)
        val autoAccept = autoAcceptOverride ?: AppPrefs.loadAutoAccept(activity)

        val req =
            ReceiveRequest(
                code = parsed.code,
                destDir = destDir.absolutePath,
                password = views.receiveTab.recvPasswordInput.text?.toString().orEmpty(),
                server = serverOverride,
                serverPassword = serverPw,
                deviceName = Build.MODEL.orEmpty(),
                localOnly = localOnly,
                autoAccept = autoAccept,
            )
        val svc =
            Intent(activity, TransferService::class.java)
                .setAction(TransferService.ACTION_START_RECEIVE)
                .putExtra(TransferService.EXTRA_SESSION_ID, sessionId)
                .putExtra(TransferService.EXTRA_REQUEST_JSON, BridgeCodec.encodeReceiveRequest(req))
        activity.startForegroundService(svc)
    }
}
