package dev.johnrinehart.fsend

import android.app.Activity
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import dev.johnrinehart.fsend.core.BridgeCodec
import dev.johnrinehart.fsend.core.NativeBridge
import dev.johnrinehart.fsend.core.OfferSummary
import kotlin.math.roundToInt

internal class MainViews(
    private val activity: Activity,
    private val dispatch: (UiAction) -> Unit,
) {
    private val pad = (BASE_PAD_DP * activity.resources.displayMetrics.density).roundToInt()

    lateinit var sendContainer: LinearLayout
    lateinit var recvContainer: LinearLayout
    lateinit var tabSendBtn: Button
    lateinit var tabRecvBtn: Button
    lateinit var selectedFilesLabel: TextView
    lateinit var sendTextInput: EditText
    lateinit var codeCard: LinearLayout
    lateinit var shareCodeView: TextView
    lateinit var recvCodeInput: EditText
    lateinit var codeValidLabel: TextView
    lateinit var autoAcceptSwitch: Switch
    lateinit var localOnlySwitch: Switch
    lateinit var passwordInput: EditText
    lateinit var serverInput: EditText
    lateinit var serverPasswordInput: EditText
    lateinit var offerCard: LinearLayout
    lateinit var offerDetailView: TextView
    lateinit var statusView: TextView
    lateinit var progressBar: ProgressBar
    lateinit var resultView: TextView
    lateinit var copyTextBtn: Button
    lateinit var primaryActionBtn: Button

    fun buildRoot(versionLabel: String): View {
        val root =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
            }
        root.addView(
            ViewWidgets.label(
                activity,
                activity.getString(R.string.app_name),
                TITLE_SP,
                bold = true,
            )
        )
        val subtitle = "${activity.getString(R.string.subtitle)} · $versionLabel"
        root.addView(ViewWidgets.label(activity, subtitle, CAPTION_SP, muted = true))

        val tabRow =
            LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, pad / 2, 0, pad / 2)
            }
        tabSendBtn =
            ViewWidgets.actionButton(activity, activity.getString(R.string.tab_send)) {
                dispatch(UiAction.SelectTab(true))
            }
        tabRecvBtn =
            ViewWidgets.actionButton(activity, activity.getString(R.string.tab_receive)) {
                dispatch(UiAction.SelectTab(false))
            }
        tabRow.addView(tabSendBtn, ViewWidgets.weightedParams())
        tabRow.addView(tabRecvBtn, ViewWidgets.weightedParams())
        root.addView(tabRow)

        sendContainer = buildSendSection()
        recvContainer = buildReceiveSection()
        root.addView(sendContainer)
        root.addView(recvContainer)
        root.addView(buildOptionsSection())
        root.addView(buildStatusSection())

        val scroll =
            ScrollView(activity).apply {
                clipToPadding = false
                addView(root)
            }
        ViewWidgets.applySystemBarInsets(scroll)
        return scroll
    }

    fun refreshServerPasswordHint(hasSaved: Boolean) {
        val resId =
            if (hasSaved) {
                R.string.server_password_saved_hint
            } else {
                R.string.server_password_hint
            }
        serverPasswordInput.hint = activity.getString(resId)
    }

    fun updateSelectedFiles(directPaths: List<String>, pickedUris: List<Uri>) {
        selectedFilesLabel.text =
            when {
                directPaths.isNotEmpty() -> "Staged: ${directPaths.joinToString()}"
                pickedUris.isNotEmpty() -> "${pickedUris.size} file(s) selected"
                else -> activity.getString(R.string.no_files_selected)
            }
    }

    fun render(snap: TransferSnapshot, sendTabSelected: Boolean) {
        sendContainer.visibility = if (sendTabSelected) View.VISIBLE else View.GONE
        recvContainer.visibility = if (sendTabSelected) View.GONE else View.VISIBLE
        tabSendBtn.isEnabled = !sendTabSelected
        tabRecvBtn.isEnabled = sendTabSelected

        primaryActionBtn.text = SnapshotFormatter.primaryButtonText(activity, snap, sendTabSelected)
        codeCard.visibility =
            if (snap.shareCode.isNotEmpty() && sendTabSelected) View.VISIBLE else View.GONE
        shareCodeView.text = snap.shareCode

        val offer = snap.pendingOffer
        if (offer != null && !sendTabSelected) {
            offerCard.visibility = View.VISIBLE
            offerDetailView.text = SnapshotFormatter.formatOffer(offer)
        } else {
            offerCard.visibility = View.GONE
        }

        statusView.text = SnapshotFormatter.formatStatus(snap)
        if (snap.active && snap.totalBytes > 0L) {
            progressBar.visibility = View.VISIBLE
            progressBar.progress = ((snap.bytesDone * PROGRESS_MAX) / snap.totalBytes).toInt()
        } else {
            progressBar.visibility = View.GONE
        }
        resultView.text = SnapshotFormatter.formatResult(snap)
        copyTextBtn.visibility = if (snap.receivedText.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun buildSendSection(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(
                ViewWidgets.actionButton(activity, activity.getString(R.string.pick_files)) {
                    dispatch(UiAction.PickFiles)
                },
                ViewWidgets.weightedParams(),
            )
            row.addView(
                ViewWidgets.actionButton(activity, activity.getString(R.string.clear_files)) {
                    dispatch(UiAction.ClearFiles)
                },
                ViewWidgets.weightedParams(),
            )
            addView(row)
            selectedFilesLabel =
                ViewWidgets.label(
                        activity,
                        activity.getString(R.string.no_files_selected),
                        BODY_SP,
                        muted = true,
                    )
                    .also(::addView)
            sendTextInput =
                EditText(context).apply {
                    hint = activity.getString(R.string.text_hint)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
            addView(sendTextInput)
            codeCard = buildCodeCard().also(::addView)
        }

    private fun buildCodeCard(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, pad / 2, 0, pad / 2)
            shareCodeView =
                ViewWidgets.label(activity, "", CODE_SP, bold = true).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                }
            addView(shareCodeView)
            val codeActions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            codeActions.addView(
                ViewWidgets.actionButton(activity, activity.getString(R.string.copy_code)) {
                    dispatch(UiAction.CopyText("fsend code", shareCodeView.text.toString()))
                },
                ViewWidgets.weightedParams(),
            )
            codeActions.addView(
                ViewWidgets.actionButton(activity, activity.getString(R.string.share_code)) {
                    dispatch(UiAction.ShareCode(shareCodeView.text.toString()))
                },
                ViewWidgets.weightedParams(),
            )
            addView(codeActions)
        }

    private fun buildReceiveSection(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val inputRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            recvCodeInput = ViewWidgets.buildCodeInput(activity) { codeValidLabel.text = it }
            inputRow.addView(recvCodeInput, ViewWidgets.weightedParams())
            inputRow.addView(
                ViewWidgets.actionButton(activity, activity.getString(R.string.paste_code)) {
                    dispatch(UiAction.PasteCode)
                }
            )
            addView(inputRow)
            codeValidLabel =
                ViewWidgets.label(activity, "", CAPTION_SP, muted = true).also(::addView)
            autoAcceptSwitch =
                Switch(context).apply {
                    text = activity.getString(R.string.auto_accept)
                    isChecked = false
                    setPadding(0, pad / 2, 0, pad / 2)
                }
            addView(autoAcceptSwitch)
            offerCard = buildOfferCard().also(::addView)
        }

    private fun buildOfferCard(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, pad / 2, 0, pad / 2)
            offerDetailView = ViewWidgets.label(activity, "", BODY_SP, bold = true).also(::addView)
            val decisionRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            decisionRow.addView(
                ViewWidgets.actionButton(activity, activity.getString(R.string.accept_offer)) {
                    TransferController.answerOffer(true)
                },
                ViewWidgets.weightedParams(),
            )
            decisionRow.addView(
                ViewWidgets.actionButton(activity, activity.getString(R.string.decline_offer)) {
                    TransferController.answerOffer(false)
                },
                ViewWidgets.weightedParams(),
            )
            addView(decisionRow)
        }

    private fun buildOptionsSection(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, pad / 2, 0, pad / 2)
            localOnlySwitch =
                Switch(context).apply {
                    text = activity.getString(R.string.local_only)
                    isChecked = false
                }
            addView(localOnlySwitch)
            passwordInput =
                EditText(context).apply {
                    hint = activity.getString(R.string.password_hint)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            addView(passwordInput)
            serverInput =
                EditText(context).apply {
                    hint = activity.getString(R.string.server_hint)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                }
            addView(serverInput)
            serverPasswordInput =
                EditText(context).apply {
                    hint = activity.getString(R.string.server_password_hint)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            addView(serverPasswordInput)
        }

    private fun buildStatusSection(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            primaryActionBtn =
                ViewWidgets.actionButton(activity, activity.getString(R.string.start_send)) {
                        dispatch(UiAction.Primary)
                    }
                    .also(::addView)
            statusView =
                ViewWidgets.label(
                        activity,
                        activity.getString(R.string.status_idle),
                        BODY_SP,
                        bold = true,
                    )
                    .also(::addView)
            progressBar =
                ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = PROGRESS_MAX
                    visibility = View.GONE
                }
            addView(progressBar)
            resultView =
                ViewWidgets.label(activity, "", CAPTION_SP).apply {
                    setTextIsSelectable(true)
                    typeface = Typeface.MONOSPACE
                }
            addView(resultView)
            copyTextBtn =
                ViewWidgets.actionButton(activity, activity.getString(R.string.copy_text)) {
                        val txt = TransferController.current().receivedText
                        dispatch(UiAction.CopyText("fsend text", txt))
                    }
                    .apply { visibility = View.GONE }
            addView(copyTextBtn)
        }

    companion object {
        private const val BASE_PAD_DP = 16
        private const val TITLE_SP = 28f
        private const val CODE_SP = 24f
        private const val BODY_SP = 16f
        private const val CAPTION_SP = 13f
        private const val PROGRESS_MAX = 1000
    }
}

