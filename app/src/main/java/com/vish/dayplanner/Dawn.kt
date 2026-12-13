package com.vish.dayplanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RadialGradient
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View

/** Colours for the 5 a.m. look. */
object Dawn {
    const val INK = 0xFFF4EEE6.toInt()
    const val MUTED = 0xFFC4BAC8.toInt()
    const val AMBER = 0xFFFFB05C.toInt()
    const val SQUARE_AHEAD = 0xFF2E2C34.toInt()
    const val TRACK = 0x2EFFFFFF
    const val PANEL = 0xFF0B0B0E.toInt()
    const val PANEL_LINE = 0x1CFFFFFF
    const val BUTTON = 0xFFF4EEE6.toInt()
    const val BUTTON_TEXT = 0xFF1A1628.toInt()
}

/**
 * Black, with the sunrise as one thin glowing line across the screen: brightest in the
 * middle, fading out toward both edges, with a faint warm haze just above it.
 * The full screen sets lineY so the clock sits on the line; the small pill keeps it near its bottom.
 */
class DawnView(c: Context, private val strip: Boolean = false) : View(c) {
    var lineY = -1f
        set(v) { if (field != v) { field = v; cache?.recycle(); cache = null; invalidate() } }
    private var cache: Bitmap? = null
    private val d = c.resources.displayMetrics.density

    // takes only the size it is given, so a small pill doesn't grow to fit the scene
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        fun size(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(size(wSpec), size(hSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { cache?.recycle(); cache = null }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val b = cache ?: render(width, height).also { cache = it }
        canvas.drawBitmap(b, 0f, 0f, null)
    }

    private fun render(w: Int, h: Int): Bitmap =
        paintDawn(w, h, if (strip) h - 11 * d else if (lineY >= 0f) lineY else h / 2f, strip, d)
}

/** Black with the sunrise line, drawn into a new bitmap. Shared by the full screen and the pill. */
fun paintDawn(w: Int, h: Int, y: Float, strip: Boolean, d: Float): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        val cx = w / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // warm haze, mostly above the line
        val halo = RadialGradient(cx, y, w * 0.32f,
            intArrayOf(0x55FF7A3C, 0x22FF6A30, 0x00FF6A30), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        val m = Matrix(); m.setScale(1f, if (strip) 0.18f else 0.30f, cx, y); halo.setLocalMatrix(m)
        p.shader = halo
        c.drawRect(0f, 0f, w.toFloat(), y + 3 * d, p)

        // the line: a soft glow, then a thin bright core, both fading toward the edges
        fun across(a: Int, r: Int, g: Int, bl: Int) = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.argb(0, r, g, bl), Color.argb(a / 2, r, g, bl), Color.argb(a, r, g, bl), Color.argb(a / 2, r, g, bl), Color.argb(0, r, g, bl)),
            floatArrayOf(0.02f, 0.25f, 0.5f, 0.75f, 0.98f), Shader.TileMode.CLAMP)
        p.shader = across(150, 255, 150, 90)
        p.maskFilter = BlurMaskFilter(6 * d, BlurMaskFilter.Blur.NORMAL)
        c.drawRect(0f, y - 3 * d, w.toFloat(), y + 3 * d, p)
        p.maskFilter = null
        p.shader = across(255, 255, 220, 180)
        c.drawRect(0f, y - 0.75f * d, w.toFloat(), y + 0.75f * d, p)
        return bmp
}

/**
 * The pill's background: the same black and sunrise line, with rounded corners.
 * A drawable always gets the pill's real size, so it can't end up blank.
 */
class DawnDrawable(private val d: Float, private val radius: Float) : android.graphics.drawable.Drawable() {
    private var cache: Bitmap? = null
    private val clip = Path()
    private val rect = android.graphics.RectF()

