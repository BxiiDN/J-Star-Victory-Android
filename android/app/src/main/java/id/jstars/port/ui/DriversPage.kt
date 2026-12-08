package id.jstars.port.ui

import android.view.View
import id.jstars.port.core.DriverStore
import id.jstars.port.core.Util
import org.json.JSONObject

/** GPU drivers: built-in + imported (Turnip etc. via libadrenotools), Vulkan init test, benchmark, recommendation. */
object DriversPage {
    private fun fmtProbe(p: JSONObject?): Pair<String, String> = when {
        p == null -> "WARN" to "belum diuji"
        p.optBoolean("ok") -> "OK" to "${p.optString("device")} · Vulkan ${p.optString("api_version")} · ${p.optString("driver_name")} ${p.optString("driver_info")} · init ${"%.0f".format(p.optDouble("init_ms"))} ms"
        else -> "FAIL" to "gagal di tahap ${p.optString("stage")}: ${p.optString("error")} ${if (p.has("vk_result")) "(VkResult ${p.optInt("vk_result")})" else ""}"
    }

    private fun fmtBench(b: JSONObject): Pair<String, String> =
        if (!b.optBoolean("ok")) "FAIL" to "gagal: ${b.optString("stage")} ${b.optString("error")}"
        else (if (b.optInt("bad_pixels") == 0) "OK" else "FAIL") to
            "rata-rata %.2f ms (hangat %.2f), p99 %.2f, terburuk %.2f · piksel salah %d/%d · RAM +%d MB · %s".format(
                b.optDouble("avg_ms"), b.optDouble("warm_avg_ms"), b.optDouble("p99_ms"), b.optDouble("worst_ms"),
                b.optInt("bad_pixels"), b.optInt("checked_pixels"), (b.optLong("rss_after_kb") - b.optLong("rss_before_kb")) / 1024,
                Util.human(b.optLong("time")))

    fun build(a: MainActivity): View {
        val c = Ui.col(a, 20)
        c.addView(Ui.h1(a, "Driver GPU"))
        c.addView(Ui.dim(a, "Driver bawaan = driver Vulkan Qualcomm dari sistem. Driver lain (mis. Mesa Turnip) dimuat untuk game saja melalui libadrenotools, " +
            "tanpa root dan tanpa mengubah sistem. Paket: zip format AdrenoTools (meta.json + library)."))
        val (best, why) = a.drivers.recommend()
        c.addView(Ui.card(a).apply {
            addView(Ui.h2(a, "Rekomendasi"))
            addView(Ui.p(a, if (best == null) why else "${best.label}: $why"))
            addView(Ui.dim(a, "Diukur dengan scene uji buatan sendiri (1280×720, shader berat, hasil dicek piksel demi piksel terhadap CPU), bukan dengan game. " +
                "Driver yang pernah membuat game berhenti sebelum frame pertama tidak direkomendasikan."))
            if (best != null && best.id != a.settings.driver) addView(Ui.btn(a, "Pakai rekomendasi") { a.settings.driver = best.id; a.refresh() })
        })
        c.addView(Ui.btn(a, "Impor driver (.zip)") { a.pickFile("application/zip") { uri ->
            a.async({ a.drivers.import(uri) }) { r ->
                val (d, notes) = r.getOrElse { null to listOf("Gagal: ${it.message}") }
                if (d == null) a.alert("Driver ditolak", notes.joinToString("\n• ", "• "))
                else {
                    if (notes.isNotEmpty()) a.alert("Driver diimpor dengan catatan", notes.joinToString("\n• ", "• "))
                    a.probe(d, false) { a.refresh() }     // the init test runs right after import
                }
                a.refresh()
            }
        } })
        for (d in a.drivers.all()) c.addView(card(a, d))
        return c
    }

    private fun card(a: MainActivity, d: DriverStore.Driver): View {
        val k = Ui.card(a)
        val active = a.settings.driver == d.id
        k.addView(Ui.h2(a, d.label + if (active) "  (dipakai)" else ""))
        if (!d.builtIn) k.addView(Ui.dim(a, "${d.meta.optString("description")}\nPembuat: ${d.meta.optString("author")} · paket ${d.meta.optString("packageVersion")} · " +
            "vendor ${d.meta.optString("vendor")} · minimal API ${d.meta.optInt("minApi")} · ${d.lib}"))
        val res = a.drivers.resultFor(d.id)
        val (pl, pt) = fmtProbe(res?.optJSONObject("probe"))
        k.addView(Ui.level(a, pl, "Uji Vulkan", pt))
        val bench = res?.optJSONArray("bench")
        if (bench != null && bench.length() > 0) { val (bl, bt) = fmtBench(bench.getJSONObject(bench.length() - 1)); k.addView(Ui.level(a, bl, "Benchmark", bt)) }
        res?.optJSONObject("trial")?.let { t -> k.addView(Ui.level(a, if (t.optBoolean("ok")) "OK" else "FAIL", "Game",
            if (t.optBoolean("ok")) "frame pertama tampil (${Util.human(t.optLong("time"))})" else "game berhenti sebelum frame pertama (${Util.human(t.optLong("time"))})")) }
        if (!d.builtIn) a.drivers.compat(d.meta, d.dir!!).forEach { k.addView(Ui.level(a, "WARN", "Kecocokan", it)) }
        val r = Ui.row(a)
        if (!active) r.addView(Ui.btn(a, "Pakai") {
            val p = a.drivers.resultFor(d.id)?.optJSONObject("probe")
            if (p == null || !p.optBoolean("ok")) a.confirm("Driver belum lulus uji Vulkan", "Pakai tetap? Bila game berhenti sebelum frame pertama, launcher kembali ke driver bawaan.") { a.settings.driver = d.id; a.refresh() }
            else { a.settings.driver = d.id; a.refresh() }
        })
        r.addView(Ui.btn(a, "Uji Vulkan") { a.setStatus("Menguji ${d.label}…"); a.probe(d, false) { x -> a.setStatus(if (x.optBoolean("ok")) "Uji lulus." else "Uji gagal."); a.refresh() } })
        r.addView(Ui.btn(a, "Benchmark") { a.setStatus("Benchmark ${d.label}…"); a.probe(d, true) { x -> a.setStatus(if (x.optBoolean("ok")) "Benchmark selesai." else "Benchmark gagal."); a.refresh() } })
        if (!d.builtIn) r.addView(Ui.btn(a, "Hapus") { a.confirm("Hapus ${d.label}?", "") {
            if (active) a.settings.driver = ""; a.drivers.delete(d); a.refresh() } })
        k.addView(r)
        return k
    }
}
