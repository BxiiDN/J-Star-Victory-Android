package id.jstars.port.game

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import id.jstars.port.nativebridge.PadBits
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The on-screen controller. Multi-touch: each finger is tracked on its own; a finger that lands on a stick owns it until
 * it lifts, a finger on buttons presses whatever button it is over (sliding from one to the next works). In edit mode
 * the same view moves (drag), and the editor changes size, opacity and visibility of the selected control.
 */
class TouchOverlay(ctx: Context) : View(ctx) {
    var layout: ControlLayout = ControlLayout.arena()
        set(v) { field = v; selected = null; invalidate() }
    var editMode = false
        set(v) { field = v; selected = null; invalidate() }
    var onSelect: ((Ctl?) -> Unit)? = null
    /** buttons, lx, ly, rx, ry, l2, r2 (0..255, 128 centre) */
    var onState: ((Int, Int, Int, Int, Int, Int, Int) -> Unit)? = null
    var selected: Ctl? = null
        private set

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

    private val owner = HashMap<Int, Ctl>()           // pointer id -> stick/dpad it owns
    private val stickPos = HashMap<String, Pair<Float, Float>>()   // stick id -> knob offset (-1..1)
    private var lastButtons = 0

    private fun cx(c: Ctl) = c.x * width
    private fun cy(c: Ctl) = c.y * height
    private fun r(c: Ctl) = c.size * height / 2f

    private fun hit(c: Ctl, x: Float, y: Float): Boolean {
        if (!c.visible) return false
        val rr = r(c) * (if (c.type == "button") 1.08f else 1.0f)
        return if (c.round || c.type != "button") hypot(x - cx(c), y - cy(c)) <= rr
               else abs(x - cx(c)) <= rr * 1.3f && abs(y - cy(c)) <= rr * 0.8f
    }

    override fun onDraw(canvas: Canvas) {
        for (c in layout.ctls) {
            if (!c.visible && !editMode) continue
            val a = ((if (c.visible) c.opacity else 0.15f) * 255).toInt()
            val pressed = c.type == "button" && (lastButtons and c.bits) == c.bits && c.bits != 0
            fill.color = if (pressed) Color.argb(a, 232, 163, 61) else Color.argb(a / 2, 30, 34, 46)
            stroke.color = if (c === selected) Color.argb(255, 232, 163, 61) else Color.argb(a, 255, 255, 255)
            val x = cx(c); val y = cy(c); val rr = r(c)
            when (c.type) {
                "button" -> {
                    if (c.round) { canvas.drawCircle(x, y, rr, fill); canvas.drawCircle(x, y, rr, stroke) }
                    else { val rf = RectF(x - rr * 1.3f, y - rr * 0.8f, x + rr * 1.3f, y + rr * 0.8f)
                           canvas.drawRoundRect(rf, rr * 0.3f, rr * 0.3f, fill); canvas.drawRoundRect(rf, rr * 0.3f, rr * 0.3f, stroke) }
                    text.textSize = rr * (if (c.label.length > 3) 0.42f else 0.8f)
                    text.alpha = a
                    canvas.drawText(c.label, x, y + text.textSize * 0.35f, text)
                }
                "dpad" -> {
                    val w = rr * 0.38f
                    fill.color = Color.argb(a / 2, 30, 34, 46)
                    canvas.drawRoundRect(RectF(x - w, y - rr, x + w, y + rr), 8f, 8f, fill)
                    canvas.drawRoundRect(RectF(x - rr, y - w, x + rr, y + w), 8f, 8f, fill)
                    canvas.drawRoundRect(RectF(x - w, y - rr, x + w, y + rr), 8f, 8f, stroke)
                    canvas.drawRoundRect(RectF(x - rr, y - w, x + rr, y + w), 8f, 8f, stroke)
                    val on = Color.argb(a, 232, 163, 61); fill.color = on
                    if (lastButtons and PadBits.UP != 0) canvas.drawCircle(x, y - rr * 0.65f, w * 0.7f, fill)
                    if (lastButtons and PadBits.DOWN != 0) canvas.drawCircle(x, y + rr * 0.65f, w * 0.7f, fill)
                    if (lastButtons and PadBits.LEFT != 0) canvas.drawCircle(x - rr * 0.65f, y, w * 0.7f, fill)
                    if (lastButtons and PadBits.RIGHT != 0) canvas.drawCircle(x + rr * 0.65f, y, w * 0.7f, fill)
                }
                else -> {
                    canvas.drawCircle(x, y, rr, fill); canvas.drawCircle(x, y, rr, stroke)
                    val (kx, ky) = stickPos[c.id] ?: (0f to 0f)
                    fill.color = Color.argb(a, 200, 200, 210)
                    canvas.drawCircle(x + kx * rr * 0.6f, y + ky * rr * 0.6f, rr * 0.4f, fill)
                }
            }
            if (editMode && c === selected) { text.textSize = 26f; text.alpha = 255; canvas.drawText(c.id, x, y - rr - 10f, text) }
        }
    }

