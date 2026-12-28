package dev.johnrinehart.fsend

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import kotlin.math.roundToInt

internal enum class Glyph {
    SEND,
    RECEIVE,
    SETTINGS,
    QR,
    FILE,
    OPEN,
    SHIELD,
}

internal data class ThemePalette(
    val isDark: Boolean,
    val bg: Int,
    val surface: Int,
    val surfaceHigh: Int,
    val primary: Int,
    val onPrimary: Int,
    val tonal: Int,
    val onTonal: Int,
    val outline: Int,
    val textPrimary: Int,
    val textMuted: Int,
    val okBg: Int,
    val okFg: Int,
    val warnBg: Int,
    val warnFg: Int,
) {
    companion object {
        private const val DARK_BG = 0xFF111318.toInt()
        private const val DARK_SURFACE = 0xFF1D2026.toInt()
        private const val DARK_SURFACE_HIGH = 0xFF282C34.toInt()
        private const val DARK_PRIMARY = 0xFFA8C7FA.toInt()
        private const val DARK_ON_PRIMARY = 0xFF062E6F.toInt()
        private const val DARK_TONAL = 0xFF284777.toInt()
        private const val DARK_ON_TONAL = 0xFFD6E3FF.toInt()
        private const val DARK_OUTLINE = 0xFF3C4048.toInt()
        private const val DARK_TEXT = 0xFFE2E2E9.toInt()
        private const val DARK_MUTED = 0xFFA0A4AE.toInt()

        private const val LIGHT_BG = 0xFFF6F8FC.toInt()
        private const val LIGHT_SURFACE = 0xFFFFFFFF.toInt()
        private const val LIGHT_SURFACE_HIGH = 0xFFEEF1F8.toInt()
        private const val LIGHT_PRIMARY = 0xFF0B57D0.toInt()
        private const val LIGHT_ON_PRIMARY = 0xFFFFFFFF.toInt()
        private const val LIGHT_TONAL = 0xFFD3E3FD.toInt()
        private const val LIGHT_ON_TONAL = 0xFF041E49.toInt()
        private const val LIGHT_OUTLINE = 0xFFD8DCE5.toInt()
        private const val LIGHT_TEXT = 0xFF1A1C1E.toInt()
        private const val LIGHT_MUTED = 0xFF5F6368.toInt()

        private const val DARK_OK_BG = 0xFF123824.toInt()
        private const val DARK_OK_FG = 0xFF8CE6B0.toInt()
        private const val LIGHT_OK_BG = 0xFFDDF6E6.toInt()
        private const val LIGHT_OK_FG = 0xFF0D5C31.toInt()

        private const val DARK_WARN_BG = 0xFF422C08.toInt()
        private const val DARK_WARN_FG = 0xFFFFCC80.toInt()
        private const val LIGHT_WARN_BG = 0xFFFFF0D6.toInt()
        private const val LIGHT_WARN_FG = 0xFF7A4700.toInt()

        fun from(context: Context): ThemePalette {
            val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val dark = mask == Configuration.UI_MODE_NIGHT_YES
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicPalette(context, dark)
            } else {
                staticPalette(dark)
            }
        }

        fun applyWindowChrome(activity: Activity, palette: ThemePalette) {
            val win = activity.window
            @Suppress("DEPRECATION")
            win.statusBarColor = palette.bg
            @Suppress("DEPRECATION")
            win.navigationBarColor = palette.surface
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val mask =
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val value = if (palette.isDark) 0 else mask
                win.insetsController?.setSystemBarsAppearance(value, mask)
            }
        }

        private fun dynamicPalette(ctx: Context, dark: Boolean): ThemePalette =
            if (dark) {
                ThemePalette(
                    isDark = true,
                    bg = ctx.getColor(android.R.color.system_neutral1_900),
                    surface = ctx.getColor(android.R.color.system_neutral1_800),
                    surfaceHigh = ctx.getColor(android.R.color.system_neutral2_800),
                    primary = ctx.getColor(android.R.color.system_accent1_200),
                    onPrimary = ctx.getColor(android.R.color.system_accent1_800),
                    tonal = ctx.getColor(android.R.color.system_accent2_700),
                    onTonal = ctx.getColor(android.R.color.system_accent2_100),
                    outline = ctx.getColor(android.R.color.system_neutral2_700),
                    textPrimary = ctx.getColor(android.R.color.system_neutral1_50),
                    textMuted = ctx.getColor(android.R.color.system_neutral2_200),
                    okBg = DARK_OK_BG,
                    okFg = DARK_OK_FG,
                    warnBg = DARK_WARN_BG,
                    warnFg = DARK_WARN_FG,
                )
            } else {
                ThemePalette(
                    isDark = false,
                    bg = ctx.getColor(android.R.color.system_neutral1_10),
                    surface = ctx.getColor(android.R.color.system_neutral1_0),
                    surfaceHigh = ctx.getColor(android.R.color.system_neutral2_50),
                    primary = ctx.getColor(android.R.color.system_accent1_600),
                    onPrimary = ctx.getColor(android.R.color.system_neutral1_0),
                    tonal = ctx.getColor(android.R.color.system_accent2_100),
                    onTonal = ctx.getColor(android.R.color.system_accent2_900),
                    outline = ctx.getColor(android.R.color.system_neutral2_200),
                    textPrimary = ctx.getColor(android.R.color.system_neutral1_900),
                    textMuted = ctx.getColor(android.R.color.system_neutral2_600),
                    okBg = LIGHT_OK_BG,
                    okFg = LIGHT_OK_FG,
                    warnBg = LIGHT_WARN_BG,
                    warnFg = LIGHT_WARN_FG,
                )
            }

        private fun staticPalette(dark: Boolean): ThemePalette =
            if (dark) {
                ThemePalette(
                    isDark = true,
                    bg = DARK_BG,
                    surface = DARK_SURFACE,
                    surfaceHigh = DARK_SURFACE_HIGH,
                    primary = DARK_PRIMARY,
                    onPrimary = DARK_ON_PRIMARY,
                    tonal = DARK_TONAL,
                    onTonal = DARK_ON_TONAL,
                    outline = DARK_OUTLINE,
                    textPrimary = DARK_TEXT,
                    textMuted = DARK_MUTED,
                    okBg = DARK_OK_BG,
                    okFg = DARK_OK_FG,
                    warnBg = DARK_WARN_BG,
                    warnFg = DARK_WARN_FG,
                )
            } else {
                ThemePalette(
                    isDark = false,
                    bg = LIGHT_BG,
                    surface = LIGHT_SURFACE,
                    surfaceHigh = LIGHT_SURFACE_HIGH,
                    primary = LIGHT_PRIMARY,
                    onPrimary = LIGHT_ON_PRIMARY,
                    tonal = LIGHT_TONAL,
                    onTonal = LIGHT_ON_TONAL,
                    outline = LIGHT_OUTLINE,
                    textPrimary = LIGHT_TEXT,
                    textMuted = LIGHT_MUTED,
                    okBg = LIGHT_OK_BG,
                    okFg = LIGHT_OK_FG,
                    warnBg = LIGHT_WARN_BG,
                    warnFg = LIGHT_WARN_FG,
                )
            }
    }
}

