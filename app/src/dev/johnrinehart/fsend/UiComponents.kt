package dev.johnrinehart.fsend

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.text.method.SingleLineTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.johnrinehart.fsend.core.BridgeCodec
import dev.johnrinehart.fsend.core.NativeBridge
import dev.johnrinehart.fsend.core.QrCodec
import dev.johnrinehart.fsend.core.nativeEncodeQr
import kotlin.math.max
import kotlin.math.roundToInt

internal data class HeroTileSpec(
    val glyph: Glyph,
    val title: String,
    val subtitle: String,
)

internal data class PillStyle(
    val bg: Int,
    val fg: Int,
    val stroke: Int = 0,
    val radiusDp: Float = DEFAULT_RADIUS_DP,
    val vpadDp: Int = DEFAULT_VPAD_DP,
    val textSp: Float = DEFAULT_TEXT_SP,
) {
    companion object {
        const val DEFAULT_RADIUS_DP = 12f
        const val CAPSULE_RADIUS_DP = 999f
        const val DEFAULT_VPAD_DP = 12
        const val CTA_VPAD_DP = 13
        const val DEFAULT_TEXT_SP = 14f
        const val CTA_TEXT_SP = 15f
    }
}

internal data class DotPillAppearance(
    val text: String,
    val textColor: Int,
    val bgColor: Int,
    val borderColor: Int,
    val dotColor: Int,
)

internal class DotStatusPill(
    val root: LinearLayout,
    private val dotView: View,
    private val labelView: TextView,
) {
    fun applyAppearance(context: Context, spec: DotPillAppearance) {
        labelView.text = spec.text
        labelView.setTextColor(spec.textColor)
        dotView.background =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(spec.dotColor)
            }
        val pillStyle =
            PillStyle(
                bg = spec.bgColor,
                fg = spec.textColor,
                stroke = spec.borderColor,
                radiusDp = PillStyle.CAPSULE_RADIUS_DP,
            )
        root.background = UiButtons.buildRippleBackground(context, pillStyle)
    }
}

internal data class InputSpec(
    val placeholder: String,
    val inputBits: Int,
    val leadingGlyph: Glyph? = null,
    val multiline: Boolean = false,
    val minLines: Int = 1,
    val textSp: Float = DEFAULT_INPUT_SP,
    val typeface: Typeface = Typeface.SANS_SERIF,
    val tracking: Float = 0f,
) {
    companion object {
        const val DEFAULT_INPUT_SP = 13.5f
        const val CODE_INPUT_SP = 14.5f
    }
}

internal class InputWell(
    val root: LinearLayout,
    val editText: EditText,
    private val placeholderView: TextView,
) {
    fun setPlaceholder(value: String) {
        placeholderView.text = value
        placeholderView.isSelected = true
        editText.contentDescription = value
    }
}

internal object UiComponents {
    private const val CARD_RADIUS_DP = 18f
    private const val TILE_RADIUS_DP = 14f
    private const val BADGE_RADIUS_DP = 12f
    private const val CARD_PAD_DP = 18
    private const val TILE_VPAD_DP = 18
    private const val TILE_HPAD_DP = 16
    private const val ROW_GAP_DP = 12
    private const val SMALL_GAP_DP = 6
    private const val DIVIDER_GAP_DP = 16
    private const val BADGE_SIZE_DP = 44
    private const val BADGE_ICON_DP = 21
    private const val DIVIDER_TEXT_SP = 11f
    private const val DIVIDER_TRACKING = 0.10f
    private const val TILE_TITLE_SP = 15.5f
    private const val TILE_SUB_SP = 12.5f
    private const val RIPPLE_ALPHA = 0x24FFFFFF

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    fun hairlinePx(context: Context): Int = max(1, dp(context, 1))

