package dev.johnrinehart.fsend

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.johnrinehart.fsend.core.OfferSummary

internal class SendTabViews(
    private val activity: Activity,
    private val palette: ThemePalette,
    private val dispatch: (UiAction) -> Unit,
) {
    lateinit var root: LinearLayout
    lateinit var sendTextInput: EditText
    lateinit var sendPasswordInput: EditText
    lateinit var sendPrimaryBtn: Button
    private lateinit var stagedFilesBox: LinearLayout
    private lateinit var pickFilesBtn: Button
    private lateinit var clearFilesBtn: Button
    private lateinit var codeCard: LinearLayout
    private lateinit var qrImageView: ImageView
    private lateinit var shareCodeView: TextView
    private var lastQrRenderedUri: String = ""

    fun build(): LinearLayout {
        root =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                codeCard =
                    buildQrCodeHeroCard().also {
                        addView(it, UiComponents.cardMarginParams(activity))
                    }
                addView(buildComposerCard(), UiComponents.cardMarginParams(activity))
            }
        updateSelectedFiles(emptyList())
        return root
    }

    fun updateSelectedFiles(items: List<TransferFileItem>) {
        stagedFilesBox.removeAllViews()
        clearFilesBtn.visibility = if (items.isNotEmpty()) View.VISIBLE else View.GONE
        pickFilesBtn.layoutParams =
            UiComponents.weightedRowParams(activity, endGap = items.isNotEmpty())
        if (items.isEmpty()) {
            stagedFilesBox.addView(
                UiComponents.bodyLabel(
                    activity,
                    palette,
                    activity.getString(R.string.no_files_selected),
                    CAPTION_SP,
                    muted = true,
                )
            )
            return
        }
        for (item in items) {
            val row =
                UiButtons.buildFileRow(activity, palette, item) { dispatch(UiAction.OpenFile(it)) }
            stagedFilesBox.addView(row, UiComponents.topGapParams(activity, SMALL_GAP_DP))
        }
    }

    fun render(snap: TransferSnapshot, visible: Boolean) {
        root.visibility = if (visible) View.VISIBLE else View.GONE
        sendPrimaryBtn.text =
            activity.getString(if (snap.active) R.string.cancel_transfer else R.string.start_send)
        if (snap.shareCode.isEmpty() || !visible) {
            codeCard.visibility = View.GONE
            return
        }
        codeCard.visibility = View.VISIBLE
        shareCodeView.text = snap.shareCode
        if (snap.qrUri.isNotEmpty() && snap.qrUri != lastQrRenderedUri) {
            val qrPx = UiComponents.dp(activity, QR_PREVIEW_DP)
            QrBitmaps.render(snap.qrUri, qrPx)?.let { bmp ->
                qrImageView.setImageBitmap(bmp)
                lastQrRenderedUri = snap.qrUri
            }
        }
    }

    private fun buildComposerCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            addView(
                UiComponents.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.send_card_title),
                    CARD_TITLE_SP,
                )
            )
            addView(buildFilePickerRow())
            stagedFilesBox =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = UiComponents.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(stagedFilesBox)
            sendTextInput =
                UiComponents.filledInput(
                        activity,
                        palette,
                        activity.getString(R.string.text_hint),
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    )
                    .apply {
                        minLines = MIN_TEXT_LINES
                        layoutParams = UiComponents.topGapParams(activity)
                    }
            addView(sendTextInput)
            sendPasswordInput =
                UiComponents.filledInput(
                        activity,
                        palette,
                        activity.getString(R.string.password_hint),
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    )
                    .apply { layoutParams = UiComponents.topGapParams(activity) }
            addView(sendPasswordInput)
            sendPrimaryBtn =
                UiButtons.primary(activity, palette, activity.getString(R.string.start_send)) {
                        dispatch(UiAction.PrimarySend)
                    }
                    .apply { layoutParams = UiComponents.topGapParams(activity, ACTION_GAP_DP) }
            addView(sendPrimaryBtn)
        }

    private fun buildFilePickerRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = UiComponents.topGapParams(activity)
            pickFilesBtn =
                UiButtons.tonal(activity, palette, activity.getString(R.string.pick_files)) {
                    dispatch(UiAction.PickFiles)
                }
            addView(pickFilesBtn, UiComponents.weightedRowParams(activity, endGap = false))
            clearFilesBtn =
                UiButtons.outlined(activity, palette, activity.getString(R.string.clear_files)) {
                        dispatch(UiAction.ClearFiles)
                    }
                    .apply { visibility = View.GONE }
            addView(clearFilesBtn)
        }

    private fun buildQrCodeHeroCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                UiComponents.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.ready_to_pair_title),
                    CARD_TITLE_SP,
                )
            )
            val qrPad = UiComponents.dp(activity, SMALL_GAP_DP)
            qrImageView =
                ImageView(activity).apply {
                    background = UiComponents.roundedBg(activity, Color.WHITE, QR_RADIUS_DP)
                    setPadding(qrPad, qrPad, qrPad, qrPad)
                    layoutParams =
                        LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            .apply { topMargin = UiComponents.dp(activity, GAP_DP) }
                    setOnClickListener { dispatch(UiAction.ShowFullscreenQr) }
                }
            addView(qrImageView)
            addView(
                UiComponents.bodyLabel(
                        activity,
                        palette,
                        activity.getString(R.string.qr_tap_enlarge),
                        CAPTION_SP,
                        muted = true,
                    )
                    .apply { setPadding(0, qrPad, 0, qrPad) }
            )
            shareCodeView = buildShareCodePill().also(::addView)
            addView(buildCodeActionsRow())
        }

    private fun buildShareCodePill(): TextView =
        UiComponents.boldLabel(activity, palette, "", CODE_SP).apply {
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
            background = UiComponents.roundedBg(activity, palette.surfaceHigh, CODE_PILL_RADIUS_DP)
            val hpad = UiComponents.dp(activity, CODE_HPAD_DP)
            val vpad = UiComponents.dp(activity, GAP_DP)
            setPadding(hpad, vpad, hpad, vpad)
        }

    private fun buildCodeActionsRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = UiComponents.topGapParams(activity)
            addView(
                UiButtons.tonal(activity, palette, activity.getString(R.string.copy_code)) {
                    dispatch(UiAction.CopyText("fsend code", shareCodeView.text.toString()))
                },
                UiComponents.weightedRowParams(activity, endGap = true),
            )
            addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.share_code)) {
                    dispatch(UiAction.ShareCode(shareCodeView.text.toString()))
                },
                UiComponents.weightedRowParams(activity),
            )
        }

    companion object {
        private const val CARD_TITLE_SP = 17f
        private const val CODE_SP = 22f
        private const val CAPTION_SP = 12.5f
        private const val QR_PREVIEW_DP = 210
        private const val QR_RADIUS_DP = 18f
        private const val CODE_PILL_RADIUS_DP = 14f
        private const val CODE_HPAD_DP = 18
        private const val GAP_DP = 10
        private const val SMALL_GAP_DP = 6
        private const val ACTION_GAP_DP = 14
        private const val MIN_TEXT_LINES = 2
    }
}

