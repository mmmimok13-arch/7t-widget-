package com.example.schedule7t

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import android.widget.TextView
import java.util.Calendar

private const val TICK = "com.example.schedule7t.TICK"

private fun m(h: Int, min: Int) = h * 60 + min

// Расписание звонков: начало to конец (минуты от полуночи), по порядку уроков
private val BELLS = listOf(
    m(8, 5) to m(8, 50), m(9, 0) to m(9, 40), m(10, 0) to m(10, 40), m(10, 50) to m(11, 35),
    m(11, 45) to m(12, 30), m(12, 45) to m(13, 30), m(13, 50) to m(14, 35), m(14, 50) to m(15, 35)
)

// Уроки по дням: "предмет" to "кабинет". null = урока нет, "" = кабинет не указан
private val WEEK: Map<Int, List<Pair<String, String>?>> = mapOf(
    Calendar.MONDAY to listOf(
        "Разговоры о важном" to "30.33", "Алгебра" to "30.33", "Биология" to "40.40", "История" to "30.28",
        "Физкультура" to "", "Русский язык" to "20.63", "Алгебра" to "30.33", "Физика" to ""
    ),
    Calendar.TUESDAY to listOf(
        null, "Геометрия" to "30.33", "Информатика" to "40.11 / 30.16", "Физика" to "40.34",
        "Геометрия" to "30.33", "Литература" to "20.63", "Английский язык" to "30.41 / 30.40", "Английский язык" to "40.30"
    ),
    Calendar.WEDNESDAY to listOf(
        "Русский язык / литература" to "", "Физкультура" to "", "Физика" to "40.34", "Русский язык" to "20.63",
        "Алгебра" to "30.33", "Геометрия" to "30.33", "История" to "30.28", "География" to "40.35"
    ),
    Calendar.THURSDAY to listOf(
        null, "Английский язык" to "", "Русский язык" to "20.63", "Физика" to "40.34",
        "ВиС" to "30.33", "Литература" to "20.63", "Информатика" to "40.11 / 30.16", "Математика" to "30.33"
    ),
    Calendar.FRIDAY to listOf(
        "Россия — мои горизонты" to "30.33", "Труд" to "20.65 / 20.64", "Алгебра" to "30.33", "История" to "30.28",
        "Русский язык" to "20.63", "ИЗО / музыка" to "", "Английский язык" to "30.41 / 30.40", "География" to "40.35"
    )
)

// Внеурочка: день недели to номер урока
private val EXTRA = setOf(Calendar.MONDAY to 8, Calendar.TUESDAY to 8, Calendar.WEDNESDAY to 1, Calendar.THURSDAY to 8)

private val WHEN = arrayOf("", "в воскресенье", "в понедельник", "во вторник", "в среду", "в четверг", "в пятницу", "в субботу")

private class Lesson(val n: Int, val name: String, val room: String, val start: Int, val end: Int, val ex: Boolean)
private class Pick(val lesson: Lesson, val live: Boolean, val offset: Int, val after: List<Lesson>)

private fun lessonsOf(dow: Int): List<Lesson> =
    (WEEK[dow] ?: emptyList()).mapIndexedNotNull { i, l ->
        l?.let { Lesson(i + 1, it.first, it.second, BELLS[i].first, BELLS[i].second, (dow to (i + 1)) in EXTRA) }
    }

// Момент времени (мс): через offset дней, minute минут от полуночи
private fun timeAt(offset: Int, minute: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, offset)
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.MINUTE, minute)
}.timeInMillis

// Текущий или ближайший урок
private fun pick(): Pick? {
    val now = System.currentTimeMillis()
    for (off in 0..7) {
        val dow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, off) }.get(Calendar.DAY_OF_WEEK)
        val list = lessonsOf(dow)
        val i = list.indexOfFirst { timeAt(off, it.end) > now }
        if (i >= 0) return Pick(list[i], timeAt(off, list[i].start) <= now, off, list.drop(i + 1).take(3))
    }
    return null
}

private fun hhmm(min: Int) = "${min / 60}:${(min % 60).toString().padStart(2, '0')}"
private fun roomText(r: String) = if (r.isEmpty()) "каб. —" else "каб. $r"

private fun dayText(off: Int): String = when (off) {
    0 -> "Сегодня"
    1 -> "Завтра"
    else -> WHEN[Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, off) }.get(Calendar.DAY_OF_WEEK)]
        .replaceFirstChar { it.uppercase() }
}

private fun twoLines(title: String, sub: String): CharSequence {
    val s = SpannableString("$title\n$sub")
    s.setSpan(StyleSpan(Typeface.BOLD), 0, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return s
}

private fun draw(ctx: Context, mgr: AppWidgetManager, id: Int) {
    val v = RemoteViews(ctx.packageName, R.layout.widget)
    val p = pick()
    if (p == null) {
        v.setTextViewText(R.id.top, "Уроков нет")
        v.setViewVisibility(R.id.timer, View.GONE)
        v.setTextViewText(R.id.room, "")
    } else {
        val l = p.lesson
        val target = timeAt(p.offset, if (p.live) l.end else l.start)
        val pre = if (p.offset == 0) (if (p.live) "Идёт: " else "") else dayText(p.offset) + ": "
        v.setTextViewText(R.id.top, "$pre${l.n} урок · ${l.name}" + (if (l.ex) " · внеурочка" else ""))
        v.setChronometerCountDown(R.id.timer, true)
        v.setChronometer(R.id.timer, SystemClock.elapsedRealtime() + (target - System.currentTimeMillis()), null, true)
        v.setTextViewText(R.id.room, roomText(l.room))
        intArrayOf(R.id.a1, R.id.a2, R.id.a3).forEachIndexed { i, vid ->
            val x = p.after.getOrNull(i)
            if (x == null) {
                v.setViewVisibility(vid, View.GONE)
            } else {
                v.setViewVisibility(vid, View.VISIBLE)
                v.setTextViewText(vid, twoLines(x.name, "${hhmm(x.start)} · ${roomText(x.room)}"))
            }
        }
    }
    mgr.updateAppWidget(id, v)
}

// Следующее обновление: ровно когда урок начнётся/закончится, и в полночь (чтобы «Завтра» стало «Сегодня»)
private fun scheduleNext(ctx: Context) {
    val p = pick()
    val boundary = if (p == null) System.currentTimeMillis() + 3_600_000
    else timeAt(p.offset, if (p.live) p.lesson.end else p.lesson.start) + 1000
    val at = minOf(boundary, timeAt(1, 0) + 1000)
    val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val pi = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, ScheduleWidget::class.java).setAction(TICK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
}

fun updateAll(ctx: Context) {
    val mgr = AppWidgetManager.getInstance(ctx)
    for (id in mgr.getAppWidgetIds(ComponentName(ctx, ScheduleWidget::class.java))) draw(ctx, mgr, id)
    scheduleNext(ctx)
}

class ScheduleWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = updateAll(ctx)

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == TICK) updateAll(ctx)
    }
}

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "Расписание 7Т\n\nЧтобы добавить виджет: удерживай палец на главном экране → Виджеты → Расписание 7Т."
            textSize = 18f
            setPadding(48, 120, 48, 48)
        })
        updateAll(this)
    }
}
