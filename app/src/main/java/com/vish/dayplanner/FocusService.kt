package com.vish.dayplanner

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextUtils
import android.text.format.DateFormat
import android.graphics.Outline
import android.view.ViewOutlineProvider
import java.util.Calendar
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Date
import kotlin.math.hypot

object Palette {
    const val BG = 0xFF0B0C0B.toInt()
    const val PANEL = 0xFF161A17.toInt()
    const val LINE = 0xFF2A302B.toInt()
    const val INK = 0xFFE8ECE6.toInt()
    const val MUTED = 0xFF97A196.toInt()
    const val SAGE = 0xFFA3B89C.toInt()
    const val SAGE_DIM = 0xFF3A4638.toInt()
}

/** One square per day to the countdown date: green gone, orange today (fills as the day goes), dark ahead. */
class DayGridView(c: Context, private val cellDp: Float, private val gapDp: Float) : View(c) {
    var total = 0
    var passed = 0
    var todayFrac = 0f
    var cols = 10
    var dim = Palette.SAGE_DIM
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = c.resources.displayMetrics.density
    private val green = 0xFF7EBA6E.toInt()
    private val orange = 0xFFE0791A.toInt()

    override fun onMeasure(w: Int, h: Int) {
        val cell = cellDp * d; val gap = gapDp * d
        val c = if (total <= 0) 0 else minOf(cols, total)
        val rows = if (total <= 0) 0 else (total + cols - 1) / cols
        setMeasuredDimension(((cell + gap) * c - gap).toInt().coerceAtLeast(0), ((cell + gap) * rows - gap).toInt().coerceAtLeast(0))
    }

    override fun onDraw(canvas: Canvas) {
        val cell = cellDp * d; val gap = gapDp * d; val r = cell * 0.22f
        for (i in 0 until total) {
            val x = (i % cols) * (cell + gap); val y = (i / cols) * (cell + gap)
            val box = RectF(x, y, x + cell, y + cell)
            when {
                i < passed -> { p.style = Paint.Style.FILL; p.color = green; canvas.drawRoundRect(box, r, r, p) }
                i == passed -> {
                    p.style = Paint.Style.FILL; p.color = dim; canvas.drawRoundRect(box, r, r, p)
                    p.color = orange
                    canvas.save(); canvas.clipRect(x, y, x + cell * todayFrac, y + cell); canvas.drawRoundRect(box, r, r, p); canvas.restore()
                    p.style = Paint.Style.STROKE; p.strokeWidth = d; canvas.drawRoundRect(box, r, r, p)
                }
                else -> { p.style = Paint.Style.FILL; p.color = dim; canvas.drawRoundRect(box, r, r, p) }
            }
        }
    }
}

/** A thin progress line. */
class BarView(c: Context) : View(c) {
    var frac = 0f
    var track = Palette.SAGE_DIM
    var fill = Palette.SAGE
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        p.color = track
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, p)
        p.color = fill
        val w = width * frac.coerceIn(0f, 1f)
        if (w > 0f) canvas.drawRoundRect(RectF(0f, 0f, w.coerceAtLeast(height.toFloat()), height.toFloat()), r, r, p)
    }
}

/**
 * Shows the current task over every app. Full screen by default (task, clock, days left),
 * or a small pill you can drag. Keeps running as a foreground service.
 */
class FocusService : Service() {