internal class ReceiveTabViews(
    private val activity: Activity,
    private val palette: ThemePalette,
    private val dispatch: (UiAction) -> Unit,
) {
    lateinit var root: LinearLayout
    lateinit var recvCodeInput: EditText
    lateinit var recvPasswordInput: EditText
    private lateinit var codeValidLabel: TextView
    private lateinit var recvPrimaryBtn: Button
    private lateinit var offerCard: LinearLayout
    private lateinit var offerDetailView: TextView

    fun build(): LinearLayout {
        root =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                offerCard =
                    buildOfferConsentCard().also {
                        addView(it, UiComponents.cardMarginParams(activity))
                    }
                addView(buildReceiveCard(), UiComponents.cardMarginParams(activity))
            }
        return root
    }

    fun render(snap: TransferSnapshot, visible: Boolean) {
        root.visibility = if (visible) View.VISIBLE else View.GONE
        recvPrimaryBtn.text =
            activity.getString(
                if (snap.active) R.string.cancel_transfer else R.string.start_receive
            )
        val offer: OfferSummary? = snap.pendingOffer
        if (offer != null && visible) {
            offerCard.visibility = View.VISIBLE
            offerDetailView.text = SnapshotFormatter.formatOffer(offer)
        } else {
            offerCard.visibility = View.GONE
        }
    }

    private fun buildReceiveCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            addView(
                UiComponents.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.recv_card_title),
                    CARD_TITLE_SP,
                )
            )
            addView(
                UiButtons.tonal(activity, palette, activity.getString(R.string.scan_qr_button)) {
                        dispatch(UiAction.OpenQrScanner)
                    }
                    .apply { layoutParams = UiComponents.topGapParams(activity) }
            )
            addView(buildCodeEntryRow())
            codeValidLabel =
                UiComponents.bodyLabel(activity, palette, "", CAPTION_SP, muted = true).apply {
                    layoutParams = UiComponents.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(codeValidLabel)
            recvPasswordInput =
                UiComponents.filledInput(
                        activity,
                        palette,
                        activity.getString(R.string.password_hint),
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    )
                    .apply { layoutParams = UiComponents.topGapParams(activity) }
            addView(recvPasswordInput)
            recvPrimaryBtn =
                UiButtons.primary(activity, palette, activity.getString(R.string.start_receive)) {
                        dispatch(UiAction.PrimaryReceive)
                    }
                    .apply { layoutParams = UiComponents.topGapParams(activity, ACTION_GAP_DP) }
            addView(recvPrimaryBtn)
        }

    private fun buildCodeEntryRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = UiComponents.topGapParams(activity)
            recvCodeInput = buildCodeInput()
            addView(recvCodeInput, UiComponents.weightedRowParams(activity, endGap = true))
            addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.paste_code)) {
                    dispatch(UiAction.PasteCode)
                }
            )
        }

    private fun buildCodeInput(): EditText =
        UiComponents.filledInput(
                activity,
                palette,
                activity.getString(R.string.code_hint),
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            )
            .apply {
                textSize = CODE_INPUT_SP
                typeface = Typeface.MONOSPACE
                addTextChangedListener(
                    object : TextWatcher {
                        override fun beforeTextChanged(
                            s: CharSequence?,
                            st: Int,
                            c: Int,
                            a: Int,
                        ) = Unit

                        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit

                        override fun afterTextChanged(s: Editable?) {
                            val raw = s?.toString().orEmpty()
                            codeValidLabel.text = SnapshotFormatter.codeValidationText(raw)
                        }
                    }
                )
            }

    private fun buildOfferConsentCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            visibility = View.GONE
            offerDetailView = UiComponents.boldLabel(activity, palette, "", BODY_SP).also(::addView)
            val row =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = UiComponents.topGapParams(activity)
                }
            row.addView(
                UiButtons.primary(activity, palette, activity.getString(R.string.accept_offer)) {
                    TransferController.answerOffer(true)
                },
                UiComponents.weightedRowParams(activity, endGap = true),
            )
            row.addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.decline_offer)) {
                    TransferController.answerOffer(false)
                },
                UiComponents.weightedRowParams(activity),
            )
            addView(row)
        }

    companion object {
        private const val CARD_TITLE_SP = 17f
        private const val BODY_SP = 14.5f
        private const val CODE_INPUT_SP = 13.5f
        private const val CAPTION_SP = 12.5f
        private const val SMALL_GAP_DP = 6
        private const val ACTION_GAP_DP = 14
    }
}

