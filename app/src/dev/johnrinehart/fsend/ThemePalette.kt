package dev.johnrinehart.fsend

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import kotlin.math.max
import kotlin.math.roundToInt

internal enum class Glyph {
    SEND,
    RECEIVE,
    SETTINGS,
    QR,
    FILE,
    UPLOAD_DOC,
    LOCK,
    SHIELD,
}

internal data class ThemePalette(
    val isDark: Boolean,
    val bg: Int,
    val navBg: Int,
    val glowCenter: Int,
    val surface: Int,
    val surfaceHigh: Int,
    val inputWell: Int,
    val primaryStart: Int,
    val primaryEnd: Int,
    val primary: Int,
    val onPrimary: Int,
    val tonal: Int,
    val onTonal: Int,
    val navPill: Int,
    val navPillBorder: Int,
    val badgeHalo: Int,
    val outline: Int,
    val outlineStrong: Int,
    val focusOutline: Int,
    val hairline: Int,
    val textPrimary: Int,
    val textMuted: Int,
    val okBg: Int,
    val okFg: Int,
    val okDot: Int,
    val warnBg: Int,
    val warnFg: Int,
    val warnDot: Int,
) {
    companion object {
        fun from(context: Context): ThemePalette {
            val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val light = mask == Configuration.UI_MODE_NIGHT_NO
            return if (light) lightPalette() else darkPalette()
        }

        fun applyWindowChrome(activity: Activity, palette: ThemePalette) {
            val win = activity.window
            @Suppress("DEPRECATION")
            win.statusBarColor = palette.bg
            @Suppress("DEPRECATION")
            win.navigationBarColor = palette.navBg
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val mask =
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val value = if (palette.isDark) 0 else mask
                win.insetsController?.setSystemBarsAppearance(value, mask)
            }
        }

        private fun darkPalette(): ThemePalette =
            ThemePalette(
                isDark = true,
                bg = 0xFF0B0D14.toInt(),
                navBg = 0xFF0D1019.toInt(),
                glowCenter = 0x265856EB,
                surface = 0xFF121623.toInt(),
                surfaceHigh = 0xFF161C2E.toInt(),
                inputWell = 0xFF0D101A.toInt(),
                primaryStart = 0xFF5558E8.toInt(),
                primaryEnd = 0xFF8B5CF6.toInt(),
                primary = 0xFF6C63F2.toInt(),
                onPrimary = 0xFFFFFFFF.toInt(),
                tonal = 0xFF1D2440.toInt(),
                onTonal = 0xFFE2E8FF.toInt(),
                navPill = 0xFF232952.toInt(),
                navPillBorder = 0xFF424B8A.toInt(),
                badgeHalo = 0x2E6366F1,
                outline = 0xFF232B42.toInt(),
                outlineStrong = 0xFF2C3758.toInt(),
                focusOutline = 0xFF6366F1.toInt(),
                hairline = 0xFF1A2033.toInt(),
                textPrimary = 0xFFF4F6FC.toInt(),
                textMuted = 0xFF8692B2.toInt(),
                okBg = 0xFF0E2922.toInt(),
                okFg = 0xFF6EE7B7.toInt(),
                okDot = 0xFF10B981.toInt(),
                warnBg = 0xFF14192B.toInt(),
                warnFg = 0xFFD0D8F0.toInt(),
                warnDot = 0xFF818CF8.toInt(),
            )

        private fun lightPalette(): ThemePalette =
            ThemePalette(
                isDark = false,
                bg = 0xFFF5F7FC.toInt(),
                navBg = 0xFFFFFFFF.toInt(),
                glowCenter = 0x164F46E5,
                surface = 0xFFFFFFFF.toInt(),
                surfaceHigh = 0xFFF0F3FC.toInt(),
                inputWell = 0xFFF6F8FD.toInt(),
                primaryStart = 0xFF4F46E5.toInt(),
                primaryEnd = 0xFF7C3AED.toInt(),
                primary = 0xFF4F46E5.toInt(),
                onPrimary = 0xFFFFFFFF.toInt(),
                tonal = 0xFFE4E9FF.toInt(),
                onTonal = 0xFF242A6E.toInt(),
                navPill = 0xFFE4E9FF.toInt(),
                navPillBorder = 0xFFC7D2FE.toInt(),
                badgeHalo = 0x224F46E5,
                outline = 0xFFDCE2F0.toInt(),
                outlineStrong = 0xFFC7D0E8.toInt(),
                focusOutline = 0xFF4F46E5.toInt(),
                hairline = 0xFFE2E8F4.toInt(),
                textPrimary = 0xFF0F172A.toInt(),
                textMuted = 0xFF5B6682.toInt(),
                okBg = 0xFFDCFCE7.toInt(),
                okFg = 0xFF065F46.toInt(),
                okDot = 0xFF10B981.toInt(),
                warnBg = 0xFFEEF2FF.toInt(),
                warnFg = 0xFF312E81.toInt(),
                warnDot = 0xFF6366F1.toInt(),
            )
    }
}

