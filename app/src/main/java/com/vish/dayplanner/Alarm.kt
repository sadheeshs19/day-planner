package com.vish.dayplanner

import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

/** The morning alarm: rings at the time set on the plan screen and opens the planner. */
object Alarm {
    const val ACTION_RING = "com.vish.dayplanner.RING"
    const val ACTION_SNOOZE = "com.vish.dayplanner.SNOOZE"
    private const val CHANNEL = "alarm"
    const val NOTIF_ID = 7

    private fun prefs(c: Context) = c.getSharedPreferences("alarm", Context.MODE_PRIVATE)
    fun isOn(c: Context) = prefs(c).getBoolean("on", false)
    fun hour(c: Context) = prefs(c).getInt("h", 6)
    fun minute(c: Context) = prefs(c).getInt("m", 0)

    fun set(c: Context, on: Boolean, h: Int = hour(c), m: Int = minute(c)) {
        prefs(c).edit().putBoolean("on", on).putInt("h", h).putInt("m", m).apply()
        schedule(c)
    }

    fun timeText(c: Context): String {
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour(c)); set(Calendar.MINUTE, minute(c)) }
        return DateFormat.getTimeFormat(c).format(cal.time)
    }

    private fun ringIntent(c: Context) = PendingIntent.getBroadcast(c, 1,
        Intent(c, AlarmReceiver::class.java).setAction(ACTION_RING),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** The next time the alarm rings, in millis. */
    fun nextTime(c: Context): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour(c)); set(Calendar.MINUTE, minute(c)); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= System.currentTimeMillis() + 1000) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    fun canRingOnTime(c: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    fun schedule(c: Context) = scheduleAt(c, if (isOn(c)) nextTime(c) else 0L)

    fun snooze(c: Context, mins: Int = 10) = scheduleAt(c, System.currentTimeMillis() + mins * 60_000L)

    private fun scheduleAt(c: Context, t: Long) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = ringIntent(c)
        am.cancel(pi)
        if (t == 0L) return
        val show = PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(t, show), pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
        }
    }

    /** Opens the alarm screen: straight away when Android allows it, and through a full-screen notification too. */
    /** If the task overlay covers the screen, shrink it to the pill so the alarm screen can be seen and tapped. */
    fun makeOverlaySmall(c: Context) {
        if (!FocusService.isRunning) return
        try { c.startService(Intent(c, FocusService::class.java).putExtra(FocusService.EXTRA_SMALL, true)) } catch (e: Exception) { }
    }

    fun ring(c: Context) {
        makeOverlaySmall(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Morning alarm", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false); setBypassDnd(true)
        })
        val open = Intent(c, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val full = PendingIntent.getActivity(c, 3, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Good morning")
            .setContentText("Tap to open your plan for today")
            .setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setOngoing(true)
            .build()
        try { nm.notify(NOTIF_ID, n) } catch (e: SecurityException) { }
        // With "display over other apps" allowed, Android lets the app open its screen itself.
        try { c.startActivity(open) } catch (e: Exception) { }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            Alarm.ACTION_RING -> { Alarm.schedule(c); Alarm.ring(c) }   // set tomorrow's, then ring
            Meals.ACTION_RING -> {
                val i = Meals.index(i.getStringExtra(Meals.EXTRA_MEAL))
                Meals.schedule(c, i); Meals.ring(c, i)
            }
            else -> { Alarm.schedule(c); Meals.scheduleAll(c) }          // after a restart or an update
        }
    }
}