    fun roundedBg(
        context: Context,
        fillColor: Int,
        radiusDp: Float,
        strokeColor: Int = 0,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * context.resources.displayMetrics.density
            setColor(fillColor)
            if (strokeColor != 0) {
                setStroke(hairlinePx(context), strokeColor)
            }
        }

    fun surfaceCard(context: Context, palette: ThemePalette): LinearLayout {
        val pad = dp(context, CARD_PAD_DP)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(context, palette.surface, CARD_RADIUS_DP, palette.outline)
            setPadding(pad, pad, pad, pad)
        }
    }

    fun hairlineView(context: Context, color: Int): View =
        View(context).apply {
            setBackgroundColor(color)
            layoutParams =
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    hairlinePx(context),
                )
        }

    fun sectionDivider(context: Context, palette: ThemePalette, labelText: String): LinearLayout {
        val gap = dp(context, ROW_GAP_DP)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams =
                UiLayout.topGapParams(context, DIVIDER_GAP_DP).apply {
                    bottomMargin = dp(context, SMALL_GAP_DP)
                }
            addView(
                View(context).apply { setBackgroundColor(palette.outline) },
                LinearLayout.LayoutParams(0, hairlinePx(context), 1f),
            )
            addView(
                UiLayout.boldLabel(context, palette, labelText, DIVIDER_TEXT_SP).apply {
                    setTextColor(palette.textMuted)
                    letterSpacing = DIVIDER_TRACKING
                    setPadding(gap, 0, gap, 0)
                }
            )
            addView(
                View(context).apply { setBackgroundColor(palette.outline) },
                LinearLayout.LayoutParams(0, hairlinePx(context), 1f),
            )
        }
    }

    fun heroActionTile(
        context: Context,
        palette: ThemePalette,
        spec: HeroTileSpec,
        onClick: () -> Unit,
    ): LinearLayout {
        val vpad = dp(context, TILE_VPAD_DP)
        val hpad = dp(context, TILE_HPAD_DP)
        val fill = roundedBg(context, palette.surfaceHigh, TILE_RADIUS_DP, palette.outline)
        val mask = roundedBg(context, Color.WHITE, TILE_RADIUS_DP)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = RippleDrawable(ColorStateList.valueOf(RIPPLE_ALPHA), fill, mask)
            setPadding(hpad, vpad, hpad, vpad)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            addView(buildFlatIconBadge(context, palette, spec.glyph))
            addView(
                UiLayout.boldLabel(context, palette, spec.title, TILE_TITLE_SP).apply {
                    gravity = Gravity.CENTER
                    layoutParams = UiLayout.topGapParams(context, ROW_GAP_DP)
                }
            )
            addView(
                UiLayout.bodyLabel(context, palette, spec.subtitle, TILE_SUB_SP, muted = true)
                    .apply {
                        gravity = Gravity.CENTER
                        layoutParams = UiLayout.topGapParams(context, SMALL_GAP_DP / 2)
                    }
            )
        }
    }

    private fun buildFlatIconBadge(
        context: Context,
        palette: ThemePalette,
        glyph: Glyph,
    ): FrameLayout {
        val badgePx = dp(context, BADGE_SIZE_DP)
        return FrameLayout(context).apply {
            background = roundedBg(context, palette.tonal, BADGE_RADIUS_DP, palette.outlineStrong)
            layoutParams = LinearLayout.LayoutParams(badgePx, badgePx)
            addView(
                VectorIconView(context, glyph, palette.accentIcon, BADGE_ICON_DP),
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )
        }
    }
}

internal object UiLayout {
    private const val ROW_GAP_DP = 12
    private const val SMALL_GAP_DP = 6

    fun cardMarginParams(context: Context): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            .apply { bottomMargin = UiComponents.dp(context, ROW_GAP_DP + SMALL_GAP_DP) }

    fun topGapParams(context: Context, gapDp: Int = ROW_GAP_DP): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            .apply { topMargin = UiComponents.dp(context, gapDp) }