    companion object {
        var isRunning = false
        private const val CHANNEL = "focus"
        private const val NOTIF_ID = 1
        const val EXTRA_SMALL = "small"
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var big = true
    private var bigShown = false
    private var smallShown = false
    private var ticks = 0

    // full screen views
    private lateinit var full: FrameLayout
    private lateinit var fp: WindowManager.LayoutParams
    private lateinit var tvCount: TextView
    private lateinit var clockView: SegClockView
    private lateinit var dawn: DawnView
    private lateinit var pillClock: SegClockView
    private lateinit var tvDays: TextView
    private lateinit var tvDaysTo: TextView
    private lateinit var grid: DayGridView
    private lateinit var gridBox: LinearLayout
    private lateinit var pillGrid: DayGridView
    private lateinit var tvPillDays: TextView
    private lateinit var pillRight: LinearLayout
    private lateinit var tvLabel: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvDetails: TextView
    private lateinit var detailsScroll: ScrollView
    private lateinit var tvTimer: TextView
    private lateinit var bar: BarView
    private lateinit var btnMain: TextView
    private lateinit var btnUndo: TextView

    // small pill views
    private lateinit var pill: FrameLayout
    private lateinit var pp: WindowManager.LayoutParams
    private lateinit var tvPillTitle: TextView
    private lateinit var tvPillSub: TextView

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private val screenW get() = resources.displayMetrics.widthPixels
    private val screenH get() = resources.displayMetrics.heightPixels

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val small = intent?.getBooleanExtra(EXTRA_SMALL, false) ?: false
        setBig(!small)
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startInForeground()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildFull()
        buildPill()
        handler.post(ticker)
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        removeBig(); removeSmall()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (smallShown) {
            pp.x = pp.x.coerceIn(0, (screenW - dp(80f)).coerceAtLeast(0))
            pp.y = pp.y.coerceIn(dp(24f), (screenH - dp(80f)).coerceAtLeast(dp(24f)))
            try { wm.updateViewLayout(pill, pp) } catch (e: Exception) {}
        }
    }

    // ---------------- helpers ----------------

