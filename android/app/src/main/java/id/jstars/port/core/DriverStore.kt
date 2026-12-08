package id.jstars.port.core

import android.content.Context
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * GPU drivers: the built-in (system) driver plus imported packages in the AdrenoTools layout (a zip with meta.json:
 * name, description, author, packageVersion, vendor, driverVersion, minApi, libraryName, and the driver .so), loaded
 * with libadrenotools. Each driver has a probe result (Vulkan init test) and benchmark results; a driver that crashed
 * the game before its first frame is marked failed and the launcher returns to the built-in one.
 */
class DriverStore(private val ctx: Context, private val paths: AppPaths) {
    data class Driver(val id: String, val dir: File?, val meta: JSONObject) {
        val builtIn get() = dir == null
        val name get() = meta.optString("name", id)
        val lib get() = meta.optString("libraryName", "")
        val label get() = if (builtIn) "Bawaan sistem" else "$name ${meta.optString("driverVersion")}".trim()
    }

    val builtIn = Driver("", null, JSONObject().put("name", "Bawaan sistem").put("description", "Driver Vulkan perangkat (Qualcomm)"))

    fun all(): List<Driver> = listOf(builtIn) + (paths.drivers.listFiles() ?: emptyArray()).filter { it.isDirectory && File(it, "meta.json").isFile }
        .map { Driver(it.name, it, JSONObject(File(it, "meta.json").readText())) }.sortedBy { it.name }

    fun byId(id: String) = all().firstOrNull { it.id == id } ?: builtIn

    fun import(uri: Uri): Pair<Driver?, List<String>> {
        val stage = File(paths.drivers, ".import").apply { deleteRecursively(); mkdirs() }
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            ZipInputStream(ins.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val n = e.name.substringAfterLast('/')
                    if (n.isEmpty() || n.contains("..")) continue
                    File(stage, n).outputStream().use { z.copyTo(it) }
                }
            }
        } ?: return null to listOf("Tidak bisa membuka file.")
        val mf = File(stage, "meta.json")
        if (!mf.isFile) { stage.deleteRecursively(); return null to listOf("meta.json tidak ada: bukan paket driver AdrenoTools.") }
        val meta = JSONObject(mf.readText())
        val problems = compat(meta, stage)
        if (problems.any { it.startsWith("!") }) { stage.deleteRecursively(); return null to problems.map { it.removePrefix("!") } }
        val id = Util.safeName("${meta.optString("name")}-${meta.optString("driverVersion")}-${meta.optString("packageVersion")}")
        val dest = File(paths.drivers, id)
        dest.deleteRecursively(); stage.renameTo(dest)
        dest.listFiles()?.forEach { it.setReadOnly() }
        return Driver(id, dest, meta) to problems
    }

    /** "!"-prefixed = refused; the rest are warnings. */
    fun compat(meta: JSONObject, dir: File): List<String> {
        val out = ArrayList<String>()
        val lib = meta.optString("libraryName")
        if (lib.isEmpty() || !File(dir, lib).isFile) out += "!libraryName \"$lib\" tidak ada di paket."
        else {
            val b = File(dir, lib).inputStream().use { val x = ByteArray(20); it.read(x); x }
            if (!(b[0] == 0x7f.toByte() && b[1] == 'E'.code.toByte() && b[4] == 2.toByte() && b[18] == 0xB7.toByte())) out += "!$lib bukan library ELF AArch64."
        }
        val minApi = meta.optInt("minApi", 0)
        if (minApi > Build.VERSION.SDK_INT) out += "!Butuh Android API $minApi; perangkat ini API ${Build.VERSION.SDK_INT}."
        val vendor = meta.optString("vendor")
        if (vendor.isNotEmpty() && !vendor.contains("Mesa", true) && !vendor.contains("Qualcomm", true))
            out += "Vendor \"$vendor\": hanya driver Mesa (Turnip) dan Qualcomm yang masuk akal untuk Adreno 650."
        if (!Build.HARDWARE.contains("qcom", true) && !Build.SOC_MANUFACTURER.contains("QTI", true) && !Build.SOC_MANUFACTURER.contains("Qualcomm", true))
            out += "Perangkat ini tampaknya bukan Snapdragon: driver custom Adreno tidak akan bekerja."
        return out
    }

    fun delete(d: Driver) { d.dir?.let { it.setWritable(true); it.listFiles()?.forEach { f -> f.setWritable(true) }; it.deleteRecursively() } }

    // ---- results (probe + benchmark), kept per driver id ----
    fun results(): JSONObject = if (paths.driverResults.isFile) JSONObject(paths.driverResults.readText()) else JSONObject()
    fun putResult(id: String, kind: String, r: JSONObject) {
        val all = results()
        val d = all.optJSONObject(id.ifEmpty { "builtin" }) ?: JSONObject()
        if (kind == "bench") {
            val arr = d.optJSONArray("bench") ?: JSONArray()
            arr.put(r.put("time", System.currentTimeMillis()))
            while (arr.length() > 5) arr.remove(0)
            d.put("bench", arr)
        } else d.put(kind, r.put("time", System.currentTimeMillis()))
        all.put(id.ifEmpty { "builtin" }, d)
        paths.driverResults.writeText(all.toString(1))
    }
    fun resultFor(id: String): JSONObject? = results().optJSONObject(id.ifEmpty { "builtin" })

    // ---- the driver trial: written before the game starts with a driver, "ok" once a frame was presented ----
    fun beginTrial(id: String) = paths.trialMarker.writeText("trial:$id\n")
    /** A driver that started a game and never presented a frame (the game process died): its id, else null. */
    fun failedTrial(): String? {
        if (!paths.trialMarker.isFile) return null
        val t = paths.trialMarker.readText().trim()
        return if (t.startsWith("trial:")) t.removePrefix("trial:") else null
    }
    fun clearTrial() = paths.trialMarker.delete()

    /**
     * Recommendation from the benchmark results: only drivers whose last run finished with every pixel correct and no
     * Vulkan error; among them the lowest warm frame time, then the lower 99th percentile, then less RAM.
     */
    fun recommend(): Pair<Driver?, String> {
        val cands = all().mapNotNull { d ->
            val b = resultFor(d.id)?.optJSONArray("bench") ?: return@mapNotNull null
            if (b.length() == 0) return@mapNotNull null
            val last = b.getJSONObject(b.length() - 1)
            val failed = resultFor(d.id)?.optJSONObject("trial")?.optBoolean("ok", true) == false
            if (!last.optBoolean("ok") || last.optInt("bad_pixels", -1) != 0 || failed) null else d to last
        }
        if (cands.isEmpty()) return null to "Belum ada benchmark yang lulus. Jalankan benchmark untuk tiap driver."
        val best = cands.sortedWith(compareBy({ it.second.optDouble("warm_avg_ms") }, { it.second.optDouble("p99_ms") },
            { it.second.optLong("rss_after_kb") - it.second.optLong("rss_before_kb") })).first()
        val r = best.second
        return best.first to "Stabil (semua frame selesai), grafis benar (0 piksel salah dari ${r.optInt("checked_pixels")}), " +
            "frame %.2f ms rata-rata, p99 %.2f ms, RAM +%d MB.".format(r.optDouble("warm_avg_ms"), r.optDouble("p99_ms"),
                (r.optLong("rss_after_kb") - r.optLong("rss_before_kb")) / 1024)
    }
}
