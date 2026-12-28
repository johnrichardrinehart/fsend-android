package dev.johnrinehart.fsend

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import dev.johnrinehart.fsend.core.BridgeCodec
import dev.johnrinehart.fsend.core.OfferSummary
import dev.johnrinehart.fsend.core.QrCodec

internal class MainViews(
    private val activity: Activity,
    val palette: ThemePalette,
    private val dispatch: (UiAction) -> Unit,
) {
    val sendTab = SendTabViews(activity, palette, dispatch)
    val receiveTab = ReceiveTabViews(activity, palette, dispatch)
    val settingsSection = SettingsSection(activity, palette, dispatch)
    private val bottomNav = BottomNavViews(activity, palette, dispatch)

    private lateinit var serverChipPill: DotStatusPill
    private lateinit var settingsContainer: LinearLayout
    private lateinit var statusCard: LinearLayout
    private lateinit var statusTitleView: TextView
    private lateinit var statusMetaView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var completedFilesBox: LinearLayout
    private lateinit var resultTextView: TextView
    private lateinit var copyTextBtn: Button
    private var lastFileRenderSig: String = ""

    fun buildRoot(versionLabel: String): View {
        val pad = UiComponents.dp(activity, PAGE_PAD_DP)
        val bodyCol =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                addView(sendTab.build())
                addView(receiveTab.build())
                statusCard =
                    buildStatusAndResultsCard().also {
                        addView(it, UiLayout.cardMarginParams(activity))
                    }
                settingsContainer = settingsSection.build(versionLabel).also(::addView)
            }

        val scrollContent =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(buildTopHeader(pad))
                addView(UiComponents.hairlineView(activity, palette.hairline))
                addView(bodyCol)
            }

        val scroll =
            ScrollView(activity).apply {
                isFillViewport = true
                clipToPadding = false
                addView(scrollContent)
            }
        val bottomBar = bottomNav.build()
        val outer =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(palette.bg)
                addView(
                    scroll,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
                addView(
                    bottomBar,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
        applyEdgeInsets(scroll, bottomBar)
        settingsSection.syncFromStore()
        refreshTopServerChip()
        return outer
    }

    fun refreshTopServerChip() {
        val localOnly = AppPrefs.loadLocalOnly(activity)
        val hasPw = ServerAuthStore.hasSavedPassword(activity)
        val host =
            AppPrefs.effectiveServer(activity)
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore(':')
        val textVal =
            if (localOnly) {
                activity.getString(R.string.chip_local_only)
            } else {
                host
            }
        serverChipPill.applyAppearance(
            activity,
            DotPillAppearance(
                text = textVal,
                textColor = palette.warnFg,
                bgColor = palette.surface,
                borderColor = if (hasPw) palette.okDot else palette.outlineStrong,
                dotColor = if (hasPw || localOnly) palette.okDot else palette.warnDot,
            ),
        )
    }

    fun render(snap: TransferSnapshot, activeTab: AppTab) {
        sendTab.render(snap, activeTab == AppTab.SEND)
        receiveTab.render(snap, activeTab == AppTab.RECEIVE)
        settingsContainer.visibility = if (activeTab == AppTab.SETTINGS) View.VISIBLE else View.GONE
        bottomNav.highlight(activeTab)
        renderStatusCard(snap, activeTab)
    }

    private fun renderStatusCard(snap: TransferSnapshot, activeTab: AppTab) {
        if (!SnapshotFormatter.tabOwnsSession(snap, activeTab)) {
            statusCard.visibility = View.GONE
            return
        }
        statusCard.visibility = View.VISIBLE
        statusTitleView.text = SnapshotFormatter.formatStatusHeadline(snap)
        statusMetaView.text = SnapshotFormatter.formatStatusDetail(snap)
        statusMetaView.visibility =
            if (statusMetaView.text.isNotEmpty()) View.VISIBLE else View.GONE

        progressBar.visibility =
            if (snap.active && snap.totalBytes > 0L) View.VISIBLE else View.GONE
        if (snap.active && snap.totalBytes > 0L) {
            progressBar.progress = ((snap.bytesDone * PROGRESS_MAX) / snap.totalBytes).toInt()
        }
        syncCompletedFileRows(snap)

        val textBody = SnapshotFormatter.formatResultText(snap)
        resultTextView.text = textBody
        resultTextView.visibility = if (textBody.isNotEmpty()) View.VISIBLE else View.GONE
        copyTextBtn.visibility = if (snap.receivedText.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun syncCompletedFileRows(snap: TransferSnapshot) {
        val displayItems = if (snap.isSend) snap.sentItems else snap.savedItems
        val sig = "${snap.sessionId}:${snap.phase}:${displayItems.joinToString { it.openUri }}"
        if (sig == lastFileRenderSig) return
        lastFileRenderSig = sig
        completedFilesBox.removeAllViews()
        if (snap.phase == "completed") {
            for (item in displayItems) {
                val row =
                    UiButtons.buildFileRow(activity, palette, item) {
                        dispatch(UiAction.OpenFile(it))
                    }
                completedFilesBox.addView(row, UiLayout.topGapParams(activity, SMALL_GAP_DP))
            }
        }
    }

    private fun buildTopHeader(hpad: Int): LinearLayout {
        val vpad = UiComponents.dp(activity, HEADER_VPAD_DP)
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(hpad, vpad, hpad, vpad)
            val titleCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(
                UiLayout.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.app_name),
                    TITLE_SP,
                )
            )
            titleCol.addView(
                UiLayout.bodyLabel(
                    activity,
                    palette,
                    activity.getString(R.string.subtitle),
                    CAPTION_SP,
                    muted = true,
                )
            )
            addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            serverChipPill =
                UiButtons.dotStatusPill(activity, palette) {
                    dispatch(UiAction.SelectTab(AppTab.SETTINGS))
                }
            addView(serverChipPill.root)
        }
    }

    private fun buildStatusAndResultsCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            visibility = View.GONE
            statusTitleView =
                UiLayout.boldLabel(activity, palette, "", CARD_TITLE_SP).also(::addView)
            statusMetaView =
                UiLayout.bodyLabel(activity, palette, "", CAPTION_SP, muted = true).apply {
                    layoutParams = UiLayout.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(statusMetaView)
            progressBar =
                ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = PROGRESS_MAX
                    progressTintList = ColorStateList.valueOf(palette.primary)
                    progressBackgroundTintList = ColorStateList.valueOf(palette.inputWell)
                    visibility = View.GONE
                    layoutParams = UiLayout.topGapParams(activity)
                }
            addView(progressBar)
            completedFilesBox =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = UiLayout.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(completedFilesBox)
            resultTextView =
                UiLayout.bodyLabel(activity, palette, "", BODY_SP).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    layoutParams = UiLayout.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(resultTextView)
            copyTextBtn =
                UiButtons.tonal(activity, palette, activity.getString(R.string.copy_text)) {
                        val txt = TransferController.current().receivedText
                        dispatch(UiAction.CopyText("fsend text", txt))
                    }
                    .apply {
                        visibility = View.GONE
                        layoutParams = UiLayout.topGapParams(activity)
                    }
            addView(copyTextBtn)
        }

    private fun applyEdgeInsets(scroll: ScrollView, bottomBar: LinearLayout) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                val sys =
                    insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(sys.left, sys.top, sys.right, 0)
                val botInset = maxOf(sys.bottom, ime.bottom)
                bottomBar.setPadding(sys.left, 0, sys.right, botInset)
                insets
            }
        }
    }

    companion object {
        private const val PAGE_PAD_DP = 18
        private const val HEADER_VPAD_DP = 14
        private const val SMALL_GAP_DP = 6
        private const val TITLE_SP = 24f
        private const val CARD_TITLE_SP = 16.5f
        private const val BODY_SP = 14f
        private const val CAPTION_SP = 12.5f
        private const val PROGRESS_MAX = 1000
    }
}

