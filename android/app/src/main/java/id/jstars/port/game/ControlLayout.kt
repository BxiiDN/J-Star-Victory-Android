package id.jstars.port.game

import id.jstars.port.nativebridge.PadBits
import org.json.JSONArray
import org.json.JSONObject

/**
 * A touch control layout. Positions are fractions of the screen (x of the width, y of the height, element centre);
 * size is a fraction of the screen height. Stored and exchanged as JSON (format "jsx-touch-layout", version 1).
 */
data class Ctl(
    var id: String,
    var type: String,          // "button", "dpad", "lstick", "rstick"
    var label: String,
    var bits: Int,             // PadBits for a button (several bits = a combination)
    var x: Float, var y: Float,
    var size: Float,
    var opacity: Float = 0.6f,
    var visible: Boolean = true,
    var round: Boolean = true,
    var analog: String = "",   // "l2" / "r2": also drives the analog trigger
)

class ControlLayout(var name: String, val ctls: MutableList<Ctl>) {
    fun toJson(): JSONObject = JSONObject().put("format", "jsx-touch-layout").put("version", 1).put("name", name)
        .put("controls", JSONArray().apply {
            ctls.forEach { c ->
                put(JSONObject().put("id", c.id).put("type", c.type).put("label", c.label).put("bits", c.bits)
                    .put("x", c.x.toDouble()).put("y", c.y.toDouble()).put("size", c.size.toDouble())
                    .put("opacity", c.opacity.toDouble()).put("visible", c.visible).put("round", c.round).put("analog", c.analog))
            }
        })

    /** Mirror for left-handed play: sticks and buttons swap sides. */
    fun mirrored() = ControlLayout(name, ctls.map { it.copy(x = 1f - it.x) }.toMutableList())