    fun weightedRowParams(context: Context, endGap: Boolean = false): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (endGap) {
                marginEnd = UiComponents.dp(context, ROW_GAP_DP)
            }
        }

    fun boldLabel(
        context: Context,
        palette: ThemePalette,
        textValue: String,
        sizeSp: Float,
    ): TextView =
        TextView(context).apply {
            text = textValue
            textSize = sizeSp
            setTextColor(palette.textPrimary)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

    fun bodyLabel(
        context: Context,
        palette: ThemePalette,
        textValue: String,
        sizeSp: Float,
        muted: Boolean = false,
    ): TextView =
        TextView(context).apply {
            text = textValue
            textSize = sizeSp
            setTextColor(if (muted) palette.textMuted else palette.textPrimary)
        }
}

internal object UiInputs {
    private const val INPUT_RADIUS_DP = 12f
    private const val INPUT_HPAD_DP = 14
    private const val INPUT_VPAD_DP = 12
    private const val ICON_GAP_DP = 10
    private const val LOCK_ICON_DP = 18
    private const val PLACEHOLDER_SP = 12.5f
    private const val MARQUEE_FOREVER = -1

    fun createWell(context: Context, palette: ThemePalette, spec: InputSpec): InputWell {
        val hpad = UiComponents.dp(context, INPUT_HPAD_DP)
        val vpad = UiComponents.dp(context, INPUT_VPAD_DP)
        val placeholder = buildPlaceholderView(context, palette, spec, vpad)
        val edit = buildEditText(context, palette, spec, placeholder, vpad)
        val iconView =
            spec.leadingGlyph?.let { glyph ->
                VectorIconView(context, glyph, palette.textMuted, LOCK_ICON_DP).apply {
                    layoutParams =
                        LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            .apply { marginEnd = UiComponents.dp(context, ICON_GAP_DP) }
                }
            }

        val textStack = buildTextStack(context, spec.multiline, placeholder, edit)
        val box =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (spec.multiline) Gravity.TOP else Gravity.CENTER_VERTICAL
                background =
                    UiComponents.roundedBg(
                        context,
                        palette.inputWell,
                        INPUT_RADIUS_DP,
                        palette.outline,
                    )
                setPadding(hpad, 0, hpad, 0)
                if (iconView != null) addView(iconView)
                addView(
                    textStack,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
            }

        edit.setOnFocusChangeListener { _, focused ->
            val border = if (focused) palette.focusOutline else palette.outline
            box.background =
                UiComponents.roundedBg(context, palette.inputWell, INPUT_RADIUS_DP, border)
            iconView?.setTint(if (focused) palette.accentIcon else palette.textMuted)
        }
        return InputWell(box, edit, placeholder)
    }

    private fun buildTextStack(
        context: Context,
        multiline: Boolean,
        placeholder: TextView,
        edit: EditText,
    ): FrameLayout =
        FrameLayout(context).apply {
            val grav = if (multiline) Gravity.TOP else Gravity.CENTER_VERTICAL
            addView(
                placeholder,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    grav,
                ),
            )
            addView(
                edit,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

    private fun buildPlaceholderView(
        context: Context,
        palette: ThemePalette,
        spec: InputSpec,
        vpad: Int,
    ): TextView =
        TextView(context).apply {
            text = spec.placeholder
            textSize = PLACEHOLDER_SP
            typeface = spec.typeface
            letterSpacing = spec.tracking
            setTextColor(palette.textMuted)
            setPadding(0, vpad, 0, vpad)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (spec.multiline) {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            } else {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MARQUEE
                marqueeRepeatLimit = MARQUEE_FOREVER
                isSelected = true
            }
        }

    private fun buildEditText(
        context: Context,
        palette: ThemePalette,
        spec: InputSpec,
        placeholder: TextView,
        vpad: Int,
    ): EditText =
        EditText(context).apply {
            contentDescription = spec.placeholder
            if (spec.multiline) {
                minLines = spec.minLines
                gravity = Gravity.TOP or Gravity.START
            } else {
                isSingleLine = true
            }
            inputType = spec.inputBits
            textSize = spec.textSp
            typeface = spec.typeface
            letterSpacing = spec.tracking
            val isPassword =
                (spec.inputBits and InputType.TYPE_MASK_VARIATION) ==
                    InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (isPassword) {
                transformationMethod = PasswordTransformationMethod.getInstance()
            } else if (!spec.multiline) {
                transformationMethod = SingleLineTransformationMethod.getInstance()
            }
            setTextColor(palette.textPrimary)
            background = null
            setPadding(0, vpad, 0, vpad)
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
                        placeholder.visibility = if (s.isNullOrEmpty()) View.VISIBLE else View.GONE
                    }
                }
            )
        }
}