internal object SnapshotFormatter {
    fun tabOwnsSession(snap: TransferSnapshot, activeTab: AppTab): Boolean =
        snap.phase != "idle" &&
            ((activeTab == AppTab.SEND && snap.isSend) ||
                (activeTab == AppTab.RECEIVE && !snap.isSend))

    fun formatOffer(offer: OfferSummary): String {
        val kind = if (offer.isText) "text snippet" else "${offer.fileCount} file(s)"
        val size = BridgeCodec.formatBytes(offer.totalBytes)
        return "Incoming ${offer.displayName} ($kind · $size) from ${offer.peer}"
    }

    fun formatStatusHeadline(snap: TransferSnapshot): String =
        when (snap.phase) {
            "preparing" -> "Preparing encrypted session…"
            "waiting" -> "Waiting for receiver…"
            "connecting" -> "Connecting to sender…"
            "paired" -> "Paired · negotiating post-quantum keys"
            "awaiting_consent",
            "awaiting_accept" -> "Waiting for receiver confirmation"
            "transferring" -> "Transferring ${BridgeCodec.formatBytes(snap.bytesDone)}…"
            "reconnecting" -> "Connection interrupted · reconnecting…"
            "completed" -> if (snap.isSend) "Transfer sent & verified" else "Transfer received"
            "failed" -> "Transfer failed"
            else -> snap.phase
        }

    fun formatStatusDetail(snap: TransferSnapshot): String {
        val parts = mutableListOf<String>()
        if (snap.peer.isNotEmpty()) parts.add("Peer: ${snap.peer}")
        if (snap.route.isNotEmpty()) parts.add(snap.route)
        if (snap.phase == "completed" && snap.verifiedFiles > 0) {
            parts.add("${snap.verifiedFiles} file(s) BLAKE3-verified")
        }
        return parts.joinToString(" · ")
    }

    fun formatResultText(snap: TransferSnapshot): String =
        when {
            snap.errorMessage.isNotEmpty() -> snap.errorMessage
            snap.receivedText.isNotEmpty() -> snap.receivedText
            else -> ""
        }

    fun isValidCodeInput(raw: String): Boolean = QrCodec.parsePayload(raw.trim()) != null

    fun codeValidationText(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() -> ""
            isValidCodeInput(trimmed) -> "Valid share code ✓"
            else -> "Format: abc-defg-jkm (10 letters)"
        }
    }
}
