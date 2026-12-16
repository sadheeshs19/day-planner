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
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

/** Meal times: breakfast, lunch and dinner each ring at their own time, every day. */
object Meals {
    const val ACTION_RING = "com.vish.dayplanner.MEAL"
    const val EXTRA_MEAL = "meal"
    private const val CHANNEL = "meals"
    private const val NOTIF_BASE = 40

    data class Meal(val key: String, val name: String, val h: Int, val m: Int)
    val ALL = listOf(Meal("b", "Breakfast", 9, 0), Meal("l", "Lunch", 13, 0), Meal("d", "Dinner", 19, 0))
    fun index(key: String?) = ALL.indexOfFirst { it.key == key }.coerceAtLeast(0)

    private fun prefs(c: Context) = c.getSharedPreferences("meals", Context.MODE_PRIVATE)
    fun isOn(c: Context, i: Int) = prefs(c).getBoolean(ALL[i].key + "_on", true)
    fun hour(c: Context, i: Int) = prefs(c).getInt(ALL[i].key + "_h", ALL[i].h)
    fun minute(c: Context, i: Int) = prefs(c).getInt(ALL[i].key + "_m", ALL[i].m)

    fun set(c: Context, i: Int, on: Boolean, h: Int = hour(c, i), m: Int = minute(c, i)) {
        val k = ALL[i].key
        prefs(c).edit().putBoolean(k + "_on", on).putInt(k + "_h", h).putInt(k + "_m", m).apply()
        schedule(c, i)
    }

    fun timeText(c: Context, i: Int): String {
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour(c, i)); set(Calendar.MINUTE, minute(c, i)) }
        return DateFormat.getTimeFormat(c).format(cal.time)
    }

    private fun ringIntent(c: Context, i: Int) = PendingIntent.getBroadcast(c, 10 + i,
        Intent(c, AlarmReceiver::class.java).setAction(ACTION_RING).putExtra(EXTRA_MEAL, ALL[i].key),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun nextTime(c: Context, i: Int): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour(c, i)); set(Calendar.MINUTE, minute(c, i)); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= System.currentTimeMillis() + 1000) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    fun scheduleAll(c: Context) = ALL.indices.forEach { schedule(c, it) }
    fun schedule(c: Context, i: Int) = scheduleAt(c, i, if (isOn(c, i)) nextTime(c, i) else 0L)
    fun snooze(c: Context, i: Int, mins: Int = 15) = scheduleAt(c, i, System.currentTimeMillis() + mins * 60_000L)

    private fun scheduleAt(c: Context, i: Int, t: Long) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = ringIntent(c, i)
        am.cancel(pi)
        if (t == 0L) return
        val show = PendingIntent.getActivity(c, 30 + i, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(t, show), pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
        }
    }

    fun notifId(i: Int) = NOTIF_BASE + i

    /** Opens the meal screen, the same way the morning alarm opens its screen. */
    fun ring(c: Context, i: Int) {
        Alarm.makeOverlaySmall(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Meal times", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false)
        })
        val open = Intent(c, MealActivity::class.java).putExtra(EXTRA_MEAL, ALL[i].key)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val full = PendingIntent.getActivity(c, 20 + i, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("${ALL[i].name} time")
            .setContentText("Time to eat ${ALL[i].name.lowercase()}")
            .setCategory(Notification.CATEGORY_ALARM)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setAutoCancel(true)
            .build()
        try { nm.notify(notifId(i), n) } catch (e: SecurityException) { }
        try { c.startActivity(open) } catch (e: Exception) { }
    }
}

/** What opens at a meal time: the clock, which meal it is, and a button to stop the sound. */
class MealActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var vib: Vibrator? = null
    private var meal = 0
    private lateinit var clock: ThinClockView
    private val d get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * d).toInt()

    private val tick = object : Runnable {
        override fun run() { val t = clockText(); clock.setTime(t.first, t.second); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        meal = Meals.index(intent.getStringExtra(Meals.EXTRA_MEAL))
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.statusBarColor = 0xFF000000.toInt(); window.navigationBarColor = 0xFF000000.toInt()
        build()
        startSound()
        handler.postDelayed({ stopSound() }, 2 * 60_000L)   // ring for two minutes at most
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

    private fun lp(top: Float) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(top); gravity = Gravity.CENTER_HORIZONTAL
    }

    private fun build() {
        val name = Meals.ALL[meal].name
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val dawn = DawnView(this)
        root.addView(dawn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        clock = ThinClockView(this, 110f, reflect = true, showDate = true)
        val t = clockText(); clock.setTime(t.first, t.second)
        col.addView(clock)
        col.addView(tv(14f, Dawn.AMBER, true).apply { text = "${name.uppercase()} TIME"; letterSpacing = 0.2f }, lp(4f))
        col.addView(tv(34f, Dawn.INK, true).apply { text = "Time to eat ${name.lowercase()}" }, lp(22f))

        // the next meal that is on, if any
        val next = (1..2).map { (meal + it) % 3 }.firstOrNull { Meals.isOn(this, it) && it > meal }
        if (next != null) col.addView(tv(17f, Dawn.MUTED).apply {
            text = "${Meals.ALL[next].name} is at ${Meals.timeText(this@MealActivity, next)}"
        }, lp(10f))

        val ok = tv(20f, Dawn.BUTTON_TEXT, true).apply {
            text = "I'm eating"; gravity = Gravity.CENTER; minHeight = dp(64f)
            setPadding(dp(40f), dp(14f), dp(40f), dp(14f))
            background = GradientDrawable().apply { setColor(Dawn.BUTTON); cornerRadius = 32 * d }
            setOnClickListener { finishMeal() }
        }
        col.addView(ok, LinearLayout.LayoutParams(dp(300f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(30f) })
        col.addView(tv(16f, Dawn.MUTED).apply {
            text = "Remind me in 15 min"; gravity = Gravity.CENTER; minHeight = dp(48f); setPadding(dp(18f), 0, dp(18f), 0)
            setOnClickListener { Meals.snooze(this@MealActivity, meal); finishMeal() }
        }, lp(10f))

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

    private fun finishMeal() {
        stopSound()
        getSystemService(NotificationManager::class.java).cancel(Meals.notifId(meal))
        finish()
    }

    private fun startSound() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(this@MealActivity, uri); isLooping = true; prepare(); start()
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
    @Deprecated("Back is the same as I'm eating")
    override fun onBackPressed() { finishMeal() }
}
