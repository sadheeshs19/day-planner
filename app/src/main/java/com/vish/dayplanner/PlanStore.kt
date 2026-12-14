package com.vish.dayplanner

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** Plans and progress, kept on the tablet in SharedPreferences. One list per date. */
object PlanStore {

    class Item(
        val id: String,
        val isBreak: Boolean,
        var title: String,
        var details: String,
        var mins: Int,
        var routine: String? = null   // set when this repeats every day: the routine's id
    )

    class Progress(
        var phase: String = "ready",      // ready | task | break
        var cur: String? = null,          // id of the task or break that is running
        var t: Long = 0L,                 // when it started
        val done: MutableSet<String> = mutableSetOf(),
        var chimed: Boolean = false
    )

    enum class Kind { EMPTY, READY, TASK, BREAK, END }

    /** What the day looks like right now. */
    class Now(
        val kind: Kind,
        val item: Item?,          // the running task or break, or the next task when READY
        val next: Item?,          // during a break: the task after it
        val taskNo: Int,          // 1-based number of the task shown
        val taskCount: Int,
        val doneCount: Int,
        val startedAt: Long,
        val chimed: Boolean
    )

    private fun prefs(c: Context) = c.getSharedPreferences("plan", Context.MODE_PRIVATE)

    fun today(): LocalDate = LocalDate.now()
    fun tomorrow(): LocalDate = today().plusDays(1)

    fun newId(): String = UUID.randomUUID().toString().substring(0, 8)

    // ---------- items ----------

