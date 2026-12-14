package com.example.schedule7t

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import java.io.File
import java.io.FileOutputStream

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

// 10 цветов оформления
private val COLORS = intArrayOf(
    0xFFB83A3A.toInt(), 0xFFD2691E.toInt(), 0xFFE0A030.toInt(), 0xFFD8C21A.toInt(), 0xFF7CB342.toInt(),
    0xFF2E9E5B.toInt(), 0xFF139C94.toInt(), 0xFF3A57C4.toInt(), 0xFF7B3FA8.toInt(), 0xFFC2307A.toInt()
)

// Фон виджета: 0 стекло, 1 тёмная, 2 цвет, 3 своё фото. Закругление и цвет берутся из настроек
private fun bgBitmap(ctx: Context, sp: SharedPreferences): Bitmap {
    val w = 640f
    val h = 320f
    val bmp = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val r = sp.getInt("radius", 15) * 2f
    val rect = RectF(0f, 0f, w, h)
    c.clipPath(Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) })
    val col = COLORS[sp.getInt("color", 7)]
    val theme = sp.getInt("theme", 0)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    when (theme) {
        0 -> {
            p.shader = LinearGradient(0f, 0f, w, h, (col and 0xFFFFFF) or 0xAA000000.toInt(), 0x33FFFFFF, Shader.TileMode.CLAMP)
            c.drawRect(rect, p)
        }
        1 -> c.drawColor(0xF2101018.toInt())
        2 -> c.drawColor(col)
        else -> {
            val f = File(ctx.filesDir, "bg.png")
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { c.drawBitmap(it, 0f, 0f, null) } else c.drawColor(col)
            c.drawColor(0x66000000)
        }
    }
    if (theme == 0) {
        val st = Paint(Paint.ANTI_ALIAS_FLAG)
        st.style = Paint.Style.STROKE
        st.strokeWidth = 4f
        st.color = 0x99FFFFFF.toInt()
        c.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), r, r, st)
    }
    return bmp
}

private fun draw(ctx: Context, mgr: AppWidgetManager, id: Int) {
    val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    val sc = (70 + sp.getInt("scale", 30)) / 100f
    val v = RemoteViews(ctx.packageName, R.layout.widget)
    v.setImageViewBitmap(R.id.bg, bgBitmap(ctx, sp))
    fun size(vid: Int, base: Float) = v.setTextViewTextSize(vid, TypedValue.COMPLEX_UNIT_SP, base * sc)
    size(R.id.top, 11f); size(R.id.timer, 30f); size(R.id.room, 16f); size(R.id.cap, 11f); size(R.id.sticker, 28f)
    size(R.id.a1, 12f); size(R.id.a2, 12f); size(R.id.a3, 12f)
    v.setTextViewText(R.id.sticker, sp.getString("sticker", ""))
    v.setTextViewText(R.id.cap, sp.getString("cap", ""))
    v.setViewVisibility(R.id.panel, if (sp.getBoolean("panel", true)) View.VISIBLE else View.GONE)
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

// Экран настроек: оформление, цвет, закругление, размер текста, подпись, стикер, своё фото
class MainActivity : Activity() {
    private lateinit var sp: SharedPreferences

    private fun save(f: SharedPreferences.Editor.() -> Unit) {
        val e = sp.edit()
        f(e)
        e.apply()
        updateAll(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sp = getSharedPreferences("cfg", MODE_PRIVATE)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(40, 60, 40, 60)
        fun label(t: String) {
            val tv = TextView(this)
            tv.text = t
            tv.textSize = 16f
            tv.setPadding(0, 30, 0, 8)
            root.addView(tv)
        }
        fun seek(key: String, max: Int, def: Int) {
            val sb = SeekBar(this)
            sb.max = max
            sb.progress = sp.getInt(key, def)
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) save { putInt(key, p) } }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            root.addView(sb)
        }
        fun field(key: String, hint: String) {
            val et = EditText(this)
            et.hint = hint
            et.setText(sp.getString(key, ""))
            et.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { save { putString(key, s.toString()) } }
                override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
                override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            })
            root.addView(et)
        }

        label("Оформление")
        val rg = RadioGroup(this)
        listOf("Стекло", "Тёмная", "Цвет", "Своё фото").forEachIndexed { i, n ->
            val rb = RadioButton(this)
            rb.text = n
            rb.id = 100 + i
            rg.addView(rb)
        }
        rg.check(100 + sp.getInt("theme", 0))
        rg.setOnCheckedChangeListener { _, cid -> save { putInt("theme", cid - 100) } }
        root.addView(rg)

        label("Цвет (для «Стекло» и «Цвет»)")
        val row = LinearLayout(this)
        COLORS.forEachIndexed { i, c ->
            val sw = TextView(this)
            sw.setBackgroundColor(c)
            sw.layoutParams = LinearLayout.LayoutParams(0, 90, 1f).apply { setMargins(3, 3, 3, 3) }
            sw.setOnClickListener { save { putInt("color", i) } }
            row.addView(sw)
        }
        root.addView(row)

        label("Закругление углов")
        seek("radius", 50, 15)
        label("Размер текста")
        seek("scale", 80, 30)

        val sw = Switch(this)
        sw.text = "Показывать блок «Дальше»"
        sw.isChecked = sp.getBoolean("panel", true)
        sw.setOnCheckedChangeListener { _, on -> save { putBoolean("panel", on) } }
        root.addView(sw)

        label("Подпись на виджете")
        field("cap", "Например: 7Т, держись!")
        label("Стикер (эмодзи)")
        field("sticker", "Например: 🔥")

        label("Фон")
        val btn = Button(this)
        btn.text = "Выбрать своё фото"
        btn.setOnClickListener { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 1) }
        root.addView(btn)

        val hint = TextView(this)
        hint.text = "\nВиджет добавляется так: удерживай главный экран → Виджеты → Расписание 7Т."
        root.addView(hint)

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
        updateAll(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 1 || resultCode != RESULT_OK) return
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        o.inJustDecodeBounds = false
        o.inSampleSize = maxOf(1, minOf(o.outWidth / 1280, o.outHeight / 640))
        val src = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return
        val out = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
        val k = maxOf(640f / src.width, 320f / src.height)
        val m = Matrix()
        m.postScale(k, k)
        m.postTranslate((640 - src.width * k) / 2, (320 - src.height * k) / 2)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        FileOutputStream(File(filesDir, "bg.png")).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        save { putInt("theme", 3) }
    }
}