internal object UiButtons {
    private const val CTA_RADIUS_DP = 12f
    private const val INPUT_RADIUS_DP = 12f
    private const val ICON_BTN_RADIUS_DP = 10f
    private const val BTN_HPAD_DP = 18
    private const val CHIP_HPAD_DP = 12
    private const val CHIP_VPAD_DP = 7
    private const val CODE_VPAD_DP = 8
    private const val ICON_BTN_SIZE_DP = 38
    private const val COPY_ICON_DP = 18
    private const val DOT_SIZE_DP = 8
    private const val DOT_GAP_DP = 7
    private const val ROW_GAP_DP = 10
    private const val RIPPLE_ALPHA = 0x26FFFFFF
    private const val FILE_TITLE_SP = 14f
    private const val FILE_META_SP = 12f
    private const val CHIP_TEXT_SP = 12f

    fun primary(
        context: Context,
        palette: ThemePalette,
        title: String,
        onClick: () -> Unit,
    ): Button =
        pill(
            context,
            title,
            PillStyle(
                bg = palette.primary,
                fg = palette.onPrimary,
                radiusDp = CTA_RADIUS_DP,
                vpadDp = PillStyle.CTA_VPAD_DP,
                textSp = PillStyle.CTA_TEXT_SP,
            ),
            onClick,
        )

    fun tonal(
        context: Context,
        palette: ThemePalette,
        title: String,
        onClick: () -> Unit,
    ): Button =
        pill(
            context,
            title,
            PillStyle(palette.tonal, palette.onTonal, stroke = palette.outlineStrong),
            onClick,
        )

    fun outlined(
        context: Context,
        palette: ThemePalette,
        title: String,
        onClick: () -> Unit,
    ): Button =
        pill(
            context,
            title,
            PillStyle(palette.surfaceHigh, palette.textPrimary, stroke = palette.outline),
            onClick,
        )