    private fun parseItems(json: String?): MutableList<Item> {
        val out = mutableListOf<Item>()
        try {
            val a = JSONArray(json ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Item(o.getString("id"), o.optBoolean("b"), o.optString("title"), o.optString("details"), o.optInt("mins"),
                    o.optString("r").ifEmpty { null }))
            }
        } catch (e: Exception) { }
        return out
    }

    private fun itemsJson(list: List<Item>): String {
        val a = JSONArray()
        for (it in list) a.put(JSONObject().apply {
            put("id", it.id); put("b", it.isBreak); put("title", it.title); put("details", it.details); put("mins", it.mins)
            if (it.routine != null) put("r", it.routine)
        })
        return a.toString()
    }

    /**
     * The plan for a day. A day that has never been planned (today or later) starts
     * with the daily routine, so routine tasks show up without retyping.
     */
    fun items(c: Context, d: LocalDate): MutableList<Item> {
        val saved = prefs(c).getString("items_$d", null)
        if (saved != null) return parseItems(saved)
        if (d.isBefore(today())) return mutableListOf()
        val r = routines(c)
        if (r.isEmpty()) return mutableListOf()
        val list = r.map { Item(newId(), it.isBreak, it.title, it.details, it.mins, it.id) }.toMutableList()
        saveItems(c, d, list)
        return list
    }

    fun saveItems(c: Context, d: LocalDate, list: List<Item>) {
        prefs(c).edit().putString("items_$d", itemsJson(list)).apply()
    }

    // ---------- daily routine ----------

    /** The tasks and breaks that repeat every day, in order. Each one's id is its routine id. */
    fun routines(c: Context): MutableList<Item> = parseItems(prefs(c).getString("routine", "[]"))

    private fun saveRoutines(c: Context, list: List<Item>) {
        prefs(c).edit().putString("routine", itemsJson(list)).apply()
    }

    /**
     * Turns "Repeat every day" on or off for an item in [date]'s plan (the item is changed in place;
     * the caller saves that day). On: the routine gets this task, and an already-planned later day gets it too.
     * Off: the routine stops; days already planned keep their copy.
     */
    fun setRoutine(c: Context, date: LocalDate, item: Item, on: Boolean) {
        val list = routines(c)
        if (on) {
            val rid = item.routine ?: item.id
            item.routine = rid
            val tpl = Item(rid, item.isBreak, item.title, item.details, item.mins)
            val at = list.indexOfFirst { it.id == rid }
            if (at >= 0) list[at] = tpl else list.add(tpl)
            saveRoutines(c, list)
            var d = date.plusDays(1)
            while (!d.isAfter(tomorrow())) {
                val saved = prefs(c).getString("items_$d", null)
                if (saved != null) {
                    val day = parseItems(saved)
                    if (day.none { it.routine == rid }) {
                        day.add(Item(newId(), item.isBreak, item.title, item.details, item.mins, rid))
                        saveItems(c, d, day)
                    }
                }
                d = d.plusDays(1)
            }
        } else {
            val rid = item.routine ?: return
            list.removeAll { it.id == rid }
            saveRoutines(c, list)
            item.routine = null
        }
    }

    /**
     * Adds tasks to the top of the daily routine, and to the top of [date]'s plan and any
     * already-planned day after it (up to tomorrow). Skips a task whose title is already in the routine.
     */
    fun addRoutinesAtTop(c: Context, date: LocalDate, tasks: List<Item>) {
        val have = routines(c)
        val add = tasks.filter { t -> have.none { it.title == t.title && it.isBreak == t.isBreak } }
            .map { Item(newId(), it.isBreak, it.title, it.details, it.mins) }
        if (add.isEmpty()) return
        var d = date
        while (!d.isAfter(tomorrow())) {
            val saved = prefs(c).getString("items_$d", null)
            if (d == date || saved != null) {
                val day = items(c, d)
                val copies = add.filter { a -> day.none { it.routine == a.id } }
                    .map { Item(newId(), it.isBreak, it.title, it.details, it.mins, it.id) }
                day.addAll(0, copies)
                saveItems(c, d, day)
                prefs(c).edit().remove("sample_$d").apply()
            }
            d = d.plusDays(1)
        }
        have.addAll(0, add)
        saveRoutines(c, have)
    }

    fun isSample(c: Context, d: LocalDate) = prefs(c).getBoolean("sample_$d", false)
    fun clearSampleFlag(c: Context, d: LocalDate) { prefs(c).edit().remove("sample_$d").apply() }

    /** First launch: a neutral sample day so the screens have something in them. */
    fun seedIfNew(c: Context) {
        val p = prefs(c)
        if (p.getBoolean("seeded", false)) return
        val d = today()
        if (items(c, d).isEmpty()) {
            saveItems(c, d, listOf(
                Item(newId(), false, "Morning walk", "Around the block. Leave the phone at home.", 20),
                Item(newId(), true, "", "", 10),
                Item(newId(), false, "Answer emails", "Reply to anything older than two days, then close the inbox.", 30),
                Item(newId(), true, "", "", 5),
                Item(newId(), false, "Read", "Two chapters of the current book.", 25),
                Item(newId(), false, "Tidy the desk", "Clear everything off, wipe it, put back only what you use.", 10)
            ))
            p.edit().putBoolean("sample_$d", true).apply()
        }
        p.edit().putBoolean("seeded", true).apply()
    }

    // ---------- progress ----------

    private fun progJson(p: Progress) = JSONObject().apply {
        put("phase", p.phase); put("cur", p.cur ?: ""); put("t", p.t); put("chimed", p.chimed)
        put("done", JSONArray(p.done.toList()))
    }.toString()

    private fun parseProg(s: String?): Progress {
        if (s.isNullOrEmpty()) return Progress()
        return try {
            val o = JSONObject(s)
            val done = mutableSetOf<String>()
            val a = o.optJSONArray("done") ?: JSONArray()
            for (i in 0 until a.length()) done.add(a.getString(i))
            Progress(o.optString("phase", "ready"), o.optString("cur").ifEmpty { null }, o.optLong("t"), done, o.optBoolean("chimed"))
        } catch (e: Exception) { Progress() }
    }

    fun progress(c: Context, d: LocalDate = today()) = parseProg(prefs(c).getString("prog_$d", null))

    private fun saveProgress(c: Context, p: Progress, d: LocalDate = today()) {
        prefs(c).edit().putString("prog_$d", progJson(p)).apply()
    }

    private fun snapshot(c: Context, d: LocalDate = today()) {
        prefs(c).edit().putString("undo_$d", prefs(c).getString("prog_$d", "") ?: "").apply()
    }

    fun canUndo(c: Context) = prefs(c).contains("undo_${today()}")

    fun undo(c: Context) {
        val d = today()
        val prev = prefs(c).getString("undo_$d", null) ?: return
        prefs(c).edit().putString("prog_$d", prev).remove("undo_$d").apply()
    }

    fun restartDay(c: Context, d: LocalDate = today()) {
        prefs(c).edit().remove("prog_$d").remove("undo_$d").apply()
    }

    fun clearDay(c: Context, d: LocalDate) {
        prefs(c).edit().putString("items_$d", "[]").remove("prog_$d").remove("undo_$d").remove("sample_$d").apply()
    }

    fun markChimed(c: Context) {
        val p = progress(c); p.chimed = true; saveProgress(c, p)
    }

    // ---------- the day's flow ----------

    fun now(c: Context): Now {
        val items = items(c, today())
        val p = progress(c)
        val tasks = items.filter { !it.isBreak }
        val doneCount = tasks.count { it.id in p.done }
        if (tasks.isEmpty()) return Now(Kind.EMPTY, null, null, 0, 0, 0, 0L, false)
        val cur = items.firstOrNull { it.id == p.cur }

        if (p.phase == "task" && cur != null && !cur.isBreak) {
            return Now(Kind.TASK, cur, null, tasks.indexOf(cur) + 1, tasks.size, doneCount, p.t, p.chimed)
        }
        if (p.phase == "break" && cur != null && cur.isBreak) {
            val nextTask = items.drop(items.indexOf(cur) + 1).firstOrNull { !it.isBreak && it.id !in p.done }
            if (nextTask != null) {
                return Now(Kind.BREAK, cur, nextTask, tasks.indexOf(nextTask) + 1, tasks.size, doneCount, p.t, p.chimed)
            }
        }
        val next = tasks.firstOrNull { it.id !in p.done }
            ?: return Now(Kind.END, null, null, tasks.size, tasks.size, doneCount, 0L, false)
        return Now(Kind.READY, next, null, tasks.indexOf(next) + 1, tasks.size, doneCount, 0L, false)
    }

    /** Start the next task that isn't done. Breaks before it are skipped. */
    fun start(c: Context, takeSnapshot: Boolean = true) {
        if (takeSnapshot) snapshot(c)
        val items = items(c, today())
        val p = progress(c)
        startNextIn(items, p)
        saveProgress(c, p)
    }

    private fun startNextIn(items: List<Item>, p: Progress) {
        val i = items.indexOfFirst { !it.isBreak && it.id !in p.done }
        if (i < 0) { p.phase = "ready"; p.cur = null; return }
        for (j in 0 until i) if (items[j].isBreak) p.done.add(items[j].id)
        p.phase = "task"; p.cur = items[i].id; p.t = System.currentTimeMillis(); p.chimed = false
    }

    /** Finish the running task. A planned break after it starts on its own. */
    fun finishTask(c: Context) {
        snapshot(c)
        val items = items(c, today())
        val p = progress(c)
        p.cur?.let { p.done.add(it) }
        val i = items.indexOfFirst { it.id !in p.done }
        val hasTaskAfter = i >= 0 && items.drop(i).any { !it.isBreak && it.id !in p.done }
        if (i >= 0 && items[i].isBreak && hasTaskAfter) {
            p.phase = "break"; p.cur = items[i].id; p.t = System.currentTimeMillis(); p.chimed = false
        } else {
            if (!hasTaskAfter) items.forEach { if (it.isBreak) p.done.add(it.id) }
            p.phase = "ready"; p.cur = null; p.chimed = false
        }
        saveProgress(c, p)
    }

    /** End the break (early or on time) and start the next task straight away. */
    fun endBreakAndStart(c: Context) {
        snapshot(c)
        val items = items(c, today())
        val p = progress(c)
        if (p.phase == "break") p.cur?.let { p.done.add(it) }
        startNextIn(items, p)
        saveProgress(c, p)
    }

    // ---------- countdown date ----------

    fun target(c: Context): LocalDate? =
        prefs(c).getString("target", null)?.let { try { LocalDate.parse(it) } catch (e: Exception) { null } }

    fun setTarget(c: Context, d: LocalDate?) {
        if (d == null) prefs(c).edit().remove("target").remove("targetFrom").apply()
        else prefs(c).edit().putString("target", d.toString()).putString("targetFrom", today().toString()).apply()
    }

    /** The day the countdown date was set: the first square of the grid. */
    fun targetFrom(c: Context): LocalDate =
        prefs(c).getString("targetFrom", null)?.let { try { LocalDate.parse(it) } catch (e: Exception) { null } } ?: today()

    /** Squares for the day grid: (total days, days already gone), or null without a date. */
    fun grid(c: Context): Pair<Int, Int>? {
        val t = target(c) ?: return null
        val from = targetFrom(c)
        val total = java.time.temporal.ChronoUnit.DAYS.between(from, t).toInt().coerceIn(1, 400)
        val passed = java.time.temporal.ChronoUnit.DAYS.between(from, today()).toInt().coerceIn(0, total)
        return total to passed
    }

    fun todayFraction(): Float {
        val n = java.time.LocalTime.now()
        return (n.toSecondOfDay() / 86400f).coerceIn(0f, 1f)
    }

    /** "18 days left to Dec 31", or null when no date is set. */
    fun daysLeftText(c: Context): String? {
        val t = target(c) ?: return null
        val n = java.time.temporal.ChronoUnit.DAYS.between(today(), t)
        val when_ = t.format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
        return when {
            n > 1 -> "$n days left to $when_"
            n == 1L -> "1 day left to $when_"
            n == 0L -> "$when_ is today"
            else -> "${-n} ${if (n == -1L) "day" else "days"} since $when_"
        }
    }

    // ---------- formatting ----------

    fun mmss(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    fun mins(m: Int): String = when {
        m <= 0 -> ""
        m < 60 -> "$m min"
        m % 60 == 0 -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}
