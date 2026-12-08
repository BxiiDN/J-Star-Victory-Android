package id.jstars.port.game

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import id.jstars.port.nativebridge.PadBits
import kotlin.math.abs

/** Physical controllers (USB / Bluetooth): Android's standard gamepad keys and axes mapped to the PS3 pad. */
class ControllerInput {
    var buttons = 0; private set
    var lx = 128; var ly = 128; var rx = 128; var ry = 128; var l2 = 0; var r2 = 0
    var lastUse = 0L; private set
    var deviceName = ""; private set
    private var hatBits = 0
    private var keyBits = 0

    companion object {
        fun isController(dev: InputDevice?): Boolean {
            if (dev == null || dev.isVirtual) return false
            val s = dev.sources
            return (s and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                   (s and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        }

        val KEYMAP = mapOf(
            KeyEvent.KEYCODE_BUTTON_A to PadBits.CROSS, KeyEvent.KEYCODE_BUTTON_B to PadBits.CIRCLE,
            KeyEvent.KEYCODE_BUTTON_X to PadBits.SQUARE, KeyEvent.KEYCODE_BUTTON_Y to PadBits.TRIANGLE,
            KeyEvent.KEYCODE_BUTTON_L1 to PadBits.L1, KeyEvent.KEYCODE_BUTTON_R1 to PadBits.R1,
            KeyEvent.KEYCODE_BUTTON_L2 to PadBits.L2, KeyEvent.KEYCODE_BUTTON_R2 to PadBits.R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL to PadBits.L3, KeyEvent.KEYCODE_BUTTON_THUMBR to PadBits.R3,
            KeyEvent.KEYCODE_BUTTON_START to PadBits.START, KeyEvent.KEYCODE_BUTTON_SELECT to PadBits.SELECT,
            KeyEvent.KEYCODE_BACK to PadBits.SELECT,
            KeyEvent.KEYCODE_DPAD_UP to PadBits.UP, KeyEvent.KEYCODE_DPAD_DOWN to PadBits.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to PadBits.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to PadBits.RIGHT,
        )
    }

    /** true when the event was a controller key this class consumed. */
    fun key(e: KeyEvent): Boolean {
        if (!isController(e.device)) return false
        val bit = KEYMAP[e.keyCode] ?: return false
        keyBits = if (e.action == KeyEvent.ACTION_DOWN) keyBits or bit else keyBits and bit.inv()
        if (bit == PadBits.L2) l2 = if (e.action == KeyEvent.ACTION_DOWN) 255 else l2
        if (bit == PadBits.R2) r2 = if (e.action == KeyEvent.ACTION_DOWN) 255 else r2
        touch(e.device)
        buttons = keyBits or hatBits
        return true
    }

    private fun axis(e: MotionEvent, a: Int): Float {
        val r = e.device?.getMotionRange(a, e.source) ?: return e.getAxisValue(a)
        val v = e.getAxisValue(a)
        return if (abs(v) < r.flat.coerceAtLeast(0.08f)) 0f else v
    }

    private fun stick(v: Float) = (128 + v * 127).toInt().coerceIn(0, 255)

    fun motion(e: MotionEvent): Boolean {
        if (!isController(e.device) || e.action != MotionEvent.ACTION_MOVE) return false
        lx = stick(axis(e, MotionEvent.AXIS_X)); ly = stick(axis(e, MotionEvent.AXIS_Y))
        rx = stick(axis(e, MotionEvent.AXIS_Z)); ry = stick(axis(e, MotionEvent.AXIS_RZ))
        val lt = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rt = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        l2 = (lt * 255).toInt().coerceIn(0, 255); r2 = (rt * 255).toInt().coerceIn(0, 255)
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X); val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        hatBits = (if (hx < -0.5f) PadBits.LEFT else 0) or (if (hx > 0.5f) PadBits.RIGHT else 0) or
                  (if (hy < -0.5f) PadBits.UP else 0) or (if (hy > 0.5f) PadBits.DOWN else 0)
        // analog triggers also press L2/R2 past a third
        var b = keyBits or hatBits
        if (l2 > 85) b = b or PadBits.L2
        if (r2 > 85) b = b or PadBits.R2
        buttons = b
        touch(e.device)
        return true
    }

    private fun touch(dev: InputDevice?) { lastUse = System.currentTimeMillis(); deviceName = dev?.name ?: "" }

    fun reset() { buttons = 0; keyBits = 0; hatBits = 0; lx = 128; ly = 128; rx = 128; ry = 128; l2 = 0; r2 = 0 }
}