    fun copyableCodeField(
        context: Context,
        palette: ThemePalette,
        codeView: TextView,
        onCopy: () -> Unit,
    ): LinearLayout {
        val hpad = UiComponents.dp(context, CHIP_HPAD_DP)
        val vpad = UiComponents.dp(context, CODE_VPAD_DP)
        val btnPx = UiComponents.dp(context, ICON_BTN_SIZE_DP)
        val iconBtnStyle =
            PillStyle(
                bg = palette.surfaceHigh,
                fg = palette.textPrimary,
                stroke = palette.outline,
                radiusDp = ICON_BTN_RADIUS_DP,
            )
        val copyBtn =
            FrameLayout(context).apply {
                contentDescription = context.getString(R.string.copy_code)
                background = buildRippleBackground(context, iconBtnStyle)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(btnPx, btnPx)
                setOnClickListener { onCopy() }
                addView(
                    VectorIconView(context, Glyph.COPY, palette.textPrimary, COPY_ICON_DP),
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    ),
                )
            }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background =
                UiComponents.roundedBg(
                    context,
                    palette.inputWell,
                    INPUT_RADIUS_DP,
                    palette.outline,
                )
            setPadding(hpad, vpad, vpad, vpad)
            addView(
                codeView,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(copyBtn)
        }
    }

    fun dotStatusPill(
        context: Context,
        palette: ThemePalette,
        onClick: () -> Unit,
    ): DotStatusPill {
        val hpad = UiComponents.dp(context, CHIP_HPAD_DP)
        val vpad = UiComponents.dp(context, CHIP_VPAD_DP)
        val dotPx = UiComponents.dp(context, DOT_SIZE_DP)
        val dotView =
            View(context).apply {
                layoutParams =
                    LinearLayout.LayoutParams(dotPx, dotPx).apply {
                        marginEnd = UiComponents.dp(context, DOT_GAP_DP)
                    }
            }
        val label =
            TextView(context).apply {
                textSize = CHIP_TEXT_SP
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(palette.warnFg)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MARQUEE
                isSelected = true
            }
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(hpad, vpad, hpad, vpad)
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
                addView(dotView)
                addView(label)
            }
        return DotStatusPill(row, dotView, label)
    }

    fun buildFileRow(
        context: Context,
        palette: ThemePalette,
        item: TransferFileItem,
        onOpen: (TransferFileItem) -> Unit,
    ): View {
        val pad = UiComponents.dp(context, CHIP_HPAD_DP)
        val vpad = UiComponents.dp(context, ROW_GAP_DP)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background =
                UiComponents.roundedBg(
                    context,
                    palette.surfaceHigh,
                    INPUT_RADIUS_DP,
                    palette.outline,
                )
            setPadding(pad, vpad, pad, vpad)
            addView(VectorIconView(context, Glyph.FILE, palette.accentIcon))
            val metaCol =
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, 0, pad, 0)
                }
            metaCol.addView(
                UiLayout.boldLabel(context, palette, item.label, FILE_TITLE_SP).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
            )
            if (item.sizeBytes > 0L) {
                val sizeStr = BridgeCodec.formatBytes(item.sizeBytes)
                metaCol.addView(
                    UiLayout.bodyLabel(context, palette, sizeStr, FILE_META_SP, muted = true)
                )
            }
            addView(metaCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(tonal(context, palette, context.getString(R.string.open_file)) { onOpen(item) })
        }
    }

    fun buildRippleBackground(context: Context, style: PillStyle): RippleDrawable {
        val content = UiComponents.roundedBg(context, style.bg, style.radiusDp, style.stroke)
        val mask = UiComponents.roundedBg(context, Color.WHITE, style.radiusDp)
        return RippleDrawable(ColorStateList.valueOf(RIPPLE_ALPHA), content, mask)
    }

    private fun pill(
        context: Context,
        title: String,
        style: PillStyle,
        onClick: () -> Unit,
    ): Button {
        val hpad = UiComponents.dp(context, BTN_HPAD_DP)
        val vpad = UiComponents.dp(context, style.vpadDp)
        return Button(context).apply {
            text = title
            isAllCaps = false
            textSize = style.textSp
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(style.fg)
            stateListAnimator = null
            elevation = 0f
            background = buildRippleBackground(context, style)
            setPadding(hpad, vpad, hpad, vpad)
            setOnClickListener { onClick() }
        }
    }
}

internal object QrBitmaps {
    private const val QUIET_MODULES = 3
    private const val QR_DARK = 0xFF0E1013.toInt()
    private const val QR_LIGHT = 0xFFFFFFFF.toInt()
    private const val FULLSCREEN_QR_DP = 300
    private const val DIALOG_PAD_DP = 24
    private const val DIALOG_RADIUS_DP = 22f
    private const val FRAME_RADIUS_DP = 16f
    private const val FRAME_PAD_DP = 12
    private const val HALF_DIV = 2
    private const val QUARTER_DIV = 4
    private const val CODE_FONT_SP = 21f
    private const val CAPTION_FONT_SP = 13f