    companion object {
        fun fromJson(j: JSONObject): ControlLayout {
            require(j.optString("format") == "jsx-touch-layout") { "Bukan file layout kontrol (format jsx-touch-layout)." }
            val a = j.getJSONArray("controls")
            val list = (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val type = o.getString("type")
                require(type in setOf("button", "dpad", "lstick", "rstick")) { "Tipe kontrol tidak dikenal: $type" }
                Ctl(o.getString("id"), type, o.optString("label"), o.optInt("bits"),
                    o.getDouble("x").toFloat().coerceIn(0f, 1f), o.getDouble("y").toFloat().coerceIn(0f, 1f),
                    o.getDouble("size").toFloat().coerceIn(0.04f, 0.6f), o.optDouble("opacity", 0.6).toFloat().coerceIn(0.05f, 1f),
                    o.optBoolean("visible", true), o.optBoolean("round", true), o.optString("analog"))
            }.toMutableList()
            return ControlLayout(j.optString("name", "Impor"), list)
        }

        private fun b(id: String, label: String, bits: Int, x: Float, y: Float, s: Float, round: Boolean = true, analog: String = "") =
            Ctl(id, "button", label, bits, x, y, s, round = round, analog = analog)

        private fun shoulders(top: Float = 0.12f) = listOf(
            b("l2", "L2", PadBits.L2, 0.07f, top, 0.10f, false, "l2"), b("l1", "L1", PadBits.L1, 0.07f, top + 0.13f, 0.10f, false),
            b("r2", "R2", PadBits.R2, 0.93f, top, 0.10f, false, "r2"), b("r1", "R1", PadBits.R1, 0.93f, top + 0.13f, 0.10f, false))

        private fun system() = listOf(b("select", "SELECT", PadBits.SELECT, 0.42f, 0.06f, 0.07f, false),
                                      b("start", "START", PadBits.START, 0.58f, 0.06f, 0.07f, false))

        private fun face(cx: Float, cy: Float, s: Float, gap: Float) = listOf(
            b("triangle", "△", PadBits.TRIANGLE, cx, cy - gap, s), b("cross", "✕", PadBits.CROSS, cx, cy + gap, s),
            b("square", "□", PadBits.SQUARE, cx - gap * 0.62f, cy, s), b("circle", "○", PadBits.CIRCLE, cx + gap * 0.62f, cy, s))

        /** J-Stars arena layout: 3D movement on a large left stick, the four face buttons large on the right thumb,
         *  all four shoulder buttons on the edges, a D-pad for menus and L3/R3. Button meanings are the game's own. */
        fun arena() = ControlLayout("J-Stars Arena", (listOf(
            Ctl("lstick", "lstick", "", 0, 0.15f, 0.70f, 0.34f, 0.55f),
            Ctl("dpad", "dpad", "", 0, 0.30f, 0.40f, 0.20f, 0.45f),
            b("l3", "L3", PadBits.L3, 0.30f, 0.88f, 0.08f), b("r3", "R3", PadBits.R3, 0.70f, 0.88f, 0.08f),
        ) + face(0.84f, 0.66f, 0.15f, 0.16f) + shoulders() + system()).toMutableList())

        fun fighting() = ControlLayout("Fighting", (listOf(
            Ctl("dpad", "dpad", "", 0, 0.16f, 0.66f, 0.34f, 0.55f),
        ) + listOf(
            b("square", "□", PadBits.SQUARE, 0.70f, 0.60f, 0.14f), b("triangle", "△", PadBits.TRIANGLE, 0.83f, 0.52f, 0.14f),
            b("cross", "✕", PadBits.CROSS, 0.72f, 0.82f, 0.14f), b("circle", "○", PadBits.CIRCLE, 0.85f, 0.74f, 0.14f),
            b("r1", "R1", PadBits.R1, 0.95f, 0.45f, 0.11f), b("r2", "R2", PadBits.R2, 0.96f, 0.66f, 0.11f, analog = "r2"),
            b("l1", "L1", PadBits.L1, 0.07f, 0.20f, 0.10f, false), b("l2", "L2", PadBits.L2, 0.20f, 0.20f, 0.10f, false, "l2"),
        ) + system()).toMutableList())

        fun racing() = ControlLayout("Racing", (listOf(
            Ctl("lstick", "lstick", "", 0, 0.16f, 0.70f, 0.34f, 0.5f),
            b("r2", "GAS R2", PadBits.R2, 0.88f, 0.70f, 0.24f, false, "r2"), b("l2", "REM L2", PadBits.L2, 0.68f, 0.76f, 0.18f, false, "l2"),
            b("cross", "✕", PadBits.CROSS, 0.70f, 0.48f, 0.11f), b("square", "□", PadBits.SQUARE, 0.84f, 0.42f, 0.11f),
            b("l1", "L1", PadBits.L1, 0.07f, 0.22f, 0.10f, false), b("r1", "R1", PadBits.R1, 0.93f, 0.22f, 0.10f, false),
        ) + system()).toMutableList())

        fun shooter() = ControlLayout("Shooter", (listOf(
            Ctl("lstick", "lstick", "", 0, 0.15f, 0.70f, 0.32f, 0.5f),
            Ctl("rstick", "rstick", "", 0, 0.70f, 0.68f, 0.30f, 0.35f),
            b("r1", "TEMBAK R1", PadBits.R1, 0.91f, 0.52f, 0.15f), b("l1", "BIDIK L1", PadBits.L1, 0.08f, 0.30f, 0.12f),
            b("cross", "✕", PadBits.CROSS, 0.92f, 0.80f, 0.11f), b("square", "□", PadBits.SQUARE, 0.88f, 0.30f, 0.10f),
            b("triangle", "△", PadBits.TRIANGLE, 0.78f, 0.24f, 0.10f), b("circle", "○", PadBits.CIRCLE, 0.97f, 0.66f, 0.09f),
            b("r2", "R2", PadBits.R2, 0.96f, 0.10f, 0.09f, false, "r2"), b("l2", "L2", PadBits.L2, 0.04f, 0.10f, 0.09f, false, "l2"),
        ) + system()).toMutableList())

        fun rpg() = ControlLayout("RPG", (listOf(
            Ctl("dpad", "dpad", "", 0, 0.15f, 0.66f, 0.36f, 0.55f),
        ) + face(0.84f, 0.64f, 0.16f, 0.17f) + shoulders(0.14f) + system()).toMutableList())

        val templates: Map<String, () -> ControlLayout> = linkedMapOf("arena" to ::arena, "fighting" to ::fighting,
            "racing" to ::racing, "shooter" to ::shooter, "rpg" to ::rpg)
    }
}