    private fun text(sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private fun button(label: String, primary: Boolean) = text(18f, if (primary) Palette.BG else Palette.INK, bold = true).apply {
        text = label
        gravity = Gravity.CENTER
        minHeight = dp(56f)
        setPadding(dp(28f), dp(14f), dp(28f), dp(14f))
        background = GradientDrawable().apply {
            setColor(if (primary) Palette.SAGE else Palette.BG)
            cornerRadius = 28 * density
            setStroke(dp(1f), if (primary) Palette.SAGE else Palette.LINE)
        }
    }

    private fun quiet(label: String) = text(15f, Dawn.MUTED).apply {
        text = label
        gravity = Gravity.CENTER
        minHeight = dp(48f)
        setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
    }

    // ---------------- full screen ----------------

    private fun buildFull() {
        full = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        dawn = DawnView(this)
        full.addView(dawn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // the task, on the left: alarm-clock time with its reflection, then what to do now
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
        }
        clockView = SegClockView(this, 120f, true)
        col.addView(clockView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = -dp(24f); bottomMargin = -dp(16f)
        })

        tvLabel = text(13f, Dawn.AMBER, bold = true).apply { setPadding(0, dp(6f), 0, 0) }
        tvLabel.apply { letterSpacing = 0.12f; isAllCaps = true }
        col.addView(tvLabel)
        tvTitle = text(40f, Dawn.INK, bold = true).apply { setPadding(0, dp(4f), 0, dp(8f)); setLineSpacing(0f, 1.05f) }
        col.addView(tvTitle)

        tvDetails = text(18f, Dawn.MUTED).apply { setLineSpacing(0f, 1.35f) }
        detailsScroll = ScrollView(this).apply { addView(tvDetails); isVerticalScrollBarEnabled = false }
        col.addView(detailsScroll, LinearLayout.LayoutParams(dp(560f).coerceAtMost(screenW), ViewGroup.LayoutParams.WRAP_CONTENT))

        tvTimer = text(22f, Dawn.INK).apply { setPadding(0, dp(22f), 0, dp(10f)) }
        col.addView(tvTimer)
        bar = BarView(this).apply { track = Dawn.TRACK; fill = Dawn.AMBER }
        col.addView(bar, LinearLayout.LayoutParams(dp(300f), dp(5f)).apply { bottomMargin = dp(26f) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        btnMain = text(18f, Dawn.BUTTON_TEXT, bold = true).apply {
            text = "Start"; gravity = Gravity.CENTER
            minHeight = dp(54f); minWidth = dp(220f)
            setPadding(dp(28f), dp(14f), dp(28f), dp(14f))
            background = GradientDrawable().apply { setColor(Dawn.BUTTON); cornerRadius = 27 * density }
        }
        btnMain.setOnClickListener { onMain() }
        row.addView(btnMain, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8f) })
        btnUndo = quiet("Undo")
        btnUndo.setOnClickListener { PlanStore.undo(this); refresh() }
        row.addView(btnUndo)
        val planBtn = quiet("Open plan")
        planBtn.setOnClickListener { openPlan() }
        row.addView(planBtn)
        val offBtn = quiet("Turn off")
        offBtn.setOnClickListener { stopSelf() }
        row.addView(offBtn)
        col.addView(row)

        // day squares on the right, in a soft dark panel, rows running left to right
        gridBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28f), dp(30f), dp(28f), dp(28f))
            background = GradientDrawable().apply {
                setColor(Dawn.PANEL); cornerRadius = 22 * density; setStroke(dp(1f), Dawn.PANEL_LINE)
            }
        }
        grid = DayGridView(this, 20f, 5.6f).apply { dim = Dawn.SQUARE_AHEAD }
        gridBox.addView(grid)
        tvDays = text(22f, Dawn.INK, bold = true).apply { setPadding(0, dp(20f), 0, 0) }
        gridBox.addView(tvDays)
        tvDaysTo = text(15f, Dawn.MUTED).apply { setPadding(0, dp(4f), 0, 0) }
        gridBox.addView(tvDaysTo)

        val wide = resources.configuration.screenWidthDp >= 800
        // the clock's digits sit on the sunrise line in the middle of the screen
        val topPad = (screenH / 2 - clockView.digitsBottom.toInt()).coerceAtLeast(dp(72f))
        val body = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(dp(64f), topPad, dp(64f), dp(40f))
        }
        body.addView(col, if (wide) LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(gridBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (wide) { leftMargin = dp(48f); topMargin = clockView.digitsBottom.toInt() + dp(30f) } else topMargin = dp(40f)
        })
        val outer = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        outer.addView(body, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        full.addView(outer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // keep the line just under the digits wherever the layout puts them
        val a = IntArray(2); val b = IntArray(2)
        outer.viewTreeObserver.addOnGlobalLayoutListener {
            if (!clockView.isAttachedToWindow) return@addOnGlobalLayoutListener
            clockView.getLocationInWindow(a); dawn.getLocationInWindow(b)
            dawn.lineY = (a[1] - b[1]) + clockView.digitsBottom + dp(4f)
        }

        // top corners, over everything
        tvCount = text(15f, Dawn.MUTED).apply { setPadding(dp(64f), dp(36f), 0, 0) }
        full.addView(tvCount, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        val smallBtn = quiet("Make small").apply { setTextColor(Dawn.MUTED); setPadding(dp(16f), dp(26f), dp(40f), dp(10f)) }
        smallBtn.setOnClickListener { setBig(false) }
        full.addView(smallBtn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))

        fp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        ).apply { gravity = Gravity.TOP or Gravity.START }
    }

    // ---------------- small pill ----------------

    @SuppressLint("ClickableViewAccessibility")
    private fun buildPill() {
        pill = FrameLayout(this).apply {
            background = GradientDrawable().apply { setColor(0xFF1A1B40.toInt()); cornerRadius = 26 * density }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 26 * density) }
            }
            clipToOutline = true
            elevation = 8 * density
        }
        pill.addView(DawnView(this, strip = true), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(10f), dp(18f), dp(10f))
        }
        pill.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        pillClock = SegClockView(this, 30f, false)
        content.addView(pillClock)
        fun divider() = View(this).apply { setBackgroundColor(0x33FFFFFF) }
        content.addView(divider(), LinearLayout.LayoutParams(dp(1f), dp(40f)).apply { leftMargin = dp(6f); rightMargin = dp(14f) })

        tvPillTitle = text(16f, Dawn.INK, bold = true).apply {
            maxWidth = dp(260f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(tvPillTitle)
        tvPillSub = text(13f, Dawn.AMBER).apply { maxWidth = dp(260f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        words.addView(tvPillSub)
        content.addView(words)

        // day squares on the right of the pill
        pillRight = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        pillRight.addView(divider(), LinearLayout.LayoutParams(dp(1f), dp(40f)).apply { leftMargin = dp(16f); rightMargin = dp(14f) })
        val gcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pillGrid = DayGridView(this, 6f, 2f).apply { dim = Dawn.SQUARE_AHEAD }
        gcol.addView(pillGrid)
        tvPillDays = text(11f, Dawn.MUTED).apply { setPadding(0, dp(4f), 0, 0) }
        gcol.addView(tvPillDays)
        pillRight.addView(gcol)
        content.addView(pillRight)

        pp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(16f); y = dp(80f) }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        pill.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = pp.x; startY = pp.y; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!moved && hypot(dx, dy) > slop) moved = true
                    if (moved) {
                        pp.x = (startX + dx.toInt()).coerceIn(0, (screenW - pill.width).coerceAtLeast(0))
                        pp.y = (startY + dy.toInt()).coerceIn(0, (screenH - pill.height).coerceAtLeast(0))
                        try { wm.updateViewLayout(pill, pp) } catch (ex: Exception) {}
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) setBig(true)
            }
            true
        }
    }

    // ---------------- showing / hiding ----------------

    private fun setBig(b: Boolean) {
        big = b
        if (b) { removeSmall(); addBig() } else { removeBig(); addSmall() }
        refresh()
    }

    private fun addBig() { if (!bigShown) try { wm.addView(full, fp); bigShown = true } catch (e: Exception) {} }
    private fun removeBig() { if (bigShown) { try { wm.removeView(full) } catch (e: Exception) {}; bigShown = false } }
    private fun addSmall() { if (!smallShown) try { wm.addView(pill, pp); smallShown = true } catch (e: Exception) {} }
    private fun removeSmall() { if (smallShown) { try { wm.removeView(pill) } catch (e: Exception) {}; smallShown = false } }

    private fun openPlan() {
        setBig(false)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun onMain() {
        when (PlanStore.now(this).kind) {
            PlanStore.Kind.READY -> PlanStore.start(this)
            PlanStore.Kind.TASK -> PlanStore.finishTask(this)
            PlanStore.Kind.BREAK -> PlanStore.endBreakAndStart(this)
            PlanStore.Kind.END -> { stopSelf(); return }
            PlanStore.Kind.EMPTY -> { openPlan(); return }
        }
        refresh()
        updateNotification()
    }

    // ---------------- updates ----------------

    private fun clock(): String = DateFormat.getTimeFormat(this).format(Date())

    /** The time for the alarm-clock digits, and AM/PM (empty on a 24-hour phone). */
    private fun clockParts(): Pair<String, String> {
        val cal = Calendar.getInstance()
        val m = cal.get(Calendar.MINUTE).toString().padStart(2, '0')
        return if (DateFormat.is24HourFormat(this)) {
            "${cal.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0')}:$m" to ""
        } else {
            val h = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
            "$h:$m" to (if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM")
        }
    }

    private fun refresh() {
        val n = PlanStore.now(this)
        val now = System.currentTimeMillis()
        val elapsed = now - n.startedAt
        val planned = (n.item?.mins ?: 0) * 60_000L
        val days = PlanStore.daysLeftText(this)

        // chime once when a task's planned time is up or a break ends
        if (!n.chimed && planned > 0 && elapsed >= planned && (n.kind == PlanStore.Kind.TASK || n.kind == PlanStore.Kind.BREAK)) {
            PlanStore.markChimed(this)
            chime()
            if (n.kind == PlanStore.Kind.BREAK && !big) setBig(true)
        }

        var label = ""; var title = ""; var details = ""; var timer = ""; var frac = -1f; var main = ""
        var pillTitle = ""; var pillSub = ""
        when (n.kind) {
            PlanStore.Kind.EMPTY -> {
                title = "Nothing planned for today"; details = "Open the plan and add a few tasks."; main = "Open plan"
                pillTitle = "Nothing planned"; pillSub = "Tap to open"
            }
            PlanStore.Kind.READY -> {
                label = if (n.doneCount == 0) "First up" else "Up next"
                title = n.item!!.title; details = n.item.details
                timer = PlanStore.mins(n.item.mins)
                main = "Start"
                pillTitle = "Next: ${n.item.title}"; pillSub = "Tap to start"
            }
            PlanStore.Kind.TASK -> {
                label = "Now"
                title = n.item!!.title; details = n.item.details
                if (planned > 0) {
                    timer = if (elapsed < planned) "${PlanStore.mmss(planned - elapsed)} left" else "Time's up. Finish when you're ready."
                    frac = elapsed.toFloat() / planned
                } else timer = "${PlanStore.mmss(elapsed)} so far"
                main = "Done"
                pillTitle = n.item.title
                pillSub = (if (planned > 0 && elapsed < planned) "${PlanStore.mmss(planned - elapsed)} left" else PlanStore.mmss(elapsed))
            }
            PlanStore.Kind.BREAK -> {
                label = "Break"
                if (elapsed < planned) {
                    title = PlanStore.mmss(planned - elapsed)
                    frac = elapsed.toFloat() / planned.coerceAtLeast(1)
                } else title = "Break's over"
                details = "Up next: ${n.next?.title ?: ""}"
                main = "Start next task"
                pillTitle = if (elapsed < planned) "Break · ${PlanStore.mmss(planned - elapsed)}" else "Break's over"
                pillSub = "Next: ${n.next?.title ?: ""}"
            }
            PlanStore.Kind.END -> {
                title = "That's everything for today"
                details = "${n.doneCount} of ${n.taskCount} tasks done. Plan tomorrow when you're ready."
                main = "Close"
                pillTitle = "Day done"; pillSub = "${n.doneCount} of ${n.taskCount} done"
            }
        }
        val g = PlanStore.grid(this)
        val dayFrac = PlanStore.todayFraction()

        if (bigShown) {
            tvCount.text = if (n.taskCount > 0 && n.kind != PlanStore.Kind.END) "Task ${n.taskNo} of ${n.taskCount}" else ""
            val (tm, ap) = clockParts(); clockView.setTime(tm, ap)
            tvDays.text = days?.substringBefore(" to ") ?: ""
            tvDaysTo.text = if (days != null && days.contains(" to ")) "to " + days.substringAfter(" to ") else ""
            gridBox.visibility = if (days == null || g == null) View.GONE else View.VISIBLE
            if (g != null) setGrid(grid, g, dayFrac)
            tvLabel.text = label
            tvLabel.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
            tvTitle.text = title
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (n.kind == PlanStore.Kind.BREAK && elapsed < planned) 48f else 40f)
            tvDetails.text = details
            detailsScroll.visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
            val lp = detailsScroll.layoutParams
            val maxH = (screenH * 0.28f).toInt()
            tvDetails.measure(View.MeasureSpec.makeMeasureSpec(dp(560f).coerceAtMost(screenW), View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
            val want = if (tvDetails.measuredHeight > maxH) maxH else ViewGroup.LayoutParams.WRAP_CONTENT
            if (lp.height != want) { lp.height = want; detailsScroll.layoutParams = lp }
            tvTimer.text = timer
            tvTimer.visibility = if (timer.isEmpty()) View.GONE else View.VISIBLE
            bar.visibility = if (frac < 0f) View.INVISIBLE else View.VISIBLE
            bar.frac = frac; bar.invalidate()
            btnMain.text = main
            btnUndo.visibility = if (PlanStore.canUndo(this)) View.VISIBLE else View.GONE
        }
        if (smallShown) {
            val (tm, ap) = clockParts(); pillClock.setTime(tm, ap)
            tvPillTitle.text = pillTitle
            tvPillSub.text = pillSub
            pillRight.visibility = if (days == null || g == null) View.GONE else View.VISIBLE
            if (g != null) setGrid(pillGrid, g, dayFrac)
            tvPillDays.text = days?.substringBefore(" to ") ?: ""
        }
        if (++ticks % 15 == 0) updateNotification()
    }

    private fun setGrid(v: DayGridView, g: Pair<Int, Int>, dayFrac: Float) {
        val changed = v.total != g.first
        v.total = g.first; v.passed = g.second; v.todayFrac = dayFrac
        v.cols = if (g.first <= 40) 10 else if (g.first <= 120) 15 else 20
        if (changed) v.requestLayout()
        v.invalidate()
    }

    private fun chime() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(this, uri)?.play()
        } catch (e: Exception) {}
        try {
            val v = getSystemService(Vibrator::class.java)
            v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 140, 180), -1))
        } catch (e: Exception) {}
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Current task", NotificationManager.IMPORTANCE_LOW))
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
    }

    private fun buildNotification(): Notification {
        val n = PlanStore.now(this)
        val title = when (n.kind) {
            PlanStore.Kind.TASK -> "Now: ${n.item?.title}"
            PlanStore.Kind.BREAK -> "Break, then ${n.next?.title}"
            PlanStore.Kind.READY -> "Next: ${n.item?.title}"
            PlanStore.Kind.END -> "Day done"
            PlanStore.Kind.EMPTY -> "Nothing planned for today"
        }
        val open = Intent(this, FocusService::class.java)
        val pi = PendingIntent.getService(this, 0, open, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(PlanStore.daysLeftText(this) ?: "Tap to show the full screen")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun updateNotification() {
        try { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification()) } catch (e: Exception) {}
    }
}
