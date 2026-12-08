package id.jstars.port.game

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import id.jstars.port.nativebridge.GameBridge
import id.jstars.port.nativebridge.JsxNative
import id.jstars.port.nativebridge.Status
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer

/**
 * The game process. Hosts the Surface, the touch overlay and controller input, and runs the game module (native
 * ARM64 code built from the player's EBOOT) on its own thread through libjsxhost. When the module returns, the
 * process ends.
 */
class GameActivity : Activity(), SurfaceHolder.Callback, GameBridge {
    private lateinit var spec: JSONObject
    private lateinit var overlay: TouchOverlay
    private lateinit var perf: TextView
    private lateinit var tree: Uri
    private val docIds = HashMap<String, String>()
    private val pad = ControllerInput()
    private var touch = IntArray(7).also { it[1] = 128; it[2] = 128; it[3] = 128; it[4] = 128 }
    private val ui = Handler(Looper.getMainLooper())
    private var started = false
    private var touchAuto = true

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        spec = JSONObject(File(intent.getStringExtra("spec")!!).readText())
        tree = Uri.parse(spec.getString("tree"))
        File(spec.getString("inventory")).forEachLine { l ->
            val p = l.split('\t'); if (p.size >= 4 && p[2] == "0") docIds[p[0]] = p[3]
        }
        touchAuto = spec.optBoolean("touch_auto", true)
        val root = FrameLayout(this)
        val sv = SurfaceView(this)
        sv.holder.addCallback(this)
        root.addView(sv, FrameLayout.LayoutParams(-1, -1))
        overlay = TouchOverlay(this)
        var layout = id.jstars.port.game.ControlLayout.fromJson(JSONObject(spec.getString("layout")))
        if (spec.optBoolean("left_handed")) layout = layout.mirrored()
        overlay.layout = layout
        overlay.onState = { bt, lx, ly, rx, ry, l2, r2 -> touch = intArrayOf(bt, lx, ly, rx, ry, l2, r2); pushPad(fromTouch = true) }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        perf = TextView(this).apply {
            setTextColor(Color.WHITE); setBackgroundColor(0x80000000.toInt()); textSize = 12f; setPadding(12, 6, 12, 6)
            typeface = Typeface.MONOSPACE; visibility = if (spec.optBoolean("perf_overlay")) View.VISIBLE else View.GONE
        }
        root.addView(perf, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        val menu = Button(this).apply { text = "☰"; alpha = 0.5f; setOnClickListener { quickMenu() } }
        root.addView(menu, FrameLayout.LayoutParams(120, 120, Gravity.TOP or Gravity.END))
        setContentView(root)
        immersive()
        (getSystemService(INPUT_SERVICE) as InputManager).registerInputDeviceListener(object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) = updateOverlayVisibility()
            override fun onInputDeviceRemoved(id: Int) { pad.reset(); pushPad(false); updateOverlayVisibility() }
            override fun onInputDeviceChanged(id: Int) = updateOverlayVisibility()
        }, ui)
        updateOverlayVisibility()
        ui.post(statsTick)
    }

    private fun immersive() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun anyController() = InputDevice.getDeviceIds().any { ControllerInput.isController(InputDevice.getDevice(it)) }

    /** Automatic switching: with a controller connected and in use, the touch overlay hides; touching the screen
     *  brings it back. */
    private fun updateOverlayVisibility() {
        val ctrl = anyController() && touchAuto && System.currentTimeMillis() - pad.lastUse < 15000
        overlay.visibility = if (ctrl) View.INVISIBLE else View.VISIBLE
    }

    private fun pushPad(fromTouch: Boolean) {
        if (fromTouch && overlay.visibility != View.VISIBLE) { overlay.visibility = View.VISIBLE }
        val t = touch
        val useCtl = pad.lastUse > 0 && anyController()
        val b = t[0] or (if (useCtl) pad.buttons else 0)
        fun pick(a: Int, c: Int) = if (useCtl && kotlin.math.abs(c - 128) > kotlin.math.abs(a - 128)) c else a
        JsxNative.nativePad(0, 1, b, pick(t[1], pad.lx), pick(t[2], pad.ly), pick(t[3], pad.rx), pick(t[4], pad.ry),
                            maxOf(t[5], if (useCtl) pad.l2 else 0), maxOf(t[6], if (useCtl) pad.r2 else 0),
                            if (useCtl && t[0] == 0) 2 else 1)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (pad.key(e)) { pushPad(false); updateOverlayVisibility(); return true }
        if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) { quickMenu(); return true }
        return super.dispatchKeyEvent(e)
    }

    override fun dispatchGenericMotionEvent(e: MotionEvent): Boolean {
        if (pad.motion(e)) { pushPad(false); updateOverlayVisibility(); return true }
        return super.dispatchGenericMotionEvent(e)
    }

    private val statsTick = object : Runnable {
        val v = DoubleArray(9)
        override fun run() {
            if (perf.visibility == View.VISIBLE) {
                JsxNative.nativeStats(v)
                perf.text = "%.0f FPS  %.1f ms  p99 %.1f ms\ndibuang %d  pipeline %d  draw %d".format(v[0], v[1], v[2], v[4].toLong(), v[5].toLong(), v[6].toLong())
            }
            ui.postDelayed(this, 500)
        }
    }

    /** The session's graphics settings (JsxGraphicsSettings order); changes apply live through nativeUpdateGfx. */
    private val gfx by lazy { spec.getJSONArray("gfx").let { a -> IntArray(a.length()) { a.getInt(it) } } }

    private fun quickMenu() {
        val caps = intArrayOf(0, 30, 60, 90, 120)
        val items = arrayOf("Lanjutkan", "Tampilkan/sembunyikan info performa", "Tampilkan/sembunyikan kontrol sentuh",
            "Batas FPS: ${if (gfx[1] == 0) "tanpa batas" else gfx[1]}", "Pembesaran: ${if (gfx[4] == 1) "nearest" else "linear"}",
            "FXAA: ${if (gfx[5] == 1) "aktif" else "mati"}", "Keluar dari game")
        AlertDialog.Builder(this).setTitle("Menu").setItems(items) { _, i ->
            when (i) {
                1 -> perf.visibility = if (perf.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                2 -> { touchAuto = false; overlay.visibility = if (overlay.visibility == View.VISIBLE) View.INVISIBLE else View.VISIBLE }
                3 -> { gfx[1] = caps[(caps.indexOf(gfx[1]) + 1).mod(caps.size)]; JsxNative.nativeUpdateGfx(gfx); quickMenu() }
                4 -> { gfx[4] = 1 - gfx[4]; JsxNative.nativeUpdateGfx(gfx); quickMenu() }
                5 -> { gfx[5] = 1 - gfx[5]; JsxNative.nativeUpdateGfx(gfx); quickMenu() }
                6 -> AlertDialog.Builder(this).setMessage("Keluar? Progres yang belum disimpan lewat menu save game akan hilang.")
                        .setPositiveButton("Keluar") { _, _ -> JsxNative.nativeRequestExit(); ui.postDelayed({ finishAndKill(0) }, 3000) }
                        .setNegativeButton("Batal", null).show()
            }
        }.show()
    }

    override fun surfaceCreated(h: SurfaceHolder) {}
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {
        JsxNative.nativeSurface(h.surface)
        if (!started) { started = true; startGame() }
    }
    override fun surfaceDestroyed(h: SurfaceHolder) = JsxNative.nativeSurface(null)

    override fun onPause() { super.onPause(); JsxNative.nativeSetPaused(true); overlay.release() }
    override fun onResume() { super.onResume(); JsxNative.nativeSetPaused(false); immersive() }

    private fun strings(a: JSONArray) = Array(a.length()) { a.getString(it) }

    private fun startGame() {
        val t = Thread(null, {
            val rc = try {
                JsxNative.nativeRun(spec.getString("module"), strings(spec.getJSONArray("argv")), strings(spec.getJSONArray("env")),
                    strings(spec.getJSONArray("paths")), spec.getJSONArray("gfx").let { a -> IntArray(a.length()) { a.getInt(it) } },
                    spec.optString("driver_dir"), spec.optString("driver_name"), applicationInfo.nativeLibraryDir,
                    spec.getString("tmp_dir"), spec.optString("driver_label", "system"), this)
            } catch (e: Throwable) { onStatus(Status.FATAL, e.toString()); 99 }
            File(spec.getString("exit_file")).writeText("$rc\n")
            ui.post { finishAndKill(rc) }
        }, "jsx-game", 64L shl 20)
        t.start()
    }

    private fun finishAndKill(rc: Int) {
        finish()
        ui.postDelayed({ Process.killProcess(Process.myPid()) }, 300)
    }

    // ---- GameBridge (called from game threads) ----
    override fun openRel(rel: String): Int {
        val id = docIds[rel] ?: docIds.entries.firstOrNull { it.key.equals(rel, true) }?.value ?: return -1
        return try {
            contentResolver.openFileDescriptor(DocumentsContract.buildDocumentUriUsingTree(tree, id), "r")?.detachFd() ?: -1
        } catch (e: Exception) { -1 }
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    override fun textMask(text: String, w: Int, h: Int, cellPx: Int, weight: Int, align: Int, valign: Int): ByteArray {
        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        synchronized(textPaint) {
            textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, weight.coerceIn(100, 900), false)
            // CreateFont's positive height is the cell height (ascent + descent)
            textPaint.textSize = 100f
            val fm = textPaint.fontMetrics
            textPaint.textSize = 100f * cellPx / (fm.descent - fm.ascent)
            val m = textPaint.fontMetrics
            val tw = textPaint.measureText(text)
            val x = when (align) { 1 -> (w - tw) / 2f; 2 -> w - tw; else -> 0f }
            val lineH = m.descent - m.ascent
            val top = when (valign) { 1 -> (h - lineH) / 2f; 2 -> h - lineH; else -> 0f }
            Canvas(bm).drawText(text, x, top - m.ascent, textPaint)
        }
        val buf = ByteBuffer.allocate(bm.rowBytes * h)
        bm.copyPixelsToBuffer(buf)
        bm.recycle()
        val out = ByteArray(w * h)
        val rb = buf.array(); val stride = rb.size / h
        for (y in 0 until h) System.arraycopy(rb, y * stride, out, y * w, w)
        return out
    }

    override fun onStatus(code: Int, message: String) {
        if (code >= Status.FATAL) ui.post {
            AlertDialog.Builder(this).setTitle("Game berhenti").setMessage(message)
                .setPositiveButton("Tutup") { _, _ -> finishAndKill(100) }.setCancelable(false).show()
        }
    }

    override fun rumble(port: Int, small: Int, large: Int) {
        val amp = maxOf(small, large)
        if (amp == 0) return
        val dev = InputDevice.getDeviceIds().map { InputDevice.getDevice(it) }.firstOrNull { ControllerInput.isController(it) }
        val vib: Vibrator? = dev?.vibratorManager?.defaultVibrator?.takeIf { it.hasVibrator() } ?: getSystemService(Vibrator::class.java)
        vib?.vibrate(VibrationEffect.createOneShot(60, amp.coerceIn(1, 255)))
    }
}