private object ViewWidgets {
    private const val LABEL_VPAD_DP = 4

    fun buildCodeInput(activity: Activity, onStatusChange: (String) -> Unit): EditText =
        EditText(activity).apply {
            hint = activity.getString(R.string.code_hint)
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            addTextChangedListener(
                object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit

                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit

                    override fun afterTextChanged(s: Editable?) {
                        val normalized = BridgeCodec.normalizeCode(s?.toString().orEmpty())
                        onStatusChange(SnapshotFormatter.codeValidationText(normalized))
                    }
                }
            )
        }

    fun applySystemBarInsets(scroll: ScrollView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                val mask =
                    WindowInsets.Type.systemBars() or
                        WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.ime()
                val bars = insets.getInsets(mask)
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
    }

    fun label(
        activity: Activity,
        textValue: String,
        sizeSp: Float,
        bold: Boolean = false,
        muted: Boolean = false,
    ): TextView {
        val vpad = (LABEL_VPAD_DP * activity.resources.displayMetrics.density).roundToInt()
        return TextView(activity).apply {
            text = textValue
            textSize = sizeSp
            if (bold) {
                typeface = Typeface.DEFAULT_BOLD
            }
            if (!muted) {
                val attrs =
                    activity.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary))
                try {
                    setTextColor(attrs.getColor(0, 0))
                } finally {
                    attrs.recycle()
                }
            }
            setPadding(0, vpad, 0, vpad)
        }
    }

    fun actionButton(activity: Activity, title: String, onClick: () -> Unit): Button =
        Button(activity).apply {
            text = title
            setOnClickListener { onClick() }
        }

    fun weightedParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
}

