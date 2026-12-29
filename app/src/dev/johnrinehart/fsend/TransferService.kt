package dev.johnrinehart.fsend

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import dev.johnrinehart.fsend.core.BridgeCodec
import dev.johnrinehart.fsend.core.BridgeEvent
import dev.johnrinehart.fsend.core.NativeBridge
import dev.johnrinehart.fsend.core.QrCodec
import dev.johnrinehart.fsend.core.load
import dev.johnrinehart.fsend.core.nativeCancel
import dev.johnrinehart.fsend.core.nativeInit
import dev.johnrinehart.fsend.core.nativeRunReceive
import dev.johnrinehart.fsend.core.nativeRunSend
import dev.johnrinehart.fsend.core.nativeVersion
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class TransferService : Service() {
    private val uiHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureEngineInitialized(applicationContext)
        TransferNotifications.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action.orEmpty()
        if (action == ACTION_CANCEL) {
            val targetId =
                intent?.getLongExtra(EXTRA_SESSION_ID, 0L)?.takeIf { it != 0L }
                    ?: TransferController.current().sessionId
            if (targetId != 0L) {
                TransferController.answerOffer(false)
                NativeBridge.nativeCancel(targetId)
            }
            if (!TransferController.current().active) {
                stopSelf()
            }
        } else if (action == ACTION_START_SEND || action == ACTION_START_RECEIVE) {
            val sessionId = intent?.getLongExtra(EXTRA_SESSION_ID, 0L) ?: 0L
            val prev = TransferController.current()
            if (prev.active && prev.sessionId != 0L && prev.sessionId != sessionId) {
                TransferController.answerOffer(false)
                NativeBridge.nativeCancel(prev.sessionId)
            }
            val reqJson = intent?.getStringExtra(EXTRA_REQUEST_JSON).orEmpty()
            val qrServer = intent?.getStringExtra(EXTRA_QR_SERVER).orEmpty()
            val qrLocal = intent?.getBooleanExtra(EXTRA_QR_LOCAL, false) ?: false
            val isSend = action == ACTION_START_SEND
            TransferNotifications.promoteForeground(this, "Starting fsend session...")
            spawnSessionWorker(sessionId, isSend, reqJson, qrServer, qrLocal)
        }
        return START_NOT_STICKY
    }

    private fun spawnSessionWorker(
        sessionId: Long,
        isSend: Boolean,
        reqJson: String,
        qrServer: String,
        qrLocal: Boolean,
    ) {
        val priorSent = if (isSend) TransferController.current().sentItems else emptyList()
        TransferController.update {
            TransferSnapshot(
                active = true,
                sessionId = sessionId,
                isSend = isSend,
                phase = if (isSend) "preparing" else "connecting",
                sentItems = priorSent,
            )
        }
        Thread(
                {
                    val locks = RadioLockGuard.acquire(this)
                    try {
                        executeNativeSession(sessionId, isSend, reqJson, qrServer, qrLocal)
                    } finally {
                        locks.release()
                        if (TransferController.current().sessionId == sessionId) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                },
                "fsend-session-$sessionId",
            )
            .start()
    }

    private fun executeNativeSession(
        sessionId: Long,
        isSend: Boolean,
        reqJson: String,
        qrServer: String,
        qrLocal: Boolean,
    ) {
        val callback =
            object : NativeBridge.Callback {
                override fun onEvent(eventJson: String) {
                    val ev = BridgeCodec.decodeEvent(eventJson)
                    handleBridgeEvent(sessionId, isSend, ev, qrServer, qrLocal)
                }

                override fun onAccept(offerJson: String): Boolean {
                    val offer = BridgeCodec.decodeOffer(offerJson)
                    val summary =
                        "peer=${offer.peer} name=${offer.displayName} bytes=${offer.totalBytes}"
                    Log.i(LOG_TAG, "OFFER session=$sessionId $summary")
                    TransferNotifications.update(
                        this@TransferService,
                        "Incoming ${offer.displayName} from ${offer.peer}",
                    )
                    return TransferController.awaitOfferConsent(offer)
                }
            }

        val err =
            if (isSend) {
                NativeBridge.nativeRunSend(sessionId, reqJson, callback)
            } else {
                NativeBridge.nativeRunReceive(sessionId, reqJson, callback)
            }
        if (err.isNotEmpty()) {
            Log.e(LOG_TAG, "ERROR session=$sessionId msg=$err")
            onErrorEvent(sessionId, isSend, err)
        }
    }

    private fun onErrorEvent(sessionId: Long, isSend: Boolean, err: String) {
        if (isSend) {
            if (!err.lowercase(Locale.ROOT).contains("cancel")) {
                postToast("Send failed: $err", Toast.LENGTH_LONG)
            }
            TransferController.updateForSession(sessionId) {
                TransferSnapshot(
                    active = false,
                    sessionId = sessionId,
                    isSend = true,
                    phase = "idle",
                    lastFinishedSendId = sessionId,
                )
            }
        } else {
            TransferController.updateForSession(sessionId) { prev ->
                prev.copy(
                    active = false,
                    phase = "failed",
                    shareCode = "",
                    qrUri = "",
                    errorMessage = err,
                    pendingOffer = null,
                )
            }
        }
    }

    private fun handleBridgeEvent(
        sessionId: Long,
        isSend: Boolean,
        ev: BridgeEvent,
        qrServer: String,
        qrLocal: Boolean,
    ) {
        when (ev.type) {
            "code" -> {
                val uri = QrCodec.formatUri(ev.code, qrServer, qrLocal)
                Log.i(LOG_TAG, "CODE session=$sessionId code=${ev.code} name=${ev.displayName}")
                TransferNotifications.update(this, "Share code: ${ev.code}")
                TransferController.updateForSession(sessionId) { prev ->
                    prev.copy(
                        phase = "waiting",
                        shareCode = ev.code,
                        qrUri = uri,
                        displayName = ev.displayName,
                        totalBytes = ev.totalBytes,
                    )
                }
            }
            "status" -> onStatusEvent(sessionId, isSend, ev)
            "progress" ->
                TransferController.updateForSession(sessionId) { prev ->
                    prev.copy(
                        phase = "transferring",
                        shareCode = if (isSend) "" else prev.shareCode,
                        qrUri = if (isSend) "" else prev.qrUri,
                        peer = ev.peer.ifEmpty { prev.peer },
                        route = ev.route.ifEmpty { prev.route },
                        bytesDone = ev.bytes,
                        totalBytes = if (ev.totalBytes > 0L) ev.totalBytes else prev.totalBytes,
                    )
                }
            "done" -> onDoneEvent(sessionId, isSend, ev)
        }
    }

    private fun onStatusEvent(sessionId: Long, isSend: Boolean, ev: BridgeEvent) {
        Log.i(
            LOG_TAG,
            "STATUS session=$sessionId phase=${ev.phase} route=${ev.route} peer=${ev.peer}",
        )
        TransferNotifications.update(this, "fsend: ${ev.phase} ${ev.route}".trim())
        TransferController.updateForSession(sessionId) { prev ->
            val nextPhase = ev.phase.ifEmpty { prev.phase }
            val keepCode = !isSend || nextPhase == "waiting"
            prev.copy(
                phase = nextPhase,
                shareCode = if (keepCode) prev.shareCode else "",
                qrUri = if (keepCode) prev.qrUri else "",
                peer = ev.peer.ifEmpty { prev.peer },
                route = ev.route.ifEmpty { prev.route },
                displayName = ev.displayName.ifEmpty { prev.displayName },
                totalBytes = if (ev.totalBytes > 0L) ev.totalBytes else prev.totalBytes,
            )
        }
    }

    private fun onDoneEvent(sessionId: Long, isSend: Boolean, ev: BridgeEvent) {
        if (isSend) {
            Log.i(LOG_TAG, "DONE send session=$sessionId verified=${ev.verifiedFiles}")
            val peerSuffix = if (ev.peer.isNotEmpty()) " to ${ev.peer}" else ""
            postToast("Transfer sent$peerSuffix · BLAKE3 verified", Toast.LENGTH_SHORT)
            TransferController.updateForSession(sessionId) {
                TransferSnapshot(
                    active = false,
                    sessionId = sessionId,
                    isSend = true,
                    phase = "idle",
                    lastFinishedSendId = sessionId,
                )
            }
            return
        }
        val exported =
            if (ev.text.isEmpty() && ev.files.isNotEmpty()) {
                UriStaging.exportToDownloads(applicationContext, ev.destDir, ev.files)
            } else {
                emptyList()
            }
        val filesMsg = exported.joinToString { it.label }
        Log.i(
            LOG_TAG,
            "DONE recv session=$sessionId verified=${ev.verifiedFiles} files=$filesMsg textLen=${ev.text.length}",
        )
        TransferController.updateForSession(sessionId) { prev ->
            prev.copy(
                active = false,
                phase = "completed",
                peer = ev.peer.ifEmpty { prev.peer },
                route = ev.route.ifEmpty { prev.route },
                bytesDone = if (ev.bytes > 0L) ev.bytes else prev.totalBytes,
                verifiedFiles = ev.verifiedFiles,
                savedItems = exported,
                receivedText = ev.text,
            )
        }
    }

    private fun postToast(message: String, length: Int) {
        uiHandler.post { Toast.makeText(applicationContext, message, length).show() }
    }

    companion object {
        const val LOG_TAG = "FsendTransfer"
        const val ACTION_START_SEND = "dev.johnrinehart.fsend.START_SEND"
        const val ACTION_START_RECEIVE = "dev.johnrinehart.fsend.START_RECEIVE"
        const val ACTION_CANCEL = "dev.johnrinehart.fsend.CANCEL"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_REQUEST_JSON = "request_json"
        const val EXTRA_QR_SERVER = "qr_server"
        const val EXTRA_QR_LOCAL = "qr_local"

        private val initialized = AtomicBoolean(false)

        fun ensureEngineInitialized(context: Context): String {
            if (initialized.compareAndSet(false, true)) {
                NativeBridge.load()
                val filesDir = File(context.filesDir, "engine").apply { mkdirs() }
                val cacheDir = File(context.cacheDir, "engine").apply { mkdirs() }
                val err =
                    NativeBridge.nativeInit(
                        filesDir.absolutePath,
                        cacheDir.absolutePath,
                        Build.VERSION.SDK_INT,
                    )
                if (err.isNotEmpty()) {
                    Log.e(LOG_TAG, "nativeInit error: $err")
                }
            }
            return NativeBridge.nativeVersion()
        }
    }
}