/** What opens in the morning: the clock, the days left, and Start. */
class AlarmActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var vib: Vibrator? = null
    private lateinit var clock: ThinClockView
    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val tick = object : Runnable {
        override fun run() { clock.setTime(clockText().first, clockText().second); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.statusBarColor = 0xFF000000.toInt(); window.navigationBarColor = 0xFF000000.toInt()
        build()
        startSound()
        handler.postDelayed({ stopSound() }, 10 * 60_000L)   // stop ringing on its own after 10 minutes
    }

    private fun tv(sp: Float, color: Int, medium: Boolean = false) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color)
        typeface = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    private fun clockText(): Pair<String, String> {
        val cal = Calendar.getInstance()
        val m = cal.get(Calendar.MINUTE).toString().padStart(2, '0')
        return if (DateFormat.is24HourFormat(this)) "${cal.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0')}:$m" to ""
        else "${cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }}:$m" to (if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM")
    }

    private fun build() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val dawn = DawnView(this)
        root.addView(dawn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        clock = ThinClockView(this, 110f, reflect = true, showDate = true)
        clock.setTime(clockText().first, clockText().second)
        col.addView(clock)

        col.addView(tv(14f, Dawn.AMBER, true).apply { text = "GOOD MORNING"; letterSpacing = 0.2f }, lp(top = 4f))

        val g = PlanStore.grid(this)
        val days = PlanStore.daysLeftText(this)
        if (g != null && days != null) {
            val grid = DayGridView(this, 16f, 4.5f).apply {
                dim = Dawn.SQUARE_AHEAD
                total = g.first; passed = g.second; todayFrac = PlanStore.todayFraction()
                cols = if (g.first <= 40) 10 else if (g.first <= 120) 15 else 20
            }
            col.addView(grid, lp(top = 22f))
            col.addView(tv(30f, Dawn.INK, true).apply { text = days.substringBefore(" to ") }, lp(top = 16f))
            if (days.contains(" to ")) col.addView(tv(16f, Dawn.MUTED).apply { text = "to " + days.substringAfter(" to ") }, lp(top = 2f))
        }

        val now = PlanStore.now(this)
        col.addView(tv(17f, Dawn.MUTED).apply {
            gravity = Gravity.CENTER
            text = when (now.kind) {
                PlanStore.Kind.EMPTY -> "Nothing planned for today yet."
                PlanStore.Kind.END -> "Today's tasks are all done."
                else -> "${now.taskCount} ${if (now.taskCount == 1) "task" else "tasks"} today. First: ${now.item?.title ?: ""}"
            }
        }, lp(top = 22f))

        val start = tv(20f, Dawn.BUTTON_TEXT, true).apply {
            text = if (now.kind == PlanStore.Kind.EMPTY) "Open my plan" else "Start"
            gravity = Gravity.CENTER; minHeight = dp(64f)
            setPadding(dp(40f), dp(14f), dp(40f), dp(14f))
            background = GradientDrawable().apply { setColor(Dawn.BUTTON); cornerRadius = 32 * d }
            setOnClickListener { onStart(now.kind) }
        }
        col.addView(start, LinearLayout.LayoutParams(dp(300f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(26f) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun quiet(label: String, click: () -> Unit) = tv(16f, Dawn.MUTED).apply {
            text = label; gravity = Gravity.CENTER; minHeight = dp(48f); setPadding(dp(18f), 0, dp(18f), 0); setOnClickListener { click() }
        }
        row.addView(quiet("Snooze 10 min") { Alarm.snooze(this); finishAlarm() })
        row.addView(quiet("Stop alarm") { finishAlarm() })
        col.addView(row, lp(top = 10f))

        val scroll = android.widget.ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val wrap = FrameLayout(this)
        wrap.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        scroll.addView(wrap)
        root.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val a = IntArray(2); val bb = IntArray(2)
        root.viewTreeObserver.addOnGlobalLayoutListener {
            clock.getLocationInWindow(a); dawn.getLocationInWindow(bb)
            dawn.lineY = (a[1] - bb[1]) + clock.digitsBottom + dp(4f)
        }
        setContentView(root)
    }

    private fun lp(top: Float) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(top); gravity = Gravity.CENTER_HORIZONTAL
    }

    /** Start: stop ringing, start the first task, and show it full screen over everything. */
    private fun onStart(kind: PlanStore.Kind) {
        if (kind == PlanStore.Kind.READY) PlanStore.start(this)
        if (kind == PlanStore.Kind.EMPTY || !Settings.canDrawOverlays(this)) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            try { startForegroundService(Intent(this, FocusService::class.java)) }
            catch (e: Exception) { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        finishAlarm()
    }

    private fun finishAlarm() {
        stopSound()
        getSystemService(NotificationManager::class.java).cancel(Alarm.NOTIF_ID)
        finish()
    }

    private fun startSound() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@AlarmActivity, uri); isLooping = true; prepare(); start()
            }
        } catch (e: Exception) { }
        try {
            @Suppress("DEPRECATION")
            vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 800), 0))
        } catch (e: Exception) { }
    }

    private fun stopSound() {
        try { player?.stop(); player?.release() } catch (e: Exception) { }
        player = null
        try { vib?.cancel() } catch (e: Exception) { }
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }
    override fun onDestroy() { stopSound(); handler.removeCallbacksAndMessages(null); super.onDestroy() }
    @Deprecated("Back is the same as Stop alarm")
    override fun onBackPressed() { finishAlarm() }
}
