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
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.johnrinehart.fsend.core.BridgeCodec
import dev.johnrinehart.fsend.core.NativeBridge
import dev.johnrinehart.fsend.core.QrCodec
import dev.johnrinehart.fsend.core.nativeEncodeQr
import kotlin.math.max
import kotlin.math.roundToInt

internal data class PillStyle(val bg: Int, val fg: Int, val stroke: Int = 0)

internal object UiComponents {
    private const val CARD_RADIUS_DP = 22f
    private const val INPUT_RADIUS_DP = 16f
    private const val CARD_PAD_DP = 18
    private const val INPUT_HPAD_DP = 16
    private const val INPUT_VPAD_DP = 13
    private const val ROW_GAP_DP = 10
    private const val SMALL_GAP_DP = 6
    private const val STROKE_PX = 2
    private const val INPUT_TEXT_SP = 14f

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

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
                setStroke(STROKE_PX, strokeColor)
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

    fun cardMarginParams(context: Context): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            .apply { bottomMargin = dp(context, ROW_GAP_DP + SMALL_GAP_DP) }

    fun topGapParams(context: Context, gapDp: Int = ROW_GAP_DP): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            .apply { topMargin = dp(context, gapDp) }

    fun weightedRowParams(context: Context, endGap: Boolean = false): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (endGap) {
                marginEnd = dp(context, ROW_GAP_DP)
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

    fun filledInput(
        context: Context,
        palette: ThemePalette,
        hintText: String,
        inputBits: Int,
    ): EditText {
        val hpad = dp(context, INPUT_HPAD_DP)
        val vpad = dp(context, INPUT_VPAD_DP)
        return EditText(context).apply {
            hint = hintText
            inputType = inputBits
            textSize = INPUT_TEXT_SP
            typeface = Typeface.SANS_SERIF
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textMuted)
            background = roundedBg(context, palette.surfaceHigh, INPUT_RADIUS_DP, palette.outline)
            setPadding(hpad, vpad, hpad, vpad)
        }
    }
}

internal object UiButtons {
    private const val PILL_RADIUS_DP = 999f
    private const val INPUT_RADIUS_DP = 16f
    private const val BTN_HPAD_DP = 18
    private const val BTN_VPAD_DP = 12
    private const val CHIP_HPAD_DP = 12
    private const val CHIP_VPAD_DP = 6
    private const val ROW_GAP_DP = 10
    private const val RIPPLE_ALPHA = 0x33000000
    private const val BTN_TEXT_SP = 14.5f
    private const val FILE_TITLE_SP = 14.5f
    private const val FILE_META_SP = 12f
    private const val CHIP_TEXT_SP = 12.5f

    fun primary(
        context: Context,
        palette: ThemePalette,
        title: String,
        onClick: () -> Unit,
    ): Button = pill(context, title, PillStyle(palette.primary, palette.onPrimary), onClick)

    fun tonal(
        context: Context,
        palette: ThemePalette,
        title: String,
        onClick: () -> Unit,
    ): Button = pill(context, title, PillStyle(palette.tonal, palette.onTonal), onClick)

    fun outlined(
        context: Context,
        palette: ThemePalette,
        title: String,
        onClick: () -> Unit,
    ): Button =
        pill(
            context,
            title,
            PillStyle(palette.surfaceHigh, palette.textPrimary, palette.outline),
            onClick,
        )

    fun statusChip(
        context: Context,
        textValue: String,
        style: PillStyle,
        onClick: () -> Unit,
    ): TextView {
        val hpad = UiComponents.dp(context, CHIP_HPAD_DP)
        val vpad = UiComponents.dp(context, CHIP_VPAD_DP)
        return TextView(context).apply {
            text = textValue
            textSize = CHIP_TEXT_SP
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(style.fg)
            background = rippleShape(context, style, PILL_RADIUS_DP)
            setPadding(hpad, vpad, hpad, vpad)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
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
            background = UiComponents.roundedBg(context, palette.surfaceHigh, INPUT_RADIUS_DP)
            setPadding(pad, vpad, pad, vpad)

            addView(VectorIconView(context, Glyph.FILE, palette.primary))

            val metaCol =
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, 0, pad, 0)
                }
            metaCol.addView(
                UiComponents.boldLabel(context, palette, item.label, FILE_TITLE_SP).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                }
            )
            if (item.sizeBytes > 0L) {
                val sizeStr = BridgeCodec.formatBytes(item.sizeBytes)
                metaCol.addView(
                    UiComponents.bodyLabel(context, palette, sizeStr, FILE_META_SP, muted = true)
                )
            }
            addView(metaCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(tonal(context, palette, context.getString(R.string.open_file)) { onOpen(item) })
        }
    }

    private fun pill(
        context: Context,
        title: String,
        style: PillStyle,
        onClick: () -> Unit,
    ): Button {
        val hpad = UiComponents.dp(context, BTN_HPAD_DP)
        val vpad = UiComponents.dp(context, BTN_VPAD_DP)
        return Button(context).apply {
            text = title
            isAllCaps = false
            textSize = BTN_TEXT_SP
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(style.fg)
            stateListAnimator = null
            elevation = 0f
            background = rippleShape(context, style, PILL_RADIUS_DP)
            setPadding(hpad, vpad, hpad, vpad)
            setOnClickListener { onClick() }
        }
    }

    private fun rippleShape(context: Context, style: PillStyle, radiusDp: Float): RippleDrawable {
        val content = UiComponents.roundedBg(context, style.bg, radiusDp, style.stroke)
        val mask = UiComponents.roundedBg(context, Color.WHITE, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(RIPPLE_ALPHA), content, mask)
    }
}

internal object QrBitmaps {
    private const val QUIET_MODULES = 3
    private const val QR_DARK = 0xFF101216.toInt()
    private const val QR_LIGHT = 0xFFFFFFFF.toInt()
    private const val FULLSCREEN_QR_DP = 300
    private const val DIALOG_PAD_DP = 24
    private const val DIALOG_RADIUS_DP = 28f
    private const val FRAME_RADIUS_DP = 18f
    private const val FRAME_PAD_DP = 10
    private const val HALF_DIV = 2
    private const val QUARTER_DIV = 4
    private const val CODE_FONT_SP = 22f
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
                UiComponents.roundedBg(activity, palette.surface, DIALOG_RADIUS_DP)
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
                    UiComponents.boldLabel(activity, palette, shareCode, CODE_FONT_SP).apply {
                        typeface = Typeface.MONOSPACE
                        gravity = Gravity.CENTER
                        setPadding(0, pad / HALF_DIV, 0, pad / QUARTER_DIV)
                    }
                )
                addView(
                    UiComponents.bodyLabel(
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
                        .apply { layoutParams = UiComponents.topGapParams(activity) }
                )
            }
        dialog.setContentView(box)
        dialog.show()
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
