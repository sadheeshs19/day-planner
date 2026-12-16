package com.vish.dayplanner

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Plan screen: today's and tomorrow's tasks, the countdown date, and the button that shows the overlay. */
class MainActivity : Activity() {

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private var showTomorrow = false
    private var clearArmedAt = 0L

    private lateinit var left: LinearLayout
    private lateinit var right: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlanStore.seedIfNew(this)
        Alarm.schedule(this)
        Meals.scheduleAll(this)
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        // In the evening, open on tomorrow's plan.
        showTomorrow = java.time.LocalTime.now().hour >= 17
        buildLayout()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // ---------------- small view helpers ----------------

    private fun tv(sp: Float, color: Int, medium: Boolean = false) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color)
        typeface = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    private fun bg(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill); cornerRadius = radius * d; setStroke(dp(1), stroke)
    }

    private fun button(label: String, kind: String) = tv(16f, when (kind) {
        "primary" -> Palette.BG; "accent" -> Palette.SAGE; else -> Palette.INK
    }, true).apply {
        text = label; gravity = Gravity.CENTER
        minHeight = dp(52)
        setPadding(dp(20), dp(12), dp(20), dp(12))
        background = when (kind) {
            "primary" -> bg(Palette.SAGE, Palette.SAGE, 28)
            "accent" -> bg(Palette.BG, Palette.SAGE, 28)
            else -> bg(Palette.BG, Palette.LINE, 28)
        }
    }

    private fun small(label: String) = tv(15f, Palette.MUTED).apply {
        text = label; gravity = Gravity.CENTER
        minWidth = dp(44); minHeight = dp(44)
        setPadding(dp(10), dp(8), dp(10), dp(8))
    }

    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun gap(top: Int) = full().apply { topMargin = dp(top) }

    // ---------------- layout ----------------

    private fun buildLayout() {
        val wide = resources.configuration.screenWidthDp >= 840
        val root = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(28), dp(36), dp(28), dp(28))
        }
        left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (wide) {
            root.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(40) })
            root.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f))
        } else {
            root.addView(left, full())
            root.addView(right, gap(28))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Palette.BG)
            isFillViewport = true
            addView(root)
        })
    }

    private fun render() {
        renderLeft()
        renderRight()
    }

    private fun renderLeft() {
        left.removeAllViews()
        left.addView(tv(30f, Palette.INK, true).apply { text = "Day planner" })

        // countdown card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(16), dp(16))
            background = bg(Palette.PANEL, Palette.LINE, 16)
        }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(tv(14f, Palette.MUTED).apply { text = "Count down to" })
        val target = PlanStore.target(this)
        words.addView(tv(22f, Palette.INK, true).apply {
            text = target?.format(DateTimeFormatter.ofPattern("MMM d, yyyy")) ?: "No date set"
        })
        words.addView(tv(14f, Palette.SAGE).apply {
            text = PlanStore.daysLeftText(this@MainActivity)?.substringBefore(" to ") ?: "Pick a date to see the days left on top of everything."
        })
        card.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val change = button(if (target == null) "Set date" else "Change", "plain")
        change.setOnClickListener { pickDate() }
        card.addView(change)
        left.addView(card, gap(20))
        if (target != null) {
            val remove = small("Remove date").apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(8), dp(8), dp(8)) }
            remove.setOnClickListener { PlanStore.setTarget(this, null); render(); nudgeOverlay() }
            left.addView(remove)
        }

        // morning alarm
        val alarm = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(16), dp(16))
            background = bg(Palette.PANEL, Palette.LINE, 16)
        }
        val aw = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        aw.addView(tv(14f, Palette.MUTED).apply { text = "Morning alarm" })
        val on = Alarm.isOn(this)
        aw.addView(tv(22f, Palette.INK, true).apply { text = if (on) Alarm.timeText(this@MainActivity) else "Off" })
        aw.addView(tv(14f, Palette.SAGE).apply {
            text = if (on) "Rings every day and opens your plan" else "Set a time and it rings and opens your plan each morning."
        })
        alarm.addView(aw, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val setTime = button(if (on) "Change" else "Set time", "plain")
        setTime.setOnClickListener { pickAlarmTime() }
        alarm.addView(setTime)
        left.addView(alarm, gap(12))
        if (on) {
            val offA = small("Turn off alarm").apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(8), dp(8), dp(8)) }
            offA.setOnClickListener { Alarm.set(this, false); render() }
            left.addView(offA)
        }

        // meal times
        val meals = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(16), dp(8))
            background = bg(Palette.PANEL, Palette.LINE, 16)
        }
        meals.addView(tv(14f, Palette.MUTED).apply { text = "Meal times" })
        meals.addView(tv(14f, Palette.SAGE).apply { text = "Rings every day to remind you to eat" }, gap(2))
        Meals.ALL.forEachIndexed { i, meal ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(tv(16f, Palette.MUTED).apply { text = meal.name }, LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT))
            val mOn = Meals.isOn(this, i)
            row.addView(tv(20f, if (mOn) Palette.INK else Palette.MUTED, true).apply {
                text = if (mOn) Meals.timeText(this@MainActivity, i) else "Off"
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val ch = small(if (mOn) "Change" else "Set time").apply { setTextColor(Palette.INK) }
            ch.setOnClickListener { pickMealTime(i) }
            row.addView(ch)
            meals.addView(row, gap(if (i == 0) 6 else 0))
        }
        left.addView(meals, gap(12))
        val anyOn = Alarm.isOn(this) || Meals.ALL.indices.any { Meals.isOn(this, it) }
        val blocked = Build.VERSION.SDK_INT >= 34 && !getSystemService(android.app.NotificationManager::class.java).canUseFullScreenIntent()
        if (anyOn && blocked) {
            val fix = small("Allow alarms to open full screen").apply {
                setTextColor(Palette.SAGE); gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(8), dp(8), dp(8))
            }
            fix.setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            }
            left.addView(fix)
        }

        // show / hide overlay
        val overlayOk = Settings.canDrawOverlays(this)
        val show = button(when {
            !overlayOk -> "Allow showing on top of other apps"
            FocusService.isRunning -> "Show full screen"
            else -> "Show on top of everything"
        }, "primary")
        show.setOnClickListener { showOverlay() }
        left.addView(show, gap(16))
        if (FocusService.isRunning) {
            val off = button("Turn off the overlay", "plain")
            off.setOnClickListener { stopService(Intent(this, FocusService::class.java)); left.postDelayed({ render() }, 200) }
            left.addView(off, gap(10))
        }

        val now = PlanStore.now(this)
        val status = when (now.kind) {
            PlanStore.Kind.TASK -> "Now: ${now.item?.title}"
            PlanStore.Kind.BREAK -> "On a break. Next: ${now.next?.title}"
            PlanStore.Kind.READY -> if (now.doneCount == 0) "Today starts with: ${now.item?.title}" else "Up next: ${now.item?.title}"
            PlanStore.Kind.END -> "Today's tasks are all done."
            PlanStore.Kind.EMPTY -> "Nothing planned for today yet."
        }
        left.addView(tv(16f, Palette.INK).apply { text = status }, gap(24))
        left.addView(tv(15f, Palette.MUTED).apply {
            text = "Plan tomorrow in the evening. In the morning, tap the button above and it shows one task at a time, over every app."
            setLineSpacing(0f, 1.3f)
        }, gap(8))
        if (!overlayOk) left.addView(tv(14f, Palette.MUTED).apply {
            text = "The first time, Android asks you to turn on \"Allow display over other apps\" for Day Planner. Turn it on, then come back."
            setLineSpacing(0f, 1.3f)
        }, gap(12))
    }

    private fun renderRight() {
        right.removeAllViews()
        val date = if (showTomorrow) PlanStore.tomorrow() else PlanStore.today()
        val items = PlanStore.items(this, date)
        val prog = if (showTomorrow) PlanStore.Progress() else PlanStore.progress(this)

        // Today / Tomorrow
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tab(label: String, on: Boolean, click: () -> Unit) = tv(15f, if (on) Palette.BG else Palette.INK, true).apply {
            text = label; gravity = Gravity.CENTER; minHeight = dp(44)
            setPadding(dp(24), dp(10), dp(24), dp(10))
            background = if (on) bg(Palette.SAGE, Palette.SAGE, 22) else bg(Palette.BG, Palette.LINE, 22)
            setOnClickListener { click() }
        }
        val fmt = DateTimeFormatter.ofPattern("EEE d")
        tabs.addView(tab("Today · ${PlanStore.today().format(fmt)}", !showTomorrow) { showTomorrow = false; render() })
        tabs.addView(tab("Tomorrow · ${PlanStore.tomorrow().format(fmt)}", showTomorrow) { showTomorrow = true; render() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(10) })
        right.addView(tabs)

        val tasks = items.filter { !it.isBreak }
        val total = items.sumOf { it.mins }
        right.addView(tv(14f, Palette.MUTED).apply {
            text = if (tasks.isEmpty()) "Nothing planned yet." else
                "${tasks.size} ${if (tasks.size == 1) "task" else "tasks"}" + (if (total > 0) " · ${PlanStore.mins(total)} with breaks" else "")
        }, gap(14))
        if (PlanStore.isSample(this, date)) right.addView(tv(13f, Palette.MUTED).apply {
            text = "This is a sample plan so you can try it. Clear it when you make your own."
        }, gap(4))

        var n = 0
        items.forEachIndexed { i, it ->
            if (!it.isBreak) n++
            right.addView(row(date, items, i, if (it.isBreak) 0 else n, it.id in prog.done || it.id == prog.cur && prog.phase != "ready", it.id == prog.cur), gap(8))
        }

        val adds = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val addTask = button("Add task", "accent")
        addTask.setOnClickListener { editTask(date, null) }
        adds.addView(addTask, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val addBreak = button("Add break", "plain")
        addBreak.setOnClickListener { editBreak(date, null) }
        adds.addView(addBreak, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
        right.addView(adds, gap(16))

        val haveTitles = PlanStore.routines(this).map { it.title }.toSet()
        val postureIn = Posture.exercises.filter { !it.needsStick }.all { it.title in haveTitles }
        val posture = button(if (postureIn) "Morning posture routine · in your plan" else "Add morning posture routine · 10 min", "plain")
        posture.setOnClickListener { postureDialog(date) }
        right.addView(posture, gap(10))

        val extra = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START }
        if (showTomorrow && items.isEmpty() && PlanStore.items(this, PlanStore.today()).isNotEmpty()) {
            val copy = small("Copy today's plan")
            copy.setOnClickListener {
                val copied = PlanStore.items(this, PlanStore.today()).map { x -> PlanStore.Item(PlanStore.newId(), x.isBreak, x.title, x.details, x.mins, x.routine) }
                PlanStore.saveItems(this, date, copied); render()
            }
            extra.addView(copy)
        }
        if (!showTomorrow && prog.done.isNotEmpty()) {
            val restart = small("Start today over")
            restart.setOnClickListener { PlanStore.restartDay(this); render(); nudgeOverlay() }
            extra.addView(restart)
        }
        if (items.isNotEmpty()) {
            val clear = small(if (System.currentTimeMillis() - clearArmedAt < 4000) "Tap again to clear" else "Clear this day")
            clear.setOnClickListener {
                if (System.currentTimeMillis() - clearArmedAt > 4000) { clearArmedAt = System.currentTimeMillis(); render() }
                else { clearArmedAt = 0L; PlanStore.clearDay(this, date); render(); nudgeOverlay() }
            }
            extra.addView(clear)
        }
        right.addView(extra, gap(10))
    }

    private fun row(date: LocalDate, items: MutableList<PlanStore.Item>, i: Int, number: Int, done: Boolean, current: Boolean): View {
        val item = items[i]; val it = item
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(if (it.isBreak) 4 else 10), dp(6), dp(if (it.isBreak) 4 else 10))
            background = if (it.isBreak) bg(Palette.BG, Palette.LINE, 12) else bg(Palette.PANEL, if (current) Palette.SAGE else Palette.LINE, 12)
        }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = tv(if (it.isBreak) 14f else 17f, if (done || it.isBreak) Palette.MUTED else Palette.INK, !it.isBreak).apply {
            text = if (it.isBreak) "Break" else "$number   ${it.title}"
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        words.addView(head)
        if (!it.isBreak && it.details.isNotBlank()) words.addView(tv(14f, Palette.MUTED).apply {
            text = it.details; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        box.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (it.routine != null) box.addView(tv(12f, Palette.SAGE).apply {
            text = "Every day"; setPadding(dp(10), dp(3), dp(10), dp(3)); background = bg(Palette.BG, Palette.SAGE_DIM, 10)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
        if (done) box.addView(tv(13f, Palette.SAGE).apply { text = if (current) "Now" else "Done"; setPadding(dp(8), 0, dp(8), 0) })
        if (it.mins > 0) box.addView(tv(14f, Palette.MUTED).apply { text = PlanStore.mins(it.mins); setPadding(dp(8), 0, dp(4), 0) })

        val up = small("↑"); up.alpha = if (i == 0) 0.3f else 1f
        up.setOnClickListener { if (i > 0) { java.util.Collections.swap(items, i, i - 1); saveAndRender(date, items) } }
        val down = small("↓"); down.alpha = if (i == items.size - 1) 0.3f else 1f
        down.setOnClickListener { if (i < items.size - 1) { java.util.Collections.swap(items, i, i + 1); saveAndRender(date, items) } }
        val edit = small("Edit")
        edit.setOnClickListener { if (item.isBreak) editBreak(date, item) else editTask(date, item) }
        box.addView(up); box.addView(down); box.addView(edit)
        return box
    }

    private fun saveAndRender(date: LocalDate, items: List<PlanStore.Item>) {
        PlanStore.saveItems(this, date, items)
        PlanStore.clearSampleFlag(this, date)
        render(); nudgeOverlay()
    }

    // ---------------- dialogs ----------------

    private fun field(hint: String, value: String, multi: Boolean = false, number: Boolean = false) = EditText(this).apply {
        this.hint = hint; setText(value)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        inputType = when {
            number -> InputType.TYPE_CLASS_NUMBER
            multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        if (multi) { minLines = 2; maxLines = 6; gravity = Gravity.TOP or Gravity.START }
    }

    private fun form(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(8), dp(24), 0)
        views.forEach { v -> addView(v, gap(8)) }
    }

    private fun repeatBox(item: PlanStore.Item?) = CheckBox(this).apply {
        text = "Repeat every day"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        isChecked = item?.routine != null
    }

    /** Saves the day, then keeps the daily routine in step with the Repeat every day box. */
    private fun saveWithRoutine(date: LocalDate, items: MutableList<PlanStore.Item>, it: PlanStore.Item, repeat: Boolean) {
        if (repeat || it.routine != null) PlanStore.setRoutine(this, date, it, repeat)
        saveAndRender(date, items)
    }

    private fun editTask(date: LocalDate, item: PlanStore.Item?) {
        val title = field("What to do", item?.title ?: "")
        val details = field("Details (optional)", item?.details ?: "", multi = true)
        val mins = field("Minutes (optional)", if ((item?.mins ?: 0) > 0) item!!.mins.toString() else "", number = true)
        val repeat = repeatBox(item)
        val b = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if (item == null) "Add task" else "Edit task")
            .setView(form(title, details, mins, repeat))
            .setPositiveButton("Save") { _, _ ->
                val t = title.text.toString().trim()
                if (t.isEmpty()) { Toast.makeText(this, "Give the task a name", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val m = mins.text.toString().toIntOrNull()?.coerceIn(0, 24 * 60) ?: 0
                val items = PlanStore.items(this, date)
                var x = items.firstOrNull { x -> x.id == item?.id }
                if (x != null) { x.title = t; x.details = details.text.toString().trim(); x.mins = m }
                else { x = PlanStore.Item(PlanStore.newId(), false, t, details.text.toString().trim(), m); items.add(x) }
                saveWithRoutine(date, items, x, repeat.isChecked)
            }
            .setNegativeButton("Cancel", null)
        if (item != null) b.setNeutralButton("Delete") { _, _ -> delete(date, item) }
        b.show()
    }

    private fun editBreak(date: LocalDate, item: PlanStore.Item?) {
        val mins = field("Minutes", (item?.mins ?: 10).toString(), number = true)
        val repeat = repeatBox(item)
        val b = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if (item == null) "Add break" else "Edit break")
            .setMessage("The break timer runs after the task before it.")
            .setView(form(mins, repeat))
            .setPositiveButton("Save") { _, _ ->
                val m = mins.text.toString().toIntOrNull()?.coerceIn(1, 24 * 60) ?: 10
                val items = PlanStore.items(this, date)
                var x = items.firstOrNull { x -> x.id == item?.id }
                if (x != null) x.mins = m
                else { x = PlanStore.Item(PlanStore.newId(), true, "", "", m); items.add(x) }
                saveWithRoutine(date, items, x, repeat.isChecked)
            }
            .setNegativeButton("Cancel", null)
        if (item != null) b.setNeutralButton("Delete") { _, _ -> delete(date, item) }
        b.show()
    }

    /** Shows the ready-made posture routine with how to do each exercise, and adds it to every morning. */
    private fun postureDialog(date: LocalDate) {
        val have = PlanStore.routines(this).map { it.title }.toSet()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(4), dp(24), dp(8)) }
        list.addView(tv(15f, Palette.MUTED).apply {
            text = "About 10 minutes. Each exercise is its own step, so the overlay shows one at a time and you tap Done to go to the next."
        })
        Posture.exercises.forEachIndexed { i, e ->
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(tv(17f, Palette.INK, true).apply { text = "${i + 1}   ${e.title}" },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (e.title in have) head.addView(tv(13f, Palette.SAGE).apply { text = "In your plan"; setPadding(dp(8), 0, dp(8), 0) })
            head.addView(tv(14f, Palette.MUTED).apply { text = PlanStore.mins(e.mins) })
            list.addView(head, gap(18))
            if (e.needsStick) list.addView(tv(13f, Palette.SAGE).apply { text = Posture.STICK_NOTE }, gap(2))
            list.addView(tv(15f, Palette.MUTED).apply { text = e.how; setLineSpacing(0f, 1.15f) }, gap(4))
        }
        val stick = CheckBox(this).apply {
            text = "I have the posture stick (adds the 2 stick exercises)"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isChecked = Posture.exercises.filter { it.needsStick }.all { it.title in have }
        }
        list.addView(stick, gap(18))
        val scroll = ScrollView(this).apply { addView(list) }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Morning posture routine")
            .setView(scroll)
            .setPositiveButton("Add to every morning") { _, _ ->
                val pick = Posture.exercises.filter { !it.needsStick || stick.isChecked }
                    .map { PlanStore.Item("", false, it.title, it.how, it.mins) }
                val before = PlanStore.routines(this).size
                PlanStore.addRoutinesAtTop(this, date, pick)
                val added = PlanStore.routines(this).size - before
                Toast.makeText(this, if (added > 0) "Added to the top of your plan, every day. Delete one from a day to skip it that day."
                    else "These are already in your plan every day.", Toast.LENGTH_LONG).show()
                render(); nudgeOverlay()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun delete(date: LocalDate, item: PlanStore.Item) {
        val items = PlanStore.items(this, date)
        items.removeAll { x -> x.id == item.id }
        saveAndRender(date, items)
        if (item.routine != null) Toast.makeText(this,
            "Removed from this day only. To stop it every day, edit it and untick Repeat every day.", Toast.LENGTH_LONG).show()
    }

    private fun pickAlarmTime() {
        android.app.TimePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, { _, h, m ->
            Alarm.set(this, true, h, m)
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
            Toast.makeText(this, "Alarm set for ${Alarm.timeText(this)} every morning", Toast.LENGTH_SHORT).show()
            render()
        }, Alarm.hour(this), Alarm.minute(this), android.text.format.DateFormat.is24HourFormat(this)).show()
    }

    private fun pickMealTime(i: Int) {
        val name = Meals.ALL[i].name
        val dlg = android.app.TimePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, { _, h, m ->
            Meals.set(this, i, true, h, m)
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
            Toast.makeText(this, "$name set for ${Meals.timeText(this, i)} every day", Toast.LENGTH_SHORT).show()
            render()
        }, Meals.hour(this, i), Meals.minute(this, i), android.text.format.DateFormat.is24HourFormat(this))
        if (Meals.isOn(this, i)) dlg.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Turn off") { _, _ ->
            Meals.set(this, i, false); render()
        }
        dlg.show()
    }

    private fun pickDate() {
        val start = PlanStore.target(this) ?: PlanStore.today().plusDays(30)
        DatePickerDialog(this, android.R.style.Theme_Material_Dialog_Alert, { _, y, m, day ->
            PlanStore.setTarget(this, LocalDate.of(y, m + 1, day))
            render(); nudgeOverlay()
        }, start.year, start.monthValue - 1, start.dayOfMonth).show()
    }

    // ---------------- overlay ----------------

    private fun nudgeOverlay() { /* the overlay re-reads everything every second */ }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Turn on \"Allow display over other apps\", then come back", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        startOverlay()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) startOverlay()   // works even if notifications were declined
    }

    private fun startOverlay() {
        startForegroundService(Intent(this, FocusService::class.java))
        left.postDelayed({ render() }, 300)
    }
}
