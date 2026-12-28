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

    private lateinit var serverChip: TextView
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
        val contentCol =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                addView(buildTopHeader())
                addView(sendTab.build())
                addView(receiveTab.build())
                statusCard =
                    buildStatusAndResultsCard().also {
                        addView(it, UiComponents.cardMarginParams(activity))
                    }
                settingsContainer = settingsSection.build(versionLabel).also(::addView)
            }

        val scroll =
            ScrollView(activity).apply {
                isFillViewport = true
                clipToPadding = false
                addView(contentCol)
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
        val (textVal, bg, fg) =
            when {
                localOnly ->
                    Triple(
                        activity.getString(R.string.chip_local_only),
                        palette.tonal,
                        palette.onTonal,
                    )
                hasPw -> Triple("$host · Key ✓", palette.okBg, palette.okFg)
                else -> Triple("$host · Set Key", palette.warnBg, palette.warnFg)
            }
        serverChip.text = textVal
        serverChip.setTextColor(fg)
        serverChip.background = UiComponents.roundedBg(activity, bg, PILL_RADIUS_DP)
        val hpad = UiComponents.dp(activity, GAP_DP)
        val vpad = UiComponents.dp(activity, SMALL_GAP_DP)
        serverChip.setPadding(hpad, vpad, hpad, vpad)
    }

    fun render(snap: TransferSnapshot, activeTab: AppTab) {
        sendTab.render(snap, activeTab == AppTab.SEND)
        receiveTab.render(snap, activeTab == AppTab.RECEIVE)
        settingsContainer.visibility = if (activeTab == AppTab.SETTINGS) View.VISIBLE else View.GONE
        bottomNav.highlight(activeTab)
        renderStatusCard(snap, activeTab)
    }

    private fun renderStatusCard(snap: TransferSnapshot, activeTab: AppTab) {
        if (activeTab == AppTab.SETTINGS || snap.phase == "idle") {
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

        val displayItems = if (snap.isSend) snap.sentItems else snap.savedItems
        val sig = "${snap.sessionId}:${snap.phase}:${displayItems.joinToString { it.openUri }}"
        if (sig != lastFileRenderSig) {
            lastFileRenderSig = sig
            completedFilesBox.removeAllViews()
            if (snap.phase == "completed") {
                for (item in displayItems) {
                    val row =
                        UiButtons.buildFileRow(activity, palette, item) {
                            dispatch(UiAction.OpenFile(it))
                        }
                    completedFilesBox.addView(
                        row,
                        UiComponents.topGapParams(activity, SMALL_GAP_DP),
                    )
                }
            }
        }

        val textBody = SnapshotFormatter.formatResultText(snap)
        resultTextView.text = textBody
        resultTextView.visibility = if (textBody.isNotEmpty()) View.VISIBLE else View.GONE
        copyTextBtn.visibility = if (snap.receivedText.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun buildTopHeader(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, UiComponents.dp(activity, HEADER_BOT_DP))
            val titleCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(
                UiComponents.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.app_name),
                    TITLE_SP,
                )
            )
            titleCol.addView(
                UiComponents.bodyLabel(
                    activity,
                    palette,
                    activity.getString(R.string.subtitle),
                    CAPTION_SP,
                    muted = true,
                )
            )
            addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            serverChip =
                UiButtons.statusChip(activity, "", PillStyle(palette.tonal, palette.onTonal)) {
                    dispatch(UiAction.SelectTab(AppTab.SETTINGS))
                }
            addView(serverChip)
        }

    private fun buildStatusAndResultsCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            visibility = View.GONE
            statusTitleView =
                UiComponents.boldLabel(activity, palette, "", CARD_TITLE_SP).also(::addView)
            statusMetaView =
                UiComponents.bodyLabel(activity, palette, "", CAPTION_SP, muted = true).apply {
                    layoutParams = UiComponents.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(statusMetaView)
            progressBar =
                ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = PROGRESS_MAX
                    progressTintList = ColorStateList.valueOf(palette.primary)
                    progressBackgroundTintList = ColorStateList.valueOf(palette.surfaceHigh)
                    visibility = View.GONE
                    layoutParams = UiComponents.topGapParams(activity)
                }
            addView(progressBar)
            completedFilesBox =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = UiComponents.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(completedFilesBox)
            resultTextView =
                UiComponents.bodyLabel(activity, palette, "", BODY_SP).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    layoutParams = UiComponents.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(resultTextView)
            copyTextBtn =
                UiButtons.tonal(activity, palette, activity.getString(R.string.copy_text)) {
                        val txt = TransferController.current().receivedText
                        dispatch(UiAction.CopyText("fsend text", txt))
                    }
                    .apply {
                        visibility = View.GONE
                        layoutParams = UiComponents.topGapParams(activity)
                    }
            addView(copyTextBtn)
        }

    private fun applyEdgeInsets(scroll: ScrollView, bottomBar: LinearLayout) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val baseVpad = UiComponents.dp(activity, BottomNavViews.NAV_VPAD_DP)
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                val sys =
                    insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(sys.left, sys.top, sys.right, 0)
                val botInset = maxOf(sys.bottom, ime.bottom)
                bottomBar.setPadding(sys.left, baseVpad, sys.right, baseVpad + botInset)
                insets
            }
        }
    }

    companion object {
        private const val PAGE_PAD_DP = 18
        private const val HEADER_BOT_DP = 14
        private const val GAP_DP = 10
        private const val SMALL_GAP_DP = 6
        private const val PILL_RADIUS_DP = 999f
        private const val TITLE_SP = 26f
        private const val CARD_TITLE_SP = 17f
        private const val BODY_SP = 14.5f
        private const val CAPTION_SP = 12.5f
        private const val PROGRESS_MAX = 1000
    }
}

internal object SnapshotFormatter {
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

    fun codeValidationText(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() -> ""
            QrCodec.parsePayload(trimmed) != null -> "Valid fsend share code"
            else -> "Incomplete or invalid share code"
        }
    }
}