    override fun onBoundsChange(bounds: Rect) {
        cache?.recycle(); cache = null
        rect.set(bounds); clip.reset(); clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        val bw = bounds.width(); val bh = bounds.height()
        if (bw <= 0 || bh <= 0) return
        val b = cache ?: paintDawn(bw, bh, bh - 11 * d, true, d).also { cache = it }
        canvas.save(); canvas.clipPath(clip)
        canvas.drawBitmap(b, bounds.left.toFloat(), bounds.top.toFloat(), null)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * The time drawn like a glowing digital alarm clock: slanted seven-segment digits,
 * faint unlit segments behind, a soft glow, and (optionally) a reflection fading below.
 */
class SegClockView(c: Context, private val digitHeightDp: Float, private val reflect: Boolean) : View(c) {
    var color = Dawn.AMBER
    private var text = ""
    private var ampm = ""
    private var img: Bitmap? = null
    private val d = c.resources.displayMetrics.density
    private val H get() = digitHeightDp * d
    private val pad get() = H * 0.16f
    /** Distance from the top of this view to the bottom of the digits. */
    val digitsBottom get() = pad + H

    fun setTime(t: String, ap: String) {
        if (t == text && ap == ampm) return
        val widthChanged = t.length != text.length || ap.isEmpty() != ampm.isEmpty()
        text = t; ampm = ap
        img?.recycle(); img = null
        if (widthChanged) requestLayout()
        invalidate()
    }

    private fun contentWidth(): Float {
        val h = H; var w = 0f
        for (ch in text) w += if (ch == ':') h * 0.22f else h * 0.52f + h * 0.16f
        if (ampm.isNotEmpty()) w += h * 0.55f
        return w
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = contentWidth() + pad * 2
        val h = H * (if (reflect) 1.55f else 1f) + pad * 2
        setMeasuredDimension(w.toInt().coerceAtLeast(1), h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        if (text.isEmpty()) return
        val b = img ?: render().also { img = it }
        canvas.drawBitmap(b, 0f, 0f, null)
    }

    private fun render(): Bitmap {
        val h = H; val w = measuredWidth.coerceAtLeast(1); val totalH = measuredHeight.coerceAtLeast(1)
        val faceH = (h + pad * 2).toInt()
        val face = Bitmap.createBitmap(w, faceH, Bitmap.Config.ARGB_8888)
        val lit = Path(); val off = Path()
        val dw = h * 0.52f; val gap = h * 0.16f; val t = h * 0.115f; val sl = 0.08f
        var x = pad; val y = pad
        for (ch in text) {
            if (ch == ':') {
                val r = t * 0.55f
                for (cy in floatArrayOf(y + h * 0.32f, y + h * 0.70f)) {
                    val cx = x + h * 0.08f + sl * (h - (cy - y))
                    lit.addCircle(cx, cy, r, Path.Direction.CW)
                }
                x += h * 0.22f; continue
            }
            val on = ON[ch] ?: ""
            for ((k, poly) in segments(x, y, dw, h, t, sl)) (if (k in on) lit else off).addPath(poly)
            x += dw + gap
        }
        val c = Canvas(face)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color; p.alpha = 22; c.drawPath(off, p)

        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@SegClockView.color
            textSize = h * 0.16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        // glow: wide soft pass, then a tight one, then the sharp digits
        for ((radius, alpha) in listOf(h * 0.09f to 200, h * 0.025f to 255)) {
            val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = this@SegClockView.color; this.alpha = alpha
                maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
            }
            c.drawPath(lit, gp)
        }
        p.alpha = 255; c.drawPath(lit, p)
        if (ampm.isNotEmpty()) {
            val ax = x + h * 0.02f; val ay = y + h * 0.04f - tp.ascent()
            val gtp = Paint(tp).apply { maskFilter = BlurMaskFilter(h * 0.04f, BlurMaskFilter.Blur.NORMAL) }
            c.drawText(ampm, ax, ay, gtp); c.drawText(ampm, ax, ay, tp)
        }

        if (!reflect) return face
        val out = Bitmap.createBitmap(w, totalH, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        oc.drawBitmap(face, 0f, 0f, null)
        // reflection: the face flipped, faded from ~28% to nothing
        val refH = totalH - faceH + (pad * 0.6f).toInt()
        if (refH > 0) {
            val ref = Bitmap.createBitmap(w, refH, Bitmap.Config.ARGB_8888)
            val rc = Canvas(ref)
            rc.save(); rc.scale(1f, -1f, 0f, 0f); rc.translate(0f, -(y + h + pad * 0.3f))
            rc.drawBitmap(face, 0f, 0f, null); rc.restore()
            val mp = Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, refH * 0.62f, 0x48000000, 0x00000000, Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            rc.drawRect(0f, 0f, w.toFloat(), refH.toFloat(), mp)
            oc.drawBitmap(ref, 0f, y + h + pad * 0.3f, null)
            ref.recycle()
        }
        face.recycle()
        return out
    }

    private fun segments(x: Float, y: Float, w: Float, h: Float, t: Float, sl: Float): List<Pair<Char, Path>> {
        val g = t * 0.22f; val hh = h / 2
        fun poly(vararg pts: Float): Path {
            val p = Path()
            var i = 0
            while (i < pts.size) {
                val px = pts[i] + sl * (h - (pts[i + 1] - y)); val py = pts[i + 1]
                if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
                i += 2
            }
            p.close(); return p
        }
        return listOf(
            'a' to poly(x + t / 2 + g, y, x + w - t / 2 - g, y, x + w - t - g, y + t, x + t + g, y + t),
            'b' to poly(x + w, y + t / 2 + g, x + w, y + hh - g, x + w - t, y + hh - t / 2 - g, x + w - t, y + t + g),
            'c' to poly(x + w, y + hh + g, x + w, y + h - t / 2 - g, x + w - t, y + h - t - g, x + w - t, y + hh + t / 2 + g),
            'd' to poly(x + t + g, y + h - t, x + w - t - g, y + h - t, x + w - t / 2 - g, y + h, x + t / 2 + g, y + h),
            'e' to poly(x, y + hh + g, x + t, y + hh + t / 2 + g, x + t, y + h - t - g, x, y + h - t / 2 - g),
            'f' to poly(x, y + t / 2 + g, x + t, y + t + g, x + t, y + hh - t / 2 - g, x, y + hh - g),
            'g' to poly(x + t / 2 + g, y + hh, x + t + g, y + hh - t / 2, x + w - t - g, y + hh - t / 2,
                x + w - t / 2 - g, y + hh, x + w - t - g, y + hh + t / 2, x + t + g, y + hh + t / 2)
        )
    }

    companion object {
        private val ON = mapOf(
            '0' to "abcdef", '1' to "bc", '2' to "abged", '3' to "abgcd", '4' to "fgbc",
            '5' to "afgcd", '6' to "afgedc", '7' to "abc", '8' to "abcdefg", '9' to "abcdfg", ' ' to ""
        )
    }
}
