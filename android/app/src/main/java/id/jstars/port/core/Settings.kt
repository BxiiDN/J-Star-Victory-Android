package id.jstars.port.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Launcher settings. Graphics options either drive the Android Vulkan backend (JsxGraphicsSettings) or are jsp-vs-ex
 * game settings (play_settings.txt / environment, read by the port's own code). Options the Vulkan path does not
 * implement are listed in [unavailable] with the reason and are shown disabled.
 */
class Settings(ctx: Context) {
    val p: SharedPreferences = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var vsync by BoolPref("vsync", true)
    var fpsLimit by IntPref("fps_limit", 60)          // 0 = unlimited
    var framePacing by BoolPref("frame_pacing", true)
    var upscaleNearest by BoolPref("upscale_nearest", false)
    var fxaa by BoolPref("fxaa", true)
    var anisotropy by IntPref("anisotropy", 4)
    var forceLinear by BoolPref("force_linear", false)
    var pipelineCache by BoolPref("pipeline_cache", true)
    var perfOverlay by BoolPref("perf_overlay", false)
    // jsp-vs-ex game settings that work on the Vulkan path (read by the port's game-side code)
    // indexes into the value lists of jsp_settings.h (k_srange_v, k_mdetail_v, k_odist_v)
    var shadowRange by IntPref("SHADOW_RANGE_i", 0)
    var modelDetail by IntPref("MODEL_DETAIL_i", 0)
    var objectDistance by IntPref("OBJECT_DISTANCE_i", 1)
    var fpsCounter by BoolPref("FPS_COUNTER", false)
    var portMenu by BoolPref("JSP_PORT_MENU", true)
    var exLogo by BoolPref("JSP_EX_LOGO", true)

    var gameTree by StrPref("game_tree", "")
    var profile by StrPref("profile", "Utama")
    var driver by StrPref("driver", "")                 // "" = built-in (system) driver
    var layout by StrPref("layout", "arena")
    var leftHanded by BoolPref("left_handed", false)
    var touchAuto by BoolPref("touch_auto", true)       // hide the touch overlay while a controller is in use
    var lastPlayed by LongPref("last_played", 0L)
    var catalogUrl by StrPref("catalog_url", "")

    fun gfxArray(): IntArray = intArrayOf(if (vsync) 1 else 0, fpsLimit, if (framePacing) 1 else 0, 0,
        if (upscaleNearest) 1 else 0, if (fxaa) 1 else 0, anisotropy, if (forceLinear) 1 else 0,
        if (pipelineCache) 1 else 0, if (perfOverlay) 1 else 0)

    /** KEY=VALUE for the game process: jsp-vs-ex settings (jsp_settings.h keys) and port switches. */
    fun gameEnv(paths: AppPaths): Array<String> {
        val m = LinkedHashMap<String, String>()
        // the player's in-game changes (Port Settings page writes play_settings.txt) come first, the launcher's after
        if (paths.settingsFile.isFile) paths.settingsFile.readLines().forEach { l ->
            val t = l.trim()
            if (t.isEmpty() || t.startsWith("#") || t.startsWith(";")) return@forEach
            val eq = t.indexOf('=')
            if (eq > 0) m[t.substring(0, eq).trim()] = t.substring(eq + 1).trim()
        }
        m["SHADOW_RANGE"] = SHADOW_RANGE_V[shadowRange.coerceIn(SHADOW_RANGE_V.indices)]
        m["MODEL_DETAIL"] = MODEL_DETAIL_V[modelDetail.coerceIn(MODEL_DETAIL_V.indices)]
        m["OBJECT_DISTANCE"] = OBJECT_DISTANCE_V[objectDistance.coerceIn(OBJECT_DISTANCE_V.indices)]
        m["FPS_COUNTER"] = if (fpsCounter) "1" else "0"
        m["JSP_PORT_MENU"] = if (portMenu) "1" else "0"
        m["JSP_EX_LOGO"] = if (exLogo) "1" else "0"
        m["JSP_SETTINGS_FILE"] = paths.settingsFile.path
        m["JSP_MENU_LABEL_DIR"] = paths.portArt.path
        m["JSP_EX_LOGO_ART"] = java.io.File(paths.portArt, "ex_logo_A.rgba").path
        m["PS3_TITLE"] = "J-Stars Victory VS+"
        m["PS3_VERBOSE"] = "0"
        // Windows-only or D3D12-only keys have no effect here; they are not written (see unavailable)
        listOf("RES_SCALE", "SHADOW_SCALE", "UI_SCALE", "SHARPEN", "FX_FULL", "FULLSCREEN", "WINDOW_SIZE", "AA_MODE").forEach { m.remove(it) }
        return m.map { "${it.key}=${it.value}" }.toTypedArray()
    }

    companion object {
        // jsp_settings.h: values and the names the game's own settings page shows (translated)
        val SHADOW_RANGE_V = arrayOf("1", "2")
        val SHADOW_RANGE_N = arrayOf("Normal (asli game)", "Jauh (2×)")
        val MODEL_DETAIL_V = arrayOf("1", "2", "4")
        val MODEL_DETAIL_N = arrayOf("Normal (asli game)", "Tinggi (detail 2× lebih jauh)", "Ultra (detail 4× lebih jauh)")
        val OBJECT_DISTANCE_V = arrayOf("0.75", "1", "2", "0")
        val OBJECT_DISTANCE_N = arrayOf("Dekat", "Normal (asli game)", "Jauh (2×)", "Maks (tak pernah hilang)")
        /** Settings the Android Vulkan path does not implement: shown disabled with these reasons. */
        val unavailable = linkedMapOf(
            "Resolusi internal (RES_SCALE)" to "Belum diimplementasikan di backend Vulkan: game dirender di 1280×720 (resolusi asli PS3) lalu diskalakan ke layar. Penskalaan internal hanya ada di jalur D3D12 Windows jsp-vs-ex.",
            "Resolusi bayangan (SHADOW_SCALE)" to "Patch toolkit 2502 hanya ada di backend D3D12. Yang tersedia di Android: jarak bayangan (SHADOW_RANGE).",
            "Ukuran HUD pertarungan (UI_SCALE)" to "Hook g_rsx_ui_scale belum diterapkan di backend Vulkan.",
            "Penajaman (SHARPEN)" to "Pass penajaman hanya ada di backend D3D12.",
            "Efek ukuran penuh (FX_FULL)" to "Patch toolkit 2512 hanya ada di backend D3D12.",
            "AA dalam frame (AA_MODE: SMAA, FXAA kuat)" to "Jalur AA D3D12 tidak tersedia; di Android ada FXAA pada pass akhir (opsi FXAA).",
            "Rasio 16:10 penuh / regangkan" to "Sengaja tidak ada: gambar 16:9 tidak pernah diregangkan; layar 16:10 mendapat bilah atas/bawah.",
            "Save state" to "Tidak ada: penyimpanan memakai sistem save game itu sendiri.",
        )
    }

    private inner class BoolPref(val k: String, val d: Boolean) {
        operator fun getValue(t: Any?, pr: Any?) = p.getBoolean(k, d)
        operator fun setValue(t: Any?, pr: Any?, v: Boolean) = p.edit().putBoolean(k, v).apply()
    }
    private inner class IntPref(val k: String, val d: Int) {
        operator fun getValue(t: Any?, pr: Any?) = p.getInt(k, d)
        operator fun setValue(t: Any?, pr: Any?, v: Int) = p.edit().putInt(k, v).apply()
    }
    private inner class LongPref(val k: String, val d: Long) {
        operator fun getValue(t: Any?, pr: Any?) = p.getLong(k, d)
        operator fun setValue(t: Any?, pr: Any?, v: Long) = p.edit().putLong(k, v).apply()
    }
    private inner class StrPref(val k: String, val d: String) {
        operator fun getValue(t: Any?, pr: Any?): String = p.getString(k, d) ?: d
        operator fun setValue(t: Any?, pr: Any?, v: String) = p.edit().putString(k, v).apply()
    }
}