internal class VectorIconView(
    context: Context,
    private val glyph: Glyph,
    tintColor: Int,
    sizeDp: Int = DEFAULT_ICON_DP,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val pxSize = (sizeDp * density).roundToInt()
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tintColor
            style = Paint.Style.STROKE
            strokeWidth = STROKE_DP * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val path = Path()
    private val rect = RectF()

    fun setTint(color: Int) {
        strokePaint.color = color
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(pxSize, pxSize)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        when (glyph) {
            Glyph.SEND -> drawArrow(canvas, w, h, upward = true)
            Glyph.RECEIVE -> drawArrow(canvas, w, h, upward = false)
            Glyph.SETTINGS -> drawSliders(canvas, w, h)
            Glyph.QR -> drawQrGrid(canvas, w, h)
            Glyph.FILE -> drawFileDoc(canvas, w, h)
            Glyph.OPEN -> drawOpenExternal(canvas, w, h)
            Glyph.SHIELD -> drawShield(canvas, w, h)
        }
    }

    private fun drawArrow(canvas: Canvas, w: Float, h: Float, upward: Boolean) {
        val cx = w * HALF
        val top = h * INSET_FRAC
        val bot = h * (1f - INSET_FRAC)
        val wing = w * WING_FRAC
        canvas.drawLine(cx, top, cx, h * TRAY_TOP_FRAC, strokePaint)
        val tipY = if (upward) top else h * TRAY_TOP_FRAC
        val wingY = if (upward) top + wing else h * TRAY_TOP_FRAC - wing
        canvas.drawLine(cx - wing, wingY, cx, tipY, strokePaint)
        canvas.drawLine(cx + wing, wingY, cx, tipY, strokePaint)
        canvas.drawLine(w * INSET_FRAC, bot, w * (1f - INSET_FRAC), bot, strokePaint)
    }

    private fun drawSliders(canvas: Canvas, w: Float, h: Float) {
        val x0 = w * INSET_FRAC
        val x1 = w * (1f - INSET_FRAC)
        val r = w * KNOB_FRAC
        canvas.drawLine(x0, h * ROW1_FRAC, x1, h * ROW1_FRAC, strokePaint)
        canvas.drawCircle(w * KNOB1_X, h * ROW1_FRAC, r, strokePaint)
        canvas.drawLine(x0, h * HALF, x1, h * HALF, strokePaint)
        canvas.drawCircle(w * KNOB2_X, h * HALF, r, strokePaint)
        canvas.drawLine(x0, h * ROW3_FRAC, x1, h * ROW3_FRAC, strokePaint)
        canvas.drawCircle(w * KNOB1_X, h * ROW3_FRAC, r, strokePaint)
    }

    private fun drawQrGrid(canvas: Canvas, w: Float, h: Float) {
        val p = w * INSET_FRAC
        val box = w * QR_BOX_FRAC
        rect.set(p, p, p + box, p + box)
        canvas.drawRect(rect, strokePaint)
        rect.set(w - p - box, p, w - p, p + box)
        canvas.drawRect(rect, strokePaint)
        rect.set(p, h - p - box, p + box, h - p)
        canvas.drawRect(rect, strokePaint)
        canvas.drawPoint(w - p - box * HALF, h - p - box * HALF, strokePaint)
    }

    private fun drawFileDoc(canvas: Canvas, w: Float, h: Float) {
        val l = w * DOC_LEFT
        val r = w * DOC_RIGHT
        val t = h * INSET_FRAC
        val b = h * (1f - INSET_FRAC)
        val fold = w * WING_FRAC
        path.reset()
        path.moveTo(l, t)
        path.lineTo(r - fold, t)
        path.lineTo(r, t + fold)
        path.lineTo(r, b)
        path.lineTo(l, b)
        path.close()
        canvas.drawPath(path, strokePaint)
    }

    private fun drawOpenExternal(canvas: Canvas, w: Float, h: Float) {
        val p = w * INSET_FRAC
        val e = w * (1f - INSET_FRAC)
        canvas.drawLine(w * HALF, h * HALF, e, p, strokePaint)
        canvas.drawLine(e - w * WING_FRAC, p, e, p, strokePaint)
        canvas.drawLine(e, p, e, p + h * WING_FRAC, strokePaint)
        path.reset()
        path.moveTo(w * HALF, p + h * KNOB_FRAC)
        path.lineTo(p, p + h * KNOB_FRAC)
        path.lineTo(p, e)
        path.lineTo(e - w * KNOB_FRAC, e)
        path.lineTo(e - w * KNOB_FRAC, h * HALF)
        canvas.drawPath(path, strokePaint)
    }

    private fun drawShield(canvas: Canvas, w: Float, h: Float) {
        val cx = w * HALF
        val p = w * INSET_FRAC
        path.reset()
        path.moveTo(cx, p)
        path.lineTo(w - p, h * ROW1_FRAC)
        path.lineTo(w - p, h * HALF)
        path.quadTo(w - p, h - p, cx, h - p)
        path.quadTo(p, h - p, p, h * HALF)
        path.lineTo(p, h * ROW1_FRAC)
        path.close()
        canvas.drawPath(path, strokePaint)
    }

    companion object {
        private const val DEFAULT_ICON_DP = 20
        private const val STROKE_DP = 2f
        private const val HALF = 0.5f
        private const val INSET_FRAC = 0.18f
        private const val WING_FRAC = 0.2f
        private const val TRAY_TOP_FRAC = 0.68f
        private const val ROW1_FRAC = 0.28f
        private const val ROW3_FRAC = 0.72f
        private const val KNOB_FRAC = 0.08f
        private const val KNOB1_X = 0.36f
        private const val KNOB2_X = 0.66f
        private const val QR_BOX_FRAC = 0.26f
        private const val DOC_LEFT = 0.24f
        private const val DOC_RIGHT = 0.76f
    }
}
