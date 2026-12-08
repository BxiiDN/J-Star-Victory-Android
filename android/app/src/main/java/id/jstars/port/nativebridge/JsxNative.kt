package id.jstars.port.nativebridge

import android.view.Surface

/** libjsxhost.so (native/host): the game process host, the driver probe and the driver benchmark. */
object JsxNative {
    init { System.loadLibrary("jsxhost") }

    /** Runs a game module on the calling thread; returns its exit code. paths: shadow, disc, profile, cache, log,
     *  eboot, title id, driver trial marker. gfx: see JsxGraphicsSettings (vsync, fps_limit, frame_pacing, aspect,
     *  upscale_filter, post_aa, anisotropy, force_linear, pipeline_cache, show_overlay). */
    @JvmStatic external fun nativeRun(module: String, argv: Array<String>, env: Array<String>, paths: Array<String>,
                                      gfx: IntArray, driverDir: String, driverName: String, hookDir: String,
                                      tmpDir: String, driverLabel: String, callbacks: GameBridge): Int
    @JvmStatic external fun nativeSurface(surface: Surface?)
    @JvmStatic external fun nativeSetPaused(paused: Boolean)
    @JvmStatic external fun nativeRequestExit()
    @JvmStatic external fun nativePad(port: Int, connected: Int, buttons: Int, lx: Int, ly: Int, rx: Int, ry: Int,
                                      l2: Int, r2: Int, source: Int)
    /** [fps, avg ms, p99 ms, presented, dropped, pipelines, draws, gpu wait ms, last status] */
    @JvmStatic external fun nativeStats(out: DoubleArray)
    @JvmStatic external fun nativeUpdateGfx(gfx: IntArray)
    @JvmStatic external fun nativeVkProbe(driverDir: String, driverName: String, hookDir: String, tmpDir: String): String
    @JvmStatic external fun nativeBenchmark(driverDir: String, driverName: String, hookDir: String, tmpDir: String,
                                            frames: Int, iters: Int): String
}

/** Called by the native host from game threads. */
interface GameBridge {
    /** A read-only file descriptor for a path relative to the game folder, or -1. */
    fun openRel(rel: String): Int
    /** 8-bit coverage mask (w*h bytes) of `text` drawn with the platform sans-serif. */
    fun textMask(text: String, w: Int, h: Int, cellPx: Int, weight: Int, align: Int, valign: Int): ByteArray
    fun onStatus(code: Int, message: String)
    fun rumble(port: Int, small: Int, large: Int)
}

object PadBits {
    const val SELECT = 1 shl 0; const val L3 = 1 shl 1; const val R3 = 1 shl 2; const val START = 1 shl 3
    const val UP = 1 shl 4; const val RIGHT = 1 shl 5; const val DOWN = 1 shl 6; const val LEFT = 1 shl 7
    const val L2 = 1 shl 8; const val R2 = 1 shl 9; const val L1 = 1 shl 10; const val R1 = 1 shl 11
    const val TRIANGLE = 1 shl 12; const val CIRCLE = 1 shl 13; const val CROSS = 1 shl 14; const val SQUARE = 1 shl 15
    val byName = mapOf("SELECT" to SELECT, "L3" to L3, "R3" to R3, "START" to START, "UP" to UP, "RIGHT" to RIGHT,
        "DOWN" to DOWN, "LEFT" to LEFT, "L2" to L2, "R2" to R2, "L1" to L1, "R1" to R1, "TRIANGLE" to TRIANGLE,
        "CIRCLE" to CIRCLE, "CROSS" to CROSS, "SQUARE" to SQUARE)
}

object Status { const val BOOTING = 1; const val RENDERER_UP = 2; const val FIRST_FRAME = 3; const val FATAL = 100 }