internal class AtmosphericBackdropDrawable(private val palette: ThemePalette) : Drawable() {
    private val bgPaint = Paint().apply { color = palette.bg }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cachedW = 0

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width()
        if (w > 0 && w != cachedW) {
            cachedW = w
            val radius = max(1f, w * GLOW_RADIUS_FACTOR)
            glowPaint.shader =
                RadialGradient(
                    w * HALF,
                    w * GLOW_CENTER_Y_FACTOR,
                    radius,
                    intArrayOf(palette.glowCenter, 0x00000000),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
        }
        canvas.drawRect(b, bgPaint)
        if (w > 0) {
            canvas.drawRect(b, glowPaint)
        }
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Android SDK") override fun getOpacity(): Int = PixelFormat.OPAQUE

    companion object {
        private const val HALF = 0.5f
        private const val GLOW_CENTER_Y_FACTOR = 0.42f
        private const val GLOW_RADIUS_FACTOR = 0.72f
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
            Glyph.FILE -> drawFileDoc(canvas, w, h, withArrow = false)
            Glyph.UPLOAD_DOC -> drawFileDoc(canvas, w, h, withArrow = true)
            Glyph.LOCK -> drawLock(canvas, w, h)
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
        path.reset()
        path.moveTo(w * INSET_FRAC, h * TRAY_WALL_FRAC)
        path.lineTo(w * INSET_FRAC, bot)
        path.lineTo(w * (1f - INSET_FRAC), bot)
        path.lineTo(w * (1f - INSET_FRAC), h * TRAY_WALL_FRAC)
        canvas.drawPath(path, strokePaint)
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
        rect.set(w - p - box, h - p - box, w - p, h - p)
        canvas.drawLine(rect.left, rect.top, rect.right, rect.top, strokePaint)
        canvas.drawLine(rect.left, rect.top, rect.left, rect.bottom, strokePaint)
    }

    private fun drawFileDoc(canvas: Canvas, w: Float, h: Float, withArrow: Boolean) {
        val l = w * DOC_LEFT
        val r = w * DOC_RIGHT
        val t = h * DOC_TOP
        val b = h * (1f - DOC_TOP)
        val fold = w * WING_FRAC
        path.reset()
        path.moveTo(l, t)
        path.lineTo(r - fold, t)
        path.lineTo(r, t + fold)
        path.lineTo(r, b)
        path.lineTo(l, b)
        path.close()
        canvas.drawPath(path, strokePaint)
        if (withArrow) {
            val cx = w * HALF
            val ay0 = h * DOC_ARROW_TOP
            val ay1 = h * DOC_ARROW_BOT
            val aw = w * DOC_ARROW_WING
            canvas.drawLine(cx, ay0, cx, ay1, strokePaint)
            canvas.drawLine(cx - aw, ay0 + aw, cx, ay0, strokePaint)
            canvas.drawLine(cx + aw, ay0 + aw, cx, ay0, strokePaint)
        }
    }

    private fun drawLock(canvas: Canvas, w: Float, h: Float) {
        val bodyTop = h * LOCK_BODY_TOP
        val bodyBot = h * (1f - INSET_FRAC)
        val bodyLeft = w * DOC_LEFT
        val bodyRight = w * DOC_RIGHT
        val rad = w * KNOB_FRAC
        rect.set(bodyLeft, bodyTop, bodyRight, bodyBot)
        canvas.drawRoundRect(rect, rad, rad, strokePaint)
        val shackleW = w * LOCK_SHACKLE_HALF
        val cx = w * HALF
        rect.set(cx - shackleW, h * INSET_FRAC, cx + shackleW, bodyTop + shackleW)
        canvas.drawArc(rect, ARC_START_UP, ARC_SWEEP_HALF, false, strokePaint)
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
        private const val STROKE_DP = 1.9f
        private const val HALF = 0.5f
        private const val INSET_FRAC = 0.18f
        private const val WING_FRAC = 0.19f
        private const val TRAY_TOP_FRAC = 0.66f
        private const val TRAY_WALL_FRAC = 0.72f
        private const val ROW1_FRAC = 0.28f
        private const val ROW3_FRAC = 0.72f
        private const val KNOB_FRAC = 0.08f
        private const val KNOB1_X = 0.36f
        private const val KNOB2_X = 0.66f
        private const val QR_BOX_FRAC = 0.25f
        private const val DOC_LEFT = 0.23f
        private const val DOC_RIGHT = 0.77f
        private const val DOC_TOP = 0.14f
        private const val DOC_ARROW_TOP = 0.42f
        private const val DOC_ARROW_BOT = 0.70f
        private const val DOC_ARROW_WING = 0.11f
        private const val LOCK_BODY_TOP = 0.46f
        private const val LOCK_SHACKLE_HALF = 0.16f
        private const val ARC_START_UP = 180f
        private const val ARC_SWEEP_HALF = 180f
    }
}
