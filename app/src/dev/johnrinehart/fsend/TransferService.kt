package dev.johnrinehart.fsend

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import dev.johnrinehart.fsend.core.BridgeCodec
import dev.johnrinehart.fsend.core.BridgeEvent
import dev.johnrinehart.fsend.core.NativeBridge
import dev.johnrinehart.fsend.core.load
import dev.johnrinehart.fsend.core.nativeRunReceive
import dev.johnrinehart.fsend.core.nativeRunSend
import dev.johnrinehart.fsend.core.nativeVersion
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class TransferService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureEngineInitialized(applicationContext)
        TransferNotifications.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action.orEmpty()
        if (action == ACTION_CANCEL) {
            val activeId = TransferController.current().sessionId
            if (activeId != 0L) {
                TransferController.answerOffer(false)
                NativeBridge.nativeCancel(activeId)
            }
            stopSelf()
        } else if (action == ACTION_START_SEND || action == ACTION_START_RECEIVE) {
            val sessionId = intent?.getLongExtra(EXTRA_SESSION_ID, 0L) ?: 0L
            val reqJson = intent?.getStringExtra(EXTRA_REQUEST_JSON).orEmpty()
            val stagedId = intent?.getLongExtra(EXTRA_STAGED_ID, 0L) ?: 0L
            val isSend = action == ACTION_START_SEND
            TransferNotifications.promoteForeground(this, "Starting fsend session...")
            spawnSessionWorker(sessionId, isSend, reqJson, stagedId)
        }
        return START_NOT_STICKY
    }

    private fun spawnSessionWorker(
        sessionId: Long,
        isSend: Boolean,
        reqJson: String,
        stagedId: Long,
    ) {
        TransferController.update {
            TransferSnapshot(
                active = true,
                sessionId = sessionId,
                isSend = isSend,
                phase = if (isSend) "preparing" else "connecting",
            )
        }
        Thread(
                {
                    val locks = RadioLockGuard.acquire(this)
                    try {
                        executeNativeSession(sessionId, isSend, reqJson)
                    } finally {
                        locks.release()
                        if (stagedId != 0L) {
                            UriStaging.cleanupStaging(applicationContext, stagedId)
                        }
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                },
                "fsend-session-$sessionId",
            )
            .start()
    }

    private fun executeNativeSession(sessionId: Long, isSend: Boolean, reqJson: String) {
        val callback =
            object : NativeBridge.Callback {
                override fun onEvent(eventJson: String) {
                    handleBridgeEvent(sessionId, isSend, BridgeCodec.decodeEvent(eventJson))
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
            TransferController.update { prev ->
                prev.copy(active = false, phase = "failed", errorMessage = err, pendingOffer = null)
            }
        }
    }

    private fun handleBridgeEvent(sessionId: Long, isSend: Boolean, ev: BridgeEvent) {
        when (ev.type) {
            "code" -> {
                Log.i(LOG_TAG, "CODE session=$sessionId code=${ev.code} name=${ev.displayName}")
                TransferNotifications.update(this, "Share code: ${ev.code}")
                TransferController.update { prev ->
                    prev.copy(
                        phase = "waiting",
                        shareCode = ev.code,
                        displayName = ev.displayName,
                        totalBytes = ev.totalBytes,
                    )
                }
            }
            "status" -> onStatusEvent(sessionId, ev)
            "progress" ->
                TransferController.update { prev ->
                    prev.copy(
                        phase = "transferring",
                        peer = ev.peer.ifEmpty { prev.peer },
                        route = ev.route.ifEmpty { prev.route },
                        bytesDone = ev.bytes,
                        totalBytes = if (ev.totalBytes > 0L) ev.totalBytes else prev.totalBytes,
                    )
                }
            "done" -> onDoneEvent(sessionId, isSend, ev)
        }
    }

    private fun onStatusEvent(sessionId: Long, ev: BridgeEvent) {
        Log.i(
            LOG_TAG,
            "STATUS session=$sessionId phase=${ev.phase} route=${ev.route} peer=${ev.peer}",
        )
        TransferNotifications.update(this, "fsend: ${ev.phase} ${ev.route}".trim())
        TransferController.update { prev ->
            prev.copy(
                phase = ev.phase.ifEmpty { prev.phase },
                peer = ev.peer.ifEmpty { prev.peer },
                route = ev.route.ifEmpty { prev.route },
                displayName = ev.displayName.ifEmpty { prev.displayName },
                totalBytes = if (ev.totalBytes > 0L) ev.totalBytes else prev.totalBytes,
            )
        }
    }

    private fun onDoneEvent(sessionId: Long, isSend: Boolean, ev: BridgeEvent) {
        val exported =
            if (!isSend && ev.text.isEmpty() && ev.files.isNotEmpty()) {
                UriStaging.exportToDownloads(applicationContext, ev.destDir, ev.files)
            } else {
                ev.files
            }
        val filesMsg = exported.joinToString()
        Log.i(
            LOG_TAG,
            "DONE session=$sessionId verified=${ev.verifiedFiles} files=$filesMsg textLen=${ev.text.length}",
        )
        TransferController.update { prev ->
            prev.copy(
                active = false,
                phase = "completed",
                peer = ev.peer.ifEmpty { prev.peer },
                route = ev.route.ifEmpty { prev.route },
                bytesDone = if (ev.bytes > 0L) ev.bytes else prev.totalBytes,
                verifiedFiles = ev.verifiedFiles,
                savedFiles = exported,
                receivedText = ev.text,
            )
        }
    }

    companion object {
        const val LOG_TAG = "FsendTransfer"
        const val ACTION_START_SEND = "dev.johnrinehart.fsend.START_SEND"
        const val ACTION_START_RECEIVE = "dev.johnrinehart.fsend.START_RECEIVE"
        const val ACTION_CANCEL = "dev.johnrinehart.fsend.CANCEL"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_REQUEST_JSON = "request_json"
        const val EXTRA_STAGED_ID = "staged_id"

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
