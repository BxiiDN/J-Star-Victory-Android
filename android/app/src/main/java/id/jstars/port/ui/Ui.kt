package id.jstars.port.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

/** Small view builders: the launcher is built in code with framework widgets only. */
object Ui {
    const val ACCENT = 0xFFE8A33D.toInt()
    const val BG = 0xFF12151D.toInt()
    const val CARD = 0xFF1B1F2A.toInt()
    const val TEXT = 0xFFE9ECF2.toInt()
    const val DIM = 0xFF9AA3B5.toInt()
    const val OK = 0xFF5CC98A.toInt()
    const val WARN = 0xFFE8C33D.toInt()
    const val FAIL = 0xFFE85D5D.toInt()

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun col(c: Context, pad: Int = 16): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(c, pad), dp(c, pad), dp(c, pad), dp(c, pad))
    }
    fun row(c: Context): LinearLayout = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun card(c: Context): LinearLayout = col(c, 14).apply {
        background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(c, 10).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(c, 12) }
    }

    fun h1(c: Context, s: String) = TextView(c).apply { text = s; textSize = 24f; setTextColor(TEXT); typeface = Typeface.DEFAULT_BOLD; setPadding(0, 0, 0, dp(c, 8)) }
    fun h2(c: Context, s: String) = TextView(c).apply { text = s; textSize = 17f; setTextColor(ACCENT); typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(c, 4), 0, dp(c, 6)) }
    fun p(c: Context, s: CharSequence, color: Int = TEXT, size: Float = 14f) = TextView(c).apply { text = s; textSize = size; setTextColor(color); setPadding(0, dp(c, 2), 0, dp(c, 2)) }
    fun dim(c: Context, s: CharSequence) = p(c, s, DIM, 12.5f)

    fun btn(c: Context, s: String, primary: Boolean = false, on: (View) -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = if (primary) 18f else 14f
        setTextColor(if (primary) Color.BLACK else TEXT)
        background = GradientDrawable().apply { setColor(if (primary) ACCENT else 0xFF2A3040.toInt()); cornerRadius = dp(c, 8).toFloat() }
        setPadding(dp(c, 16), dp(c, if (primary) 14 else 8), dp(c, 16), dp(c, if (primary) 14 else 8))
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, dp(c, 4), dp(c, 8), dp(c, 4)) }
        setOnClickListener(on)
    }

    fun sw(c: Context, label: String, value: Boolean, hint: String? = null, on: (Boolean) -> Unit): View = col(c, 0).apply {
        addView(Switch(c).apply { text = label; isChecked = value; setTextColor(TEXT); textSize = 15f
            setPadding(0, dp(c, 6), 0, dp(c, 6)); setOnCheckedChangeListener { _, v -> on(v) } })
        if (hint != null) addView(dim(c, hint))
    }

    fun choice(c: Context, label: String, items: List<String>, sel: Int, hint: String? = null, on: (Int) -> Unit): View = col(c, 0).apply {
        val r = row(c)
        r.addView(p(c, label).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        r.addView(Spinner(c).apply {
            adapter = ArrayAdapter(c, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(sel.coerceIn(0, maxOf(0, items.size - 1)))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = on(pos)
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
        addView(r)
        if (hint != null) addView(dim(c, hint))
    }

    fun slider(c: Context, label: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, on: (Int) -> Unit): View = col(c, 0).apply {
        val t = p(c, "$label: ${fmt(value)}")
        addView(t)
        addView(SeekBar(c).apply {
            this.max = max - min; progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) { t.text = "$label: ${fmt(v + min)}"; if (u) on(v + min) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
    }

    /** A setting that exists in jsp-vs-ex but is not implemented on this path: shown, disabled, with the reason. */
    fun disabled(c: Context, label: String, why: String): View = col(c, 0).apply {
        alpha = 0.55f
        addView(Switch(c).apply { text = "$label (tidak tersedia)"; isEnabled = false; setTextColor(TEXT) })
        addView(dim(c, why))
    }

    fun level(c: Context, lvl: String, what: String, detail: String): View = row(c).apply {
        val color = when (lvl) { "OK" -> OK; "WARN" -> WARN; else -> FAIL }
        addView(TextView(c).apply { text = when (lvl) { "OK" -> "✓"; "WARN" -> "!"; else -> "✗" }; setTextColor(color); textSize = 16f
            typeface = Typeface.DEFAULT_BOLD; minWidth = dp(c, 24) })
        addView(p(c, "$what — $detail").apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
    }

    fun ViewGroup.add(vararg v: View): ViewGroup { v.forEach { addView(it) }; return this }
}