internal object SnapshotFormatter {
    fun primaryButtonText(
        activity: Activity,
        snap: TransferSnapshot,
        sendTabSelected: Boolean,
    ): String =
        when {
            snap.active -> activity.getString(R.string.cancel_transfer)
            sendTabSelected -> activity.getString(R.string.start_send)
            else -> activity.getString(R.string.start_receive)
        }

    fun formatOffer(offer: OfferSummary): String {
        val kind = if (offer.isText) "text message" else "${offer.fileCount} file(s)"
        val size = BridgeCodec.formatBytes(offer.totalBytes)
        return "Incoming ${offer.displayName} ($kind, $size) from ${offer.peer} · ${offer.route}"
    }

    fun formatStatus(snap: TransferSnapshot): String {
        val routePart = if (snap.route.isNotEmpty()) " · ${snap.route}" else ""
        val peerPart = if (snap.peer.isNotEmpty()) " · peer: ${snap.peer}" else ""
        return "Status: ${snap.phase}$routePart$peerPart"
    }

    fun formatResult(snap: TransferSnapshot): String =
        when {
            snap.errorMessage.isNotEmpty() -> "Error: ${snap.errorMessage}"
            snap.receivedText.isNotEmpty() -> "Received text:\n${snap.receivedText}"
            snap.savedFiles.isNotEmpty() -> "Saved:\n${snap.savedFiles.joinToString("\n")}"
            snap.phase == "completed" && snap.isSend ->
                "Sent (${snap.verifiedFiles} file(s) BLAKE3-verified by receiver)"
            else -> ""
        }

    fun codeValidationText(normalized: String): String =
        when {
            normalized.isEmpty() -> ""
            NativeBridge.nativeValidateCode(normalized) -> "Valid share code"
            else -> "Incomplete or invalid share code"
        }
}
