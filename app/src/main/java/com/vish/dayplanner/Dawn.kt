package com.vish.dayplanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/** Colours for the 5 a.m. look. */
object Dawn {
    const val INK = 0xFFF4EEE6.toInt()
    const val MUTED = 0xFFC4BAC8.toInt()
    const val AMBER = 0xFFFFB05C.toInt()
    const val SQUARE_AHEAD = 0xFF463E64.toInt()
    const val TRACK = 0x2EFFFFFF
    const val PANEL = 0x780A0A18
    const val PANEL_LINE = 0x1CFFFFFF
    const val BUTTON = 0xFFF4EEE6.toInt()
    const val BUTTON_TEXT = 0xFF1A1628.toInt()
}

/** A still early-morning scene: night sky fading to a peach glow behind low hills, a few stars. */
class DawnView(c: Context, private val horizon: Float = 0.88f) : View(c) {
    private var cache: Bitmap? = null

    // takes only the size it is given, so a small pill doesn't grow to fit the scene
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        fun size(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(size(wSpec), size(hSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        cache?.recycle(); cache = null
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val b = cache ?: render(width, height).also { cache = it }
        canvas.drawBitmap(b, 0f, 0f, null)
    }

    private fun render(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val hy = h * horizon
        p.shader = LinearGradient(0f, 0f, 0f, hy,
            intArrayOf(0xFF090C20.toInt(), 0xFF1A1B40.toInt(), 0xFF4A3462.toInt(), 0xFFA66070.toInt(), 0xFFEC966C.toInt()),
            floatArrayOf(0f, 0.35f, 0.62f, 0.80f, 0.97f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)

        // warm glow where the sun will come up
        val cx = w * 0.62f; val r = h * 0.5f
        val glow = RadialGradient(cx, hy + h * 0.02f, r,
            intArrayOf(0xA0FFC890.toInt(), 0x50FF9A70, 0x00FF9A70), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        val m = Matrix(); m.setScale(1.7f, 1f, cx, hy); glow.setLocalMatrix(m)
        p.shader = glow
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null

        // faint stars in the upper sky
        val rnd = Random(4)
        val dens = resources.displayMetrics.density
        repeat((w * h / 14000).coerceIn(20, 120)) {
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h * 0.45f
            val a = ((0.3f + rnd.nextFloat() * 0.45f) * (1f - y / (h * 0.5f)) * 255).toInt().coerceIn(0, 255)
            p.color = Color.argb(a, 235, 235, 250)
            c.drawCircle(x, y, (0.5f + rnd.nextFloat() * 0.6f) * dens, p)
        }

        hills(c, p, w, h, hy - 6 * dens, 16 * dens, 0xFF2C1E3A.toInt(), 1)
        hills(c, p, w, h, hy + 18 * dens, 12 * dens, 0xFF120E1E.toInt(), 7)
        return bmp
    }

    private fun hills(c: Canvas, p: Paint, w: Int, h: Int, base: Float, amp: Float, color: Int, seed: Int) {
        val rnd = Random(seed)
        val ph = FloatArray(3) { rnd.nextFloat() * 6f }
        val d = resources.displayMetrics.density
        val path = Path(); path.moveTo(0f, h.toFloat())
        var x = 0f
        while (x <= w + 8) {
            val xd = x / d
            val y = base - amp * (0.55f * sin(xd / 170f + ph[0]) + 0.3f * sin(xd / 83f + ph[1]) + 0.15f * sin(xd / 37f + ph[2]))
            path.lineTo(x, y); x += 8 * d
        }
        path.lineTo(w.toFloat(), h.toFloat()); path.close()
        p.color = color; c.drawPath(path, p)
    }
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
        val h = H * (if (reflect) 1.75f else 1f) + pad * 2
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
