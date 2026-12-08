package id.jstars.port

import id.jstars.port.core.GameScanner
import id.jstars.port.core.Sfo
import id.jstars.port.game.ControlLayout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot

/** JVM tests of the launcher's pure logic. Also writes the touch templates to build/control_profiles/ (docs). */
class LogicTest {
    // Xiaomi Pad 6: 2880x1800 (16:10)
    private val w = 2880f; private val h = 1800f

    @Test fun templatesRoundTripAndFitTheScreen() {
        val out = File("build/control_profiles").apply { mkdirs() }
        for ((key, make) in ControlLayout.templates) {
            val l = make()
            val j = l.toJson()
            val back = ControlLayout.fromJson(JSONObject(j.toString()))
            assertEquals(key, l.ctls.size, back.ctls.size)
            assertEquals(key, j.toString(), back.toJson().toString())
            l.mirrored().mirrored().ctls.zip(l.ctls).forEach { (m, o) -> assertEquals("$key/${o.id} mirrored twice", o.x, m.x, 1e-5f) }
            l.mirrored().ctls.zip(l.ctls).forEach { (m, o) -> assertEquals("$key/${o.id} mirrored", 1f - o.x, m.x, 1e-6f) }
            assertEquals("$key ids unique", l.ctls.size, l.ctls.map { it.id }.toSet().size)
            for (c in l.ctls) {
                val r = c.size * h / 2
                assertTrue("$key/${c.id} inside the screen", c.x * w - r >= -1 && c.x * w + r <= w + 1 && c.y * h - r >= -1 && c.y * h + r <= h + 1)
            }
            // controls must not cover each other by more than a sliver (a press would hit the wrong one)
            for (i in l.ctls.indices) for (k in i + 1 until l.ctls.size) {
                val a = l.ctls[i]; val b = l.ctls[k]
                val d = hypot(a.x * w - b.x * w, a.y * h - b.y * h)
                val ra = a.size * h / 2; val rb = b.size * h / 2
                assertTrue("$key: ${a.id} overlaps ${b.id} (d=$d, r=${ra + rb})", d >= (ra + rb) * 0.85f)
            }
            File(out, "$key.jsx-layout.json").writeText(j.toString(1) + "\n")
        }
    }

    @Test fun layoutImportRejectsOtherFiles() {
        val r = runCatching { ControlLayout.fromJson(JSONObject("{\"format\":\"x\",\"controls\":[]}")) }
        assertTrue(r.isFailure)
        val bad = runCatching { ControlLayout.fromJson(JSONObject("{\"format\":\"jsx-touch-layout\",\"controls\":[{\"id\":\"a\",\"type\":\"laser\",\"x\":0,\"y\":0,\"size\":0.1}]}")) }
        assertTrue(bad.isFailure)
    }

    /** A PARAM.SFO built here (format per the public PSF layout): utf-8 strings and one integer. */
    private fun sfo(vararg kv: Pair<String, Any>): ByteArray {
        val keys = ByteArrayOutputStream(); val data = ByteArrayOutputStream()
        val idx = ByteBuffer.allocate(16 * kv.size).order(ByteOrder.LITTLE_ENDIAN)
        for ((k, v) in kv) {
            val ko = keys.size(); keys.write(k.toByteArray()); keys.write(0)
            val doff = data.size()
            if (v is Int) { idx.putShort(ko.toShort()).putShort(0x0404).putInt(4).putInt(4).putInt(doff)
                            data.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()) }
            else { val b = (v as String).toByteArray() + 0; val max = (b.size + 3) / 4 * 4
                   idx.putShort(ko.toShort()).putShort(0x0204).putInt(b.size).putInt(max).putInt(doff)
                   data.write(b); data.write(ByteArray(max - b.size)) }
        }
        while (keys.size() % 4 != 0) keys.write(0)
        val kt = 20 + 16 * kv.size; val dt = kt + keys.size()
        val head = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).put(byteArrayOf(0, 'P'.code.toByte(), 'S'.code.toByte(), 'F'.code.toByte()))
            .putInt(0x101).putInt(kt).putInt(dt).putInt(kv.size)
        return head.array() + idx.array() + keys.toByteArray() + data.toByteArray()
    }

    @Test fun sfoParse() {
        val m = Sfo.parse(sfo("APP_VER" to "01.00", "CATEGORY" to "DG", "PARENTAL_LEVEL" to 5, "TITLE" to "TEST TITLE", "TITLE_ID" to "BLUS31519"))
        assertEquals("BLUS31519", m["TITLE_ID"]); assertEquals("01.00", m["APP_VER"]); assertEquals("DG", m["CATEGORY"])
        assertEquals("5", m["PARENTAL_LEVEL"]); assertEquals("TEST TITLE", m["TITLE"])
        assertTrue(Sfo.parse(ByteArray(10)).isEmpty())
        assertTrue(Sfo.parse(ByteArray(64)).isEmpty())
    }

    @Test fun inventoryDiff() {
        val old = listOf(GameScanner.Entry("PS3_GAME/USRDIR/a.cpk", "1", 100, false, 0), GameScanner.Entry("PS3_GAME/USRDIR/b.cpk", "2", 200, false, 0),
                         GameScanner.Entry("PS3_GAME/USRDIR", "3", 0, true, 0))
        val new = listOf(GameScanner.Entry("PS3_GAME/USRDIR/a.cpk", "1", 101, false, 0), GameScanner.Entry("PS3_GAME/USRDIR", "3", 0, true, 0))
        val d = GameScanner.diff(old, new)
        assertEquals(listOf(GameScanner.Level.FAIL, GameScanner.Level.WARN), d.map { it.level })
        assertTrue(d[0].detail.contains("b.cpk")); assertTrue(d[1].detail.contains("100 → 101"))
        assertTrue(GameScanner.diff(old, old).isEmpty())
        val f = File.createTempFile("inv", ".tsv")
        GameScanner.saveInventory(f, old); assertEquals(old, GameScanner.loadInventory(f)); f.delete()
    }
}
