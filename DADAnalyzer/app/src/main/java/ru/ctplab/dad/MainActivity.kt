package ru.ctplab.dad

import android.app.Activity
import android.os.Bundle
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.*
import android.text.InputType
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

private const val BG = 0xFF171B20.toInt()
private const val PANEL = 0xFF222830.toInt()
private const val FIELD = 0xFF2B333D.toInt()
private const val TXT = 0xFFEAF0F5.toInt()
private const val MUTED = 0xFF9EABB8.toInt()
private const val TEAL = 0xFF35D0C2.toInt()
private const val ORANGE = 0xFFFFB45C.toInt()
data class Point(val pressure: Double, val voltage: Double)
data class Fit(val k: Double, val b: Double, val r2: Double, val maxError: Double, val span: Double, val minP: Double, val maxP: Double)

class MainActivity : Activity() {
    private val points = mutableListOf<Point>()
    private lateinit var root: LinearLayout
    private lateinit var pressure: EditText
    private lateinit var voltage: EditText
    private lateinit var atmosphere: EditText
    private lateinit var mode: Spinner
    private lateinit var pressureUnit: Spinner
    private lateinit var queryVoltage: EditText
    private lateinit var minThreshold: EditText
    private lateinit var maxThreshold: EditText
    private lateinit var results: TextView
    private lateinit var table: LinearLayout
    private lateinit var graph: FitGraph

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        load()
        val scroll = ScrollView(this).apply { setBackgroundColor(BG) }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(28)) }
        scroll.addView(root)
        setContentView(scroll)
        buildUi()
        refresh()
    }

    private fun buildUi() {
        root.addView(label("ДАД  /  АНАЛИЗАТОР", 13, TEAL, true))
        root.addView(label("Характеристика датчика", 25, TXT, true))
        root.addView(label("Ручной ввод измерений", 13, MUTED))
        gap(18)
        section("1. ПАРАМЕТРЫ ИЗМЕРЕНИЯ")
        mode = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Абсолютное давление", "Разрежение (вакуумметр)", "Избыточное давление (манометр)"))
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.addView(mode, lp())
        pressureUnit = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("кПа", "мм рт. ст.", "bar"))
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.addView(label("Единицы показания вакуумметра / манометра", 12, MUTED))
        root.addView(pressureUnit, lp())
        atmosphere = field("Атмосферное давление, кПа", "101.325")
        root.addView(atmosphere, lp())
        root.addView(label("Атмосферное давление вводится в кПа. Показания прибора автоматически переводятся из выбранных единиц в кПа.", 12, MUTED))
        gap(14)
        section("2. НОВАЯ ТОЧКА ИЗМЕРЕНИЯ")
        pressure = field("Показание прибора, выбранные единицы", "")
        voltage = field("Выходное напряжение ДАД, В", "")
        root.addView(pressure, lp()); root.addView(voltage, lp())
        root.addView(button("＋  ДОБАВИТЬ ИЗМЕРЕНИЕ") { addPoint() }, lp())
        gap(16)
        section("3. РАСЧЁТ ХАРАКТЕРИСТИКИ")
        results = label("Добавь минимум две точки с разными напряжениями.", 14, TXT)
        val card = LinearLayout(this).apply { setPadding(dp(14), dp(12), dp(14), dp(12)); setBackgroundColor(PANEL) }
        card.addView(results); root.addView(card, lp())
        graph = FitGraph(this)
        root.addView(graph, LinearLayout.LayoutParams(-1, dp(230)))
        gap(12)
        section("4. ДИАПАЗОН КВАНТОВАНИЯ J7ESA")
        root.addView(label("Введи нижний и верхний пороги квантования в кПа абсолютного давления. По рассчитанной характеристике приложение покажет соответствующие напряжения ДАД.", 12, MUTED))
        minThreshold = field("Нижний порог квантования, кПа abs", "")
        maxThreshold = field("Верхний порог квантования, кПа abs", "")
        root.addView(minThreshold, lp()); root.addView(maxThreshold, lp())
        root.addView(button("РАССЧИТАТЬ ПОРОГИ КВАНТОВАНИЯ") { showJ7Range() }, lp())
        gap(16)
        section("5. РАСЧЁТ ДАВЛЕНИЯ ПО НАПРЯЖЕНИЮ")
        queryVoltage = field("Напряжение, В", "")
        root.addView(queryVoltage, lp())
        root.addView(button("РАССЧИТАТЬ ДАВЛЕНИЕ") { calculate() }, lp())
        gap(16)
        section("6. ТАБЛИЦА ИЗМЕРЕНИЙ")
        table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(table, lp())
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("ОЧИСТИТЬ") { points.clear(); save(); refresh() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        actions.addView(button("ДЕМО-ДАННЫЕ") { demo() }, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(actions, lp())
        gap(10)
        root.addView(label("Формулы: вакуумметр — Pабс = Pатм − Pвак; манометр — Pабс = Pатм + Pизб. Атмосферное давление вводится в кПа. Демо-точки условные. Данные сохраняются на телефоне.", 12, MUTED))
    }

    private fun addPoint() {
        val rawP = num(pressure.text.toString())
        val v = num(voltage.text.toString())
        val atm = num(atmosphere.text.toString()) ?: 101.325
        if (rawP == null || v == null) { toast("Введи давление и напряжение"); return }
        if (rawP < 0 || v < 0 || v > 5.5) { toast("Проверь введённые значения"); return }
        if (mode.selectedItemPosition != 0 && atm <= 0) { toast("Укажи атмосферное давление"); return }
        val readingKpa = when (pressureUnit.selectedItemPosition) {
            1 -> rawP * 0.133322368
            2 -> rawP * 100.0
            else -> rawP
        }
        val pAbs = when (mode.selectedItemPosition) { 1 -> atm - readingKpa; 2 -> atm + readingKpa; else -> readingKpa }
        if (pAbs < 0) { toast("Абсолютное давление не может быть отрицательным"); return }
        points.add(Point(pAbs, v))
        points.sortBy { it.voltage }
        pressure.text.clear(); voltage.text.clear()
        save(); refresh()
        toast("Добавлено: %.3f кПа abs".format(pAbs))
    }

    private fun regression(): Fit? {
        if (points.size < 2) return null
        val mv = points.map { it.voltage }.average()
        val mp = points.map { it.pressure }.average()
        val sxx = points.sumOf { (it.voltage - mv).pow(2) }
        if (sxx < 1e-12) return null
        val k = points.sumOf { (it.voltage - mv) * (it.pressure - mp) } / sxx
        val b = mp - k * mv
        val total = points.sumOf { (it.pressure - mp).pow(2) }
        val error = points.sumOf { (it.pressure - (k * it.voltage + b)).pow(2) }
        val r2 = if (total < 1e-12) 1.0 else 1.0 - error / total
        val minP = points.minOf { it.pressure }; val maxP = points.maxOf { it.pressure }
        val span = maxP - minP
        val maxError = points.maxOf { abs(it.pressure - (k * it.voltage + b)) }
        return Fit(k, b, r2, maxError, span, minP, maxP)
    }

    private fun refresh() {
        val f = regression()
        results.text = if (f == null) {
            if (points.size < 2) "Точек: " + points.size + ". Добавь минимум две точки с разными напряжениями."
            else "Напряжения во всех точках одинаковые — расчёт невозможен."
        } else {
            "Модель: P = K × U + B\n\n" +
            "K = %.5f кПа/В\n".format(f.k) +
            "B = %.5f кПа\n".format(f.b) +
            "Offset = %.5f В\n".format(if (abs(f.k) > 1e-12) -f.b / f.k else 0.0) +
            "R² = %.6f\n".format(f.r2) +
            "Макс. отклонение = %.3f кПа\n".format(f.maxError) +
            "Нелинейность = %.2f %% диапазона\n".format(if (f.span > 0) f.maxError / f.span * 100 else 0.0) +
            "Диапазон = %.2f–%.2f кПа abs\n".format(f.minP, f.maxP) +
            "Точек: " + points.size
        }
        graph.setData(points.toList(), f)
        table.removeAllViews()
        if (points.isEmpty()) table.addView(label("Пока нет измерений.", 13, MUTED))
        points.forEachIndexed { index, p ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(6), dp(8)); setBackgroundColor(if (index % 2 == 0) PANEL else BG) }
            val t = TextView(this).apply { text = "%02d   %.3f кПа abs     %.4f В".format(index + 1, p.pressure, p.voltage); textSize = 13f; setTextColor(TXT) }
            row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            val del = TextView(this).apply { text = "✕"; textSize = 18f; setTextColor(ORANGE); setPadding(dp(12), dp(4), dp(8), dp(4)); setOnClickListener { points.removeAt(index); save(); refresh() } }
            row.addView(del); table.addView(row)
        }
    }

    private fun showJ7Range() {
        val f = regression() ?: run { toast("Сначала добавь минимум две точки"); return }
        val min = num(minThreshold.text.toString())
        val max = num(maxThreshold.text.toString())
        if (min == null || max == null || min < 0 || max <= min) {
            toast("Укажи корректный диапазон: максимум должен быть больше минимума")
            return
        }
        if (abs(f.k) < 1e-12) { toast("Наклон характеристики равен нулю"); return }
        val minVoltage = (min - f.b) / f.k
        val maxVoltage = (max - f.b) / f.k
        val warning = if (min < f.minP || max > f.maxP)
            "\n\nВНИМАНИЕ: часть диапазона выходит за пределы фактических измерений %.2f–%.2f кПа abs.".format(f.minP, f.maxP)
        else ""
        android.app.AlertDialog.Builder(this).setTitle("Пороги квантования J7ESA")
            .setMessage("Нижний порог: %.3f кПа abs\nСоответствующее напряжение: %.4f В\n\nВерхний порог: %.3f кПа abs\nСоответствующее напряжение: %.4f В\n\nДиапазон квантования: %.3f кПа".format(min, minVoltage, max, maxVoltage, max - min) + warning)
            .setPositiveButton("ОК", null).show()
    }

    private fun calculate() {
        val f = regression() ?: run { toast("Сначала добавь минимум две точки"); return }
        val v = num(queryVoltage.text.toString()) ?: run { toast("Введи напряжение"); return }
        val p = f.k * v + f.b
        android.app.AlertDialog.Builder(this).setTitle("Расчётное абсолютное давление")
            .setMessage("При напряжении %.4f В:\n\nP = %.4f кПа abs".format(v, p))
            .setPositiveButton("ОК", null).show()
    }

    private fun demo() {
        points.clear()
        listOf(Point(40.0, 1.20), Point(50.0, 1.62), Point(60.0, 2.04), Point(70.0, 2.46), Point(80.0, 2.88), Point(90.0, 3.30)).forEach { points.add(it) }
        mode.setSelection(0); save(); refresh()
    }
    private fun save() {
        val a = JSONArray()
        points.forEach { a.put(JSONObject().put("p", it.pressure).put("v", it.voltage)) }
        getSharedPreferences("dad", MODE_PRIVATE).edit().putString("points", a.toString()).apply()
    }
    private fun load() {
        try {
            val a = JSONArray(getSharedPreferences("dad", MODE_PRIVATE).getString("points", "[]"))
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); points.add(Point(o.getDouble("p"), o.getDouble("v"))) }
        } catch (_: Exception) { points.clear() }
    }
    private fun field(h: String, v: String) = EditText(this).apply {
        hint = h; setHintTextColor(MUTED); setTextColor(TXT); textSize = 15f
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        setSingleLine(true); setPadding(dp(12), dp(8), dp(12), dp(8)); setBackgroundColor(FIELD)
        if (v.isNotEmpty()) setText(v)
        layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(8) }
    }
    private fun button(s: String, action: () -> Unit) = Button(this).apply { text = s; setTextColor(BG); textSize = 12f; isAllCaps = false; setBackgroundColor(TEAL); setOnClickListener { action() } }
    private fun label(s: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply { text = s; textSize = size.toFloat(); setTextColor(color); if (bold) setTypeface(null, 1); setPadding(0, dp(3), 0, dp(3)) }
    private fun section(s: String) { root.addView(label(s, 12, TEAL, true)); gap(8) }
    private fun gap(h: Int) { root.addView(View(this), LinearLayout.LayoutParams(1, dp(h))) }
    private fun lp() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun num(s: String) = s.trim().replace(',', '.').toDoubleOrNull()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

class FitGraph(context: android.content.Context) : View(context) {
    private var data: List<Point> = emptyList()
    private var fit: Fit? = null
    private val grid = Paint(1).apply { color = 0xFF3B4652.toInt(); strokeWidth = 1f }
    private val axis = Paint(1).apply { color = MUTED; strokeWidth = 2f }
    private val line = Paint(1).apply { color = TEAL; strokeWidth = 4f; style = Paint.Style.STROKE }
    private val dot = Paint(1).apply { color = ORANGE; style = Paint.Style.FILL }
    private val txt = Paint(1).apply { color = MUTED; textSize = 11f }
    fun setData(p: List<Point>, f: Fit?) { data = p; fit = f; invalidate() }
    override fun onDraw(c: Canvas) {
        super.onDraw(c); c.drawColor(PANEL)
        if (data.isEmpty()) { c.drawText("График появится после ввода точек", 18f, height / 2f, txt); return }
        val l = 58f; val r = width - 18f; val t = 24f; val btm = height - 42f
        val minX = data.minOf { it.voltage }; val maxX = data.maxOf { it.voltage }
        val minY = data.minOf { it.pressure }; val maxY = data.maxOf { it.pressure }
        val dx = (maxX - minX).takeIf { it > 1e-9 } ?: 1.0
        val dy = (maxY - minY).takeIf { it > 1e-9 } ?: 1.0
        fun x(v: Double) = l + ((v - minX) / dx).toFloat() * (r - l)
        fun y(p: Double) = btm - ((p - minY) / dy).toFloat() * (btm - t)
        for (i in 0..4) {
            val yy = t + (btm - t) * i / 4f; val xx = l + (r - l) * i / 4f
            c.drawLine(l, yy, r, yy, grid); c.drawLine(xx, t, xx, btm, grid)
        }
        c.drawLine(l, t, l, btm, axis); c.drawLine(l, btm, r, btm, axis)
        c.drawText("P, кПа abs", 8f, 15f, txt); c.drawText("U, В", r - 25f, height - 10f, txt)
        c.drawText("%.2f".format(maxY), 5f, t + 4f, txt); c.drawText("%.2f".format(minY), 5f, btm, txt)
        c.drawText("%.2f".format(minX), l, btm + 20f, txt); c.drawText("%.2f".format(maxX), r - 35f, btm + 20f, txt)
        fit?.let { f ->
            val path = Path()
            path.moveTo(x(minX), y(f.k * minX + f.b))
            path.lineTo(x(maxX), y(f.k * maxX + f.b))
            c.drawPath(path, line)
        }
        data.forEach { c.drawCircle(x(it.voltage), y(it.pressure), 5.5f, dot) }
    }
}
