package com.vish.dayplanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The "fast" clock: heavy, slanted racing-style digits in amber with a glow, a small AM/PM,
 * the date in spaced capitals above, and a faint reflection under the sunrise line.
 */
class ThinClockView(
    c: Context,
    private val capDp: Float,          // height of the digits
    private val reflect: Boolean,
    private val showDate: Boolean,
    font: String = "clock-fast.ttf",
    dateFont: String = "clock-fast-date.ttf"
) : View(c) {

    private val d = c.resources.displayMetrics.density
    private val cap get() = capDp * d
    val pad get() = cap * 0.10f
    private val top get() = pad + (if (showDate) cap * 0.34f else 0f)
    /** Distance from the top of this view to the bottom of the digits. */
    val digitsBottom get() = top + cap

    private val face: Typeface = try { Typeface.createFromAsset(c.assets, font) }
        catch (e: Exception) { Typeface.create("sans-serif-black", Typeface.BOLD) }
    private val dateFace: Typeface = try { Typeface.createFromAsset(c.assets, dateFont) }
        catch (e: Exception) { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val slant = 0.2f   // how far the digits lean forward

    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face; color = Dawn.AMBER; textSkewX = -slant
        textSize = 100f
        val r = Rect(); getTextBounds("8", 0, 1, r)
        textSize = 100f * capDp * d / r.height()
    }
    private val ampmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face; color = Dawn.AMBER; textSkewX = -slant
        textSize = (capDp * d * 0.24f).coerceAtLeast(10f * d)
    }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = dateFace; color = Dawn.MUTED; textSkewX = -slant
        textSize = (capDp * d * 0.12f).coerceAtLeast(11f * d); letterSpacing = 0.22f
    }

    private var text = ""
    private var ampm = ""
    private var date = ""
    private var img: Bitmap? = null

    fun setTime(t: String, ap: String) {
        val dt = if (showDate) SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(Date()).uppercase(Locale.getDefault()) else ""
        if (t == text && ap == ampm && dt == date) return
        val widthChanged = t.length != text.length || ap.isEmpty() != ampm.isEmpty() || dt.length != date.length
        text = t; ampm = ap; date = dt
        img?.recycle(); img = null
        if (widthChanged) requestLayout()
        invalidate()
    }

    private fun contentWidth(): Float {
        var w = digitPaint.measureText(text) + cap * slant
        if (ampm.isNotEmpty()) w += cap * 0.08f + ampmPaint.measureText(ampm)
        if (date.isNotEmpty()) w = maxOf(w, datePaint.measureText(date) + cap * 0.04f)
        return w
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = contentWidth() + pad * 2
        val h = digitsBottom + (if (reflect) cap * 0.5f else 0f) + pad
        setMeasuredDimension(w.toInt().coerceAtLeast(1), h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        if (text.isEmpty()) return
        val b = img ?: render().also { img = it }
        canvas.drawBitmap(b, 0f, 0f, null)
    }

    private fun render(): Bitmap {
        val w = measuredWidth.coerceAtLeast(1); val h = measuredHeight.coerceAtLeast(1)
        val base = digitsBottom
        val faceH = (base + pad * 0.3f).toInt().coerceAtMost(h)
        val lit = Bitmap.createBitmap(w, faceH, Bitmap.Config.ARGB_8888)
        val c = Canvas(lit)
        val x = pad
        // soft amber glow behind the digits, then the sharp digits
        val glow = Paint(digitPaint).apply {
            color = Dawn.AMBER; alpha = 200
            maskFilter = BlurMaskFilter(cap * 0.09f, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawText(text, x, base, glow)
        glow.alpha = 255; glow.maskFilter = BlurMaskFilter(cap * 0.025f, BlurMaskFilter.Blur.NORMAL)
        c.drawText(text, x, base, glow)
        c.drawText(text, x, base, digitPaint)
        if (ampm.isNotEmpty()) {
            val ax = x + digitPaint.measureText(text) + cap * (0.08f + slant)
            val ay = base - cap - ampmPaint.ascent() * 0.72f + cap * 0.04f
            c.drawText(ampm, ax, ay, ampmPaint)
        }
        if (date.isNotEmpty()) c.drawText(date, x + cap * 0.03f, top - cap * 0.2f, datePaint)

        if (!reflect) return lit
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        oc.drawBitmap(lit, 0f, 0f, null)
        // reflection of the digits only, flipped and faded out quickly
        val refTop = base + cap * 0.06f
        val refH = (h - refTop).toInt()
        if (refH > 0) {
            val ref = Bitmap.createBitmap(w, refH, Bitmap.Config.ARGB_8888)
            val rc = Canvas(ref)
            rc.save(); rc.scale(1f, -1f); rc.translate(0f, -base)
            rc.clipRect(0f, base - cap - 2f, w.toFloat(), base + 2f)
            rc.drawBitmap(lit, 0f, 0f, null); rc.restore()
            val mp = Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, refH * 0.9f, 0x3C000000, 0x00000000, Shader.TileMode.CLAMP)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            rc.drawRect(0f, 0f, w.toFloat(), refH.toFloat(), mp)
            oc.drawBitmap(ref, 0f, refTop, null)
            ref.recycle()
        }
        lit.recycle()
        return out
    }
}