    fun render(payload: String, targetSizePx: Int): Bitmap? {
        val grid =
            if (payload.isNotEmpty() && NativeBridge.isLibraryLoaded) {
                QrCodec.decodeMatrix(NativeBridge.nativeEncodeQr(payload))
            } else {
                null
            }
        return grid?.let { buildBitmapFromGrid(it, targetSizePx) }
    }

    fun showFullscreenDialog(
        activity: Activity,
        palette: ThemePalette,
        qrUri: String,
        shareCode: String,
    ) {
        val bmp = render(qrUri, UiComponents.dp(activity, FULLSCREEN_QR_DP)) ?: return
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.let { win ->
            val attrs = win.attributes
            attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
            win.attributes = attrs
            win.setBackgroundDrawable(
                UiComponents.roundedBg(
                    activity,
                    palette.surface,
                    DIALOG_RADIUS_DP,
                    palette.outlineStrong,
                )
            )
        }
        val pad = UiComponents.dp(activity, DIALOG_PAD_DP)
        val box =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(pad, pad, pad, pad)
                val qrFrame =
                    ImageView(activity).apply {
                        background = UiComponents.roundedBg(activity, Color.WHITE, FRAME_RADIUS_DP)
                        val inner = UiComponents.dp(activity, FRAME_PAD_DP)
                        setPadding(inner, inner, inner, inner)
                        setImageBitmap(bmp)
                    }
                addView(qrFrame)
                addView(
                    UiLayout.boldLabel(activity, palette, shareCode, CODE_FONT_SP).apply {
                        typeface = Typeface.MONOSPACE
                        gravity = Gravity.CENTER
                        setPadding(0, pad / HALF_DIV, 0, pad / QUARTER_DIV)
                    }
                )
                addView(
                    UiLayout.bodyLabel(
                            activity,
                            palette,
                            activity.getString(R.string.qr_scan_prompt),
                            CAPTION_FONT_SP,
                            muted = true,
                        )
                        .apply { gravity = Gravity.CENTER }
                )
                addView(
                    UiButtons.tonal(activity, palette, activity.getString(R.string.close_action)) {
                            dialog.dismiss()
                        }
                        .apply { layoutParams = UiLayout.topGapParams(activity) }
                )
            }
        dialog.setContentView(box)
        dialog.show()
        dismissWhenCodeConsumed(dialog, shareCode)
    }

    private fun dismissWhenCodeConsumed(dialog: Dialog, shareCode: String) {
        val watchListener: (TransferSnapshot) -> Unit = { snap ->
            val usable =
                snap.active && snap.isSend && snap.phase == "waiting" && snap.shareCode == shareCode
            if (!usable && dialog.isShowing) {
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener { TransferController.removeListener(watchListener) }
        TransferController.addListener(watchListener)
    }

    private fun buildBitmapFromGrid(grid: Array<BooleanArray>, targetSizePx: Int): Bitmap {
        val modules = grid.size
        val total = modules + QUIET_MODULES * HALF_DIV
        val scale = max(1, targetSizePx / total)
        val bmpSize = total * scale
        val pixels = IntArray(bmpSize * bmpSize) { QR_LIGHT }
        for (gy in 0 until modules) {
            for (gx in 0 until modules) {
                if (grid[gy][gx]) {
                    stampModule(pixels, bmpSize, gx, gy, scale)
                }
            }
        }
        return Bitmap.createBitmap(pixels, bmpSize, bmpSize, Bitmap.Config.ARGB_8888)
    }

    private fun stampModule(pixels: IntArray, bmpSize: Int, gx: Int, gy: Int, scale: Int) {
        val startY = (gy + QUIET_MODULES) * scale
        val startX = (gx + QUIET_MODULES) * scale
        for (dy in 0 until scale) {
            val rowOff = (startY + dy) * bmpSize + startX
            for (dx in 0 until scale) {
                pixels[rowOff + dx] = QR_DARK
            }
        }
    }
}
