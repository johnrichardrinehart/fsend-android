package dev.johnrinehart.fsend

import android.os.Handler
import android.os.Looper
import dev.johnrinehart.fsend.core.OfferSummary
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class TransferFileItem(
    val label: String,
    val sizeBytes: Long,
    val openUri: String,
    val mimeType: String,
)

data class TransferSnapshot(
    val active: Boolean = false,
    val sessionId: Long = 0L,
    val isSend: Boolean = true,
    val phase: String = "idle",
    val shareCode: String = "",
    val qrUri: String = "",
    val peer: String = "",
    val route: String = "",
    val displayName: String = "",
    val bytesDone: Long = 0L,
    val totalBytes: Long = 0L,
    val verifiedFiles: Int = 0,
    val sentItems: List<TransferFileItem> = emptyList(),
    val savedItems: List<TransferFileItem> = emptyList(),
    val receivedText: String = "",
    val errorMessage: String = "",
    val pendingOffer: OfferSummary? = null,
    val lastFinishedSendId: Long = 0L,
)

object TransferController {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val nextSession = AtomicLong(1L)
    private val listeners = CopyOnWriteArraySet<(TransferSnapshot) -> Unit>()
    private val stateLock = Any()

    @Volatile private var snapshot = TransferSnapshot()
    private var consentLatch: CountDownLatch? = null
    private val consentDecision = AtomicBoolean(false)

    fun allocateSessionId(): Long = nextSession.getAndIncrement()

    fun current(): TransferSnapshot = snapshot

    fun addListener(listener: (TransferSnapshot) -> Unit) {
        listeners.add(listener)
        listener(snapshot)
    }

    fun removeListener(listener: (TransferSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    fun update(transform: (TransferSnapshot) -> TransferSnapshot) {
        val updated =
            synchronized(stateLock) {
                val next = transform(snapshot)
                snapshot = next
                next
            }
        notifyListeners(updated)
    }

    fun updateForSession(sessionId: Long, transform: (TransferSnapshot) -> TransferSnapshot) {
        val updated =
            synchronized(stateLock) {
                if (snapshot.sessionId != sessionId) {
                    null
                } else {
                    val next = transform(snapshot)
                    snapshot = next
                    next
                }
            }
        if (updated != null) {
            notifyListeners(updated)
        }
    }

    fun resetToIdle(): Long {
        val (priorId, idleSnap, activeLatch) =
            synchronized(stateLock) {
                val oldId = if (snapshot.active) snapshot.sessionId else 0L
                consentDecision.set(false)
                val latch = consentLatch
                consentLatch = null
                val fresh = TransferSnapshot(sessionId = allocateSessionId())
                snapshot = fresh
                Triple(oldId, fresh, latch)
            }
        activeLatch?.countDown()
        notifyListeners(idleSnap)
        return priorId
    }

    private fun notifyListeners(state: TransferSnapshot) {
        mainHandler.post {
            for (listener in listeners) {
                listener(state)
            }
        }
    }

    fun awaitOfferConsent(offer: OfferSummary): Boolean {
        val latch = CountDownLatch(1)
        synchronized(stateLock) {
            consentDecision.set(false)
            consentLatch = latch
            snapshot = snapshot.copy(phase = "awaiting_consent", pendingOffer = offer)
        }
        val currentSnap = snapshot
        mainHandler.post {
            for (listener in listeners) {
                listener(currentSnap)
            }
        }
        try {
            latch.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        return consentDecision.get()
    }

    fun answerOffer(accepted: Boolean) {
        val latch =
            synchronized(stateLock) {
                consentDecision.set(accepted)
                val activeLatch = consentLatch
                consentLatch = null
                snapshot = snapshot.copy(pendingOffer = null)
                activeLatch
            }
        latch?.countDown()
        val currentSnap = snapshot
        mainHandler.post {
            for (listener in listeners) {
                listener(currentSnap)
            }
        }
    }
}