internal class BottomNavViews(
    private val activity: Activity,
    private val palette: ThemePalette,
    private val dispatch: (UiAction) -> Unit,
) {
    private data class NavSlot(
        val tab: AppTab,
        val pill: LinearLayout,
        val icon: VectorIconView,
        val label: TextView,
    )

    private val slots = ArrayList<NavSlot>()

    fun build(): LinearLayout {
        val vpad = UiComponents.dp(activity, NAV_VPAD_DP)
        slots.clear()
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(palette.surface)
            setPadding(0, vpad, 0, vpad)
            addView(
                createItem(AppTab.SEND, Glyph.SEND, R.string.tab_send),
                UiComponents.weightedRowParams(activity),
            )
            addView(
                createItem(AppTab.RECEIVE, Glyph.RECEIVE, R.string.tab_receive),
                UiComponents.weightedRowParams(activity),
            )
            addView(
                createItem(AppTab.SETTINGS, Glyph.SETTINGS, R.string.tab_settings),
                UiComponents.weightedRowParams(activity),
            )
        }
    }

    fun highlight(activeTab: AppTab) {
        for (slot in slots) {
            val selected = slot.tab == activeTab
            slot.pill.background =
                if (selected) {
                    UiComponents.roundedBg(activity, palette.tonal, NAV_PILL_RADIUS_DP)
                } else {
                    null
                }
            slot.icon.setTint(if (selected) palette.onTonal else palette.textMuted)
            slot.label.setTextColor(if (selected) palette.textPrimary else palette.textMuted)
        }
    }

    private fun createItem(tab: AppTab, glyph: Glyph, titleRes: Int): View {
        val icon = VectorIconView(activity, glyph, palette.textMuted)
        val hpad = UiComponents.dp(activity, NAV_PILL_HPAD_DP)
        val vpad = UiComponents.dp(activity, NAV_PILL_VPAD_DP)
        val pill =
            LinearLayout(activity).apply {
                gravity = Gravity.CENTER
                setPadding(hpad, vpad, hpad, vpad)
                addView(icon)
            }
        val label =
            UiComponents.boldLabel(activity, palette, activity.getString(titleRes), NAV_TEXT_SP)
                .apply { gravity = Gravity.CENTER }
        slots.add(NavSlot(tab, pill, icon, label))
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            setOnClickListener { dispatch(UiAction.SelectTab(tab)) }
            addView(
                pill,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                label,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }

    companion object {
        const val NAV_VPAD_DP = 8
        private const val NAV_PILL_HPAD_DP = 20
        private const val NAV_PILL_VPAD_DP = 5
        private const val NAV_PILL_RADIUS_DP = 999f
        private const val NAV_TEXT_SP = 12f
    }
}