    private var dragDx = 0f; private var dragDy = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editMode) return editTouch(e)
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = e.getX(idx); val y = e.getY(idx)
                layout.ctls.firstOrNull { it.type != "button" && hit(it, x, y) }?.let { owner[e.getPointerId(idx)] = it }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                owner.remove(e.getPointerId(idx))?.let { if (it.type != "dpad") stickPos.remove(it.id) }
            }
            MotionEvent.ACTION_CANCEL -> { owner.clear(); stickPos.clear() }
        }
        var buttons = 0; var l2 = 0; var r2 = 0
        var lx = 128; var ly = 128; var rx = 128; var ry = 128
        val ended = if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_POINTER_UP) idx else -1
        for (i in 0 until e.pointerCount) {
            if (i == ended || e.actionMasked == MotionEvent.ACTION_CANCEL) continue
            val x = e.getX(i); val y = e.getY(i)
            val own = owner[e.getPointerId(i)]
            if (own != null) {
                val dx = (x - cx(own)) / r(own); val dy = (y - cy(own)) / r(own)
                val m = hypot(dx, dy); val k = if (m > 1f) 1f / m else 1f
                val nx = dx * k; val ny = dy * k
                when (own.type) {
                    "dpad" -> if (m > 0.25f) {
                        val ang = Math.toDegrees(atan2(ny.toDouble(), nx.toDouble()))   // 0 = right, 90 = down
                        if (ang > -67.5 && ang < 67.5) buttons = buttons or PadBits.RIGHT
                        if (ang > 22.5 && ang < 157.5) buttons = buttons or PadBits.DOWN
                        if (ang > 112.5 || ang < -112.5) buttons = buttons or PadBits.LEFT
                        if (ang > -157.5 && ang < -22.5) buttons = buttons or PadBits.UP
                    }
                    "lstick" -> { lx = (128 + nx * 127).toInt().coerceIn(0, 255); ly = (128 + ny * 127).toInt().coerceIn(0, 255); stickPos[own.id] = nx to ny }
                    "rstick" -> { rx = (128 + nx * 127).toInt().coerceIn(0, 255); ry = (128 + ny * 127).toInt().coerceIn(0, 255); stickPos[own.id] = nx to ny }
                }
                continue
            }
            for (c in layout.ctls) if (c.type == "button" && hit(c, x, y)) {
                buttons = buttons or c.bits
                if (c.analog == "l2") l2 = 255
                if (c.analog == "r2") r2 = 255
            }
        }
        if (buttons and lastButtons.inv() != 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        lastButtons = buttons
        onState?.invoke(buttons, lx, ly, rx, ry, l2, r2)
        invalidate()
        return true
    }

    private fun editTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitCtl = layout.ctls.lastOrNull { hypot(e.x - cx(it), e.y - cy(it)) <= r(it) * 1.2f }
                selected = hitCtl
                onSelect?.invoke(hitCtl)
                hitCtl?.let { dragDx = cx(it) - e.x; dragDy = cy(it) - e.y }
            }
            MotionEvent.ACTION_MOVE -> selected?.let {
                it.x = ((e.x + dragDx) / width).coerceIn(0.02f, 0.98f)
                it.y = ((e.y + dragDy) / height).coerceIn(0.02f, 0.98f)
            }
        }
        invalidate()
        return true
    }

    fun release() { owner.clear(); stickPos.clear(); lastButtons = 0; onState?.invoke(0, 128, 128, 128, 128, 0, 0); invalidate() }

    init { isHapticFeedbackEnabled = true }
}
