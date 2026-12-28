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
import dev.johnrinehart.fsend.core.CodeHyphenator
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
    private lateinit var dropzoneTile: LinearLayout
    private lateinit var stagedControlsRow: LinearLayout
    private lateinit var stagedFilesBox: LinearLayout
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
                        addView(it, UiLayout.cardMarginParams(activity))
                    }
                addView(buildComposerCard(), UiLayout.cardMarginParams(activity))
            }
        updateSelectedFiles(emptyList())
        return root
    }

    fun updateSelectedFiles(items: List<TransferFileItem>) {
        stagedFilesBox.removeAllViews()
        val hasFiles = items.isNotEmpty()
        dropzoneTile.visibility = if (hasFiles) View.GONE else View.VISIBLE
        stagedControlsRow.visibility = if (hasFiles) View.VISIBLE else View.GONE
        stagedFilesBox.visibility = if (hasFiles) View.VISIBLE else View.GONE
        for (item in items) {
            val row =
                UiButtons.buildFileRow(activity, palette, item) { dispatch(UiAction.OpenFile(it)) }
            stagedFilesBox.addView(row, UiLayout.topGapParams(activity, SMALL_GAP_DP))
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
            dropzoneTile =
                UiComponents.heroActionTile(
                    activity,
                    palette,
                    HeroTileSpec(
                        glyph = Glyph.UPLOAD_DOC,
                        title = activity.getString(R.string.dropzone_title),
                        subtitle = activity.getString(R.string.dropzone_subtitle),
                    ),
                ) {
                    dispatch(UiAction.PickFiles)
                }
            addView(dropzoneTile)
            stagedControlsRow = buildStagedControlsRow().also(::addView)
            stagedFilesBox =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = UiLayout.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(stagedFilesBox)
            addView(
                UiComponents.sectionDivider(
                    activity,
                    palette,
                    activity.getString(R.string.divider_or_text),
                )
            )
            addComposerInputs(this)
            sendPrimaryBtn =
                UiButtons.primary(activity, palette, activity.getString(R.string.start_send)) {
                        dispatch(UiAction.PrimarySend)
                    }
                    .apply { layoutParams = UiLayout.topGapParams(activity, ACTION_GAP_DP) }
            addView(sendPrimaryBtn)
        }

    private fun addComposerInputs(card: LinearLayout) {
        val textWell =
            UiInputs.createWell(
                activity,
                palette,
                InputSpec(
                    placeholder = activity.getString(R.string.text_hint),
                    inputBits = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                    multiline = true,
                    minLines = MIN_TEXT_LINES,
                ),
            )
        sendTextInput = textWell.editText
        textWell.root.layoutParams = UiLayout.topGapParams(activity, GAP_DP)
        card.addView(textWell.root)

        val pwWell =
            UiInputs.createWell(
                activity,
                palette,
                InputSpec(
                    placeholder = activity.getString(R.string.password_hint),
                    inputBits = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    leadingGlyph = Glyph.LOCK,
                ),
            )
        sendPasswordInput = pwWell.editText
        pwWell.root.layoutParams = UiLayout.topGapParams(activity)
        card.addView(pwWell.root)
    }

    private fun buildStagedControlsRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            addView(
                UiButtons.tonal(activity, palette, activity.getString(R.string.pick_more_files)) {
                    dispatch(UiAction.PickFiles)
                },
                UiLayout.weightedRowParams(activity, endGap = true),
            )
            addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.clear_files)) {
                    dispatch(UiAction.ClearFiles)
                }
            )
        }

    private fun buildQrCodeHeroCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_HORIZONTAL
            addView(
                UiLayout.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.ready_to_pair_title),
                    CARD_TITLE_SP,
                )
            )
            val qrPad = UiComponents.dp(activity, GAP_DP)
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
                UiLayout.bodyLabel(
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
        UiLayout.boldLabel(activity, palette, "", CODE_SP).apply {
            typeface = Typeface.MONOSPACE
            letterSpacing = CODE_TRACKING
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
            background =
                UiComponents.roundedBg(
                    activity,
                    palette.inputWell,
                    CODE_PILL_RADIUS_DP,
                    palette.outlineStrong,
                )
            val hpad = UiComponents.dp(activity, CODE_HPAD_DP)
            val vpad = UiComponents.dp(activity, GAP_DP)
            setPadding(hpad, vpad, hpad, vpad)
        }

    private fun buildCodeActionsRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = UiLayout.topGapParams(activity)
            addView(
                UiButtons.tonal(activity, palette, activity.getString(R.string.copy_code)) {
                    dispatch(UiAction.CopyText("fsend code", shareCodeView.text.toString()))
                },
                UiLayout.weightedRowParams(activity, endGap = true),
            )
            addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.share_code)) {
                    dispatch(UiAction.ShareCode(shareCodeView.text.toString()))
                },
                UiLayout.weightedRowParams(activity),
            )
        }

    companion object {
        private const val CARD_TITLE_SP = 17f
        private const val CODE_SP = 22f
        private const val CODE_TRACKING = 0.04f
        private const val CAPTION_SP = 12.5f
        private const val QR_PREVIEW_DP = 216
        private const val QR_RADIUS_DP = 18f
        private const val CODE_PILL_RADIUS_DP = 14f
        private const val CODE_HPAD_DP = 20
        private const val GAP_DP = 10
        private const val SMALL_GAP_DP = 6
        private const val ACTION_GAP_DP = 16
        private const val MIN_TEXT_LINES = 3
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
                        addView(it, UiLayout.cardMarginParams(activity))
                    }
                addView(buildReceiveCard(), UiLayout.cardMarginParams(activity))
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
                UiComponents.heroActionTile(
                    activity,
                    palette,
                    HeroTileSpec(
                        glyph = Glyph.QR,
                        title = activity.getString(R.string.scan_qr_button),
                        subtitle = activity.getString(R.string.scan_qr_hero_sub),
                    ),
                ) {
                    dispatch(UiAction.OpenQrScanner)
                }
            )
            addView(
                UiComponents.sectionDivider(
                    activity,
                    palette,
                    activity.getString(R.string.divider_or_code),
                )
            )
            codeValidLabel =
                UiLayout.bodyLabel(activity, palette, "", CAPTION_SP, muted = true).apply {
                    visibility = View.GONE
                    layoutParams = UiLayout.topGapParams(activity, SMALL_GAP_DP)
                }
            addView(buildCodeEntryRow())
            addView(codeValidLabel)
            val pwWell =
                UiInputs.createWell(
                    activity,
                    palette,
                    InputSpec(
                        placeholder = activity.getString(R.string.password_hint),
                        inputBits =
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                        leadingGlyph = Glyph.LOCK,
                    ),
                )
            recvPasswordInput = pwWell.editText
            pwWell.root.layoutParams = UiLayout.topGapParams(activity)
            addView(pwWell.root)
            recvPrimaryBtn =
                UiButtons.primary(activity, palette, activity.getString(R.string.start_receive)) {
                        dispatch(UiAction.PrimaryReceive)
                    }
                    .apply { layoutParams = UiLayout.topGapParams(activity, ACTION_GAP_DP) }
            addView(recvPrimaryBtn)
        }

    private fun buildCodeEntryRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = UiLayout.topGapParams(activity, GAP_DP)
            val codeWell = buildAutoHyphenatingCodeWell()
            recvCodeInput = codeWell.editText
            addView(codeWell.root, UiLayout.weightedRowParams(activity, endGap = true))
            addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.paste_code)) {
                    dispatch(UiAction.PasteCode)
                }
            )
        }

    private fun buildAutoHyphenatingCodeWell(): InputWell {
        val well =
            UiInputs.createWell(
                activity,
                palette,
                InputSpec(
                    placeholder = activity.getString(R.string.code_hint),
                    inputBits =
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                    textSp = InputSpec.CODE_INPUT_SP,
                    typeface = Typeface.MONOSPACE,
                    tracking = CODE_TRACKING,
                ),
            )
        val edit = well.editText
        edit.addTextChangedListener(
            object : TextWatcher {
                private var formatting = false
                private var deletedHyphen = false

                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) {
                    if (!formatting) {
                        deletedHyphen = count == 1 && after == 0 && s != null && s[start] == '-'
                    }
                }

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                ) = Unit

                override fun afterTextChanged(s: Editable?) {
                    if (formatting || s == null) return
                    val raw = s.toString()
                    val res =
                        CodeHyphenator.format(
                            raw = raw,
                            cursor = edit.selectionStart.coerceAtLeast(0),
                            deletedHyphenBeforeCursor = deletedHyphen,
                        )
                    deletedHyphen = false
                    if (res.text != raw) {
                        formatting = true
                        s.replace(0, s.length, res.text)
                        edit.setSelection(res.cursor.coerceIn(0, s.length))
                        formatting = false
                    }
                    updateValidationFeedback(s.toString())
                }
            }
        )
        return well
    }

    private fun updateValidationFeedback(current: String) {
        val msg = SnapshotFormatter.codeValidationText(current)
        if (msg.isEmpty()) {
            codeValidLabel.visibility = View.GONE
            return
        }
        codeValidLabel.visibility = View.VISIBLE
        codeValidLabel.text = msg
        val valid = SnapshotFormatter.isValidCodeInput(current)
        codeValidLabel.setTextColor(if (valid) palette.okFg else palette.textMuted)
    }

    private fun buildOfferConsentCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            visibility = View.GONE
            offerDetailView = UiLayout.boldLabel(activity, palette, "", BODY_SP).also(::addView)
            val row =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = UiLayout.topGapParams(activity)
                }
            row.addView(
                UiButtons.primary(activity, palette, activity.getString(R.string.accept_offer)) {
                    TransferController.answerOffer(true)
                },
                UiLayout.weightedRowParams(activity, endGap = true),
            )
            row.addView(
                UiButtons.outlined(activity, palette, activity.getString(R.string.decline_offer)) {
                    TransferController.answerOffer(false)
                },
                UiLayout.weightedRowParams(activity),
            )
            addView(row)
        }

    companion object {
        private const val BODY_SP = 14.5f
        private const val CODE_TRACKING = 0.04f
        private const val CAPTION_SP = 12f
        private const val GAP_DP = 10
        private const val SMALL_GAP_DP = 6
        private const val ACTION_GAP_DP = 16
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
        slots.clear()
        val vpad = UiComponents.dp(activity, NAV_VPAD_DP)
        val row =
            LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, vpad, 0, vpad)
                addView(
                    createItem(AppTab.SEND, Glyph.SEND, R.string.tab_send),
                    UiLayout.weightedRowParams(activity),
                )
                addView(
                    createItem(AppTab.RECEIVE, Glyph.RECEIVE, R.string.tab_receive),
                    UiLayout.weightedRowParams(activity),
                )
                addView(
                    createItem(AppTab.SETTINGS, Glyph.SETTINGS, R.string.tab_settings),
                    UiLayout.weightedRowParams(activity),
                )
            }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.navBg)
            addView(UiComponents.hairlineView(activity, palette.hairline))
            addView(row)
        }
    }

    fun highlight(activeTab: AppTab) {
        for (slot in slots) {
            val selected = slot.tab == activeTab
            slot.pill.background =
                if (selected) {
                    UiComponents.roundedBg(
                        activity,
                        palette.navPill,
                        NAV_PILL_RADIUS_DP,
                        palette.navPillBorder,
                    )
                } else {
                    null
                }
            slot.icon.setTint(if (selected) palette.onPrimary else palette.textMuted)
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
            UiLayout.boldLabel(activity, palette, activity.getString(titleRes), NAV_TEXT_SP).apply {
                gravity = Gravity.CENTER
                setPadding(0, UiComponents.dp(activity, LABEL_TOP_DP), 0, 0)
            }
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
        const val NAV_VPAD_DP = 10
        private const val NAV_PILL_HPAD_DP = 22
        private const val NAV_PILL_VPAD_DP = 6
        private const val LABEL_TOP_DP = 4
        private const val NAV_PILL_RADIUS_DP = 999f
        private const val NAV_TEXT_SP = 12f
    }
}
