package id.jstars.port.ui

import android.app.AlertDialog
import android.view.View
import android.widget.EditText
import id.jstars.port.core.SaveStore
import id.jstars.port.core.Util

/** Save profiles, the game's own save folders, backup/restore, import/export and community saves. No save states. */
object SavesPage {
    fun build(a: MainActivity): View {
        val s = a.settings
        val st = a.saves
        val c = Ui.col(a, 20)
        c.addView(Ui.h1(a, "Save"))
        c.addView(Ui.dim(a, "Game menyimpan dengan sistem save-nya sendiri (folder savedata PS3) di profil yang aktif. Tidak ada save state. " +
            "Setiap impor atau pemulihan membuat cadangan profil lebih dulu."))
        val profiles = st.profiles()
        if (s.profile !in profiles) s.profile = profiles.first()
        val k = Ui.card(a)
        k.addView(Ui.choice(a, "Profil aktif", profiles, profiles.indexOf(s.profile)) { if (profiles[it] != s.profile) { s.profile = profiles[it]; a.refresh() } })
        val r = Ui.row(a)
        r.addView(Ui.btn(a, "Profil baru") {
            val et = EditText(a).apply { hint = "nama profil" }
            AlertDialog.Builder(a).setTitle("Profil baru").setView(et).setPositiveButton("Buat") { _, _ ->
                val n = Util.safeName(et.text.toString().ifBlank { "Profil" }); st.createProfile(n); s.profile = n; a.refresh()
            }.setNegativeButton("Batal", null).show()
        })
        r.addView(Ui.btn(a, "Cadangkan sekarang") { a.async({ st.backup(s.profile) }) { res -> a.setStatus(res.fold({ "Cadangan: ${it.name}" }, { "Gagal: ${it.message}" })); a.refresh() } })
        r.addView(Ui.btn(a, "Ekspor (.zip)") { a.createFile("save-${s.profile}-${Util.stamp()}.zip", "application/zip") { uri ->
            a.async({ st.exportTo(s.profile, uri) }) { res -> a.setStatus(if (res.isSuccess) "Save diekspor." else "Ekspor gagal: ${res.exceptionOrNull()?.message}") } } })
        r.addView(Ui.btn(a, "Impor (.zip)") { a.pickFile("application/zip") { uri ->
            a.async({ st.importFrom(uri) }) { res -> res.onSuccess { offer(a, it, "file") }.onFailure { a.alert("Impor gagal", it.message ?: "") } } } })
        k.addView(r)
        c.addView(k)

        val list = Ui.card(a)
        val saves = st.saves(s.profile)
        list.addView(Ui.h2(a, "Save di profil \"${s.profile}\" (${saves.size})"))
        if (saves.isEmpty()) list.addView(Ui.dim(a, "Belum ada. Save muncul di sini setelah game menyimpan."))
        saves.forEach { sv ->
            list.addView(Ui.p(a, "${sv.title}  ·  ${sv.subtitle}", Ui.TEXT, 14f))
            list.addView(Ui.dim(a, "${sv.dir.name} · ${Util.mb(sv.bytes)} · ${Util.human(sv.mtime)}" + if (sv.detail.isNotEmpty()) "\n${sv.detail}" else ""))
        }
        c.addView(list)

        val b = Ui.card(a)
        val backs = st.backups().filter { it.name.startsWith(Util.safeName(s.profile) + "_") }
        b.addView(Ui.h2(a, "Cadangan (${backs.size})"))
        backs.take(15).forEach { f ->
            val rr = Ui.row(a)
            rr.addView(Ui.p(a, "${f.name} (${f.length() / 1024} KB)", Ui.TEXT, 13f).apply { layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1f) })
            rr.addView(Ui.btn(a, "Pulihkan") { a.confirm("Pulihkan ${f.name}?", "Save profil \"${s.profile}\" sekarang dicadangkan dulu, lalu diganti isi cadangan ini.") {
                a.async({ st.restore(f, s.profile) }) { res -> a.setStatus(res.fold({ "Dipulihkan (cadangan sebelumnya: ${it.name})" }, { "Gagal: ${it.message}" })); a.refresh() } } })
            rr.addView(Ui.btn(a, "Hapus") { f.delete(); a.refresh() })
            b.addView(rr)
        }
        c.addView(b)

        val cm = Ui.card(a)
        cm.addView(Ui.h2(a, "Save komunitas"))
        cm.addView(Ui.dim(a, "Tidak ada katalog bawaan. Masukkan URL katalog JSON (array atau {\"saves\":[…]} berisi name, url, sha256, title_id, description, author) " +
            "atau URL langsung ke arsip .zip save. Hanya https. Arsip diperiksa (PARAM.SFO, title ID, region, SHA-256 bila ada) sebelum dipasang."))
        val et = EditText(a).apply { hint = "https://…"; setText(s.catalogUrl); setTextColor(Ui.TEXT); setHintTextColor(Ui.DIM) }
        cm.addView(et)
        val cr = Ui.row(a)
        val results = Ui.col(a, 0)
        cr.addView(Ui.btn(a, "Buka katalog") {
            val url = et.text.toString().trim(); s.catalogUrl = url
            a.setStatus("Mengambil katalog…")
            a.async({ st.fetchCatalog(url) }) { res ->
                results.removeAllViews()
                res.onFailure { results.addView(Ui.p(a, "Gagal: ${it.message}", Ui.FAIL)) }
                res.onSuccess { items ->
                    a.setStatus("Katalog: ${items.size} item")
                    val tid = a.lastScan()?.optString("title_id") ?: ""
                    items.forEach { it2 ->
                        results.addView(Ui.p(a, "${it2.name} — ${it2.author}", Ui.TEXT, 14f))
                        results.addView(Ui.dim(a, "${it2.titleId.ifEmpty { "title ID tidak disebut" }}${if (tid.isNotEmpty() && it2.titleId.isNotEmpty() && !it2.titleId.startsWith(tid)) " (bukan region Anda: $tid)" else ""} · ${it2.description}" +
                            if (it2.sha256.isEmpty()) "\nTanpa SHA-256 di katalog: keaslian unduhan tidak bisa dipastikan." else ""))
                        results.addView(Ui.btn(a, "Unduh dan periksa") { download(a, it2.url, it2.sha256) })
                    }
                }
            }
        })
        cr.addView(Ui.btn(a, "Unduh URL langsung") { download(a, et.text.toString().trim(), "") })
        cm.addView(cr)
        cm.addView(results)
        c.addView(cm)
        return c
    }

    private fun download(a: MainActivity, url: String, sha: String) {
        a.setStatus("Mengunduh…")
        a.async({
            val (bytes, got) = a.saves.download(url)
            if (sha.isNotEmpty() && !sha.equals(got, true)) throw IllegalStateException("SHA-256 unduhan ($got) tidak sama dengan katalog ($sha). Tidak dipasang.")
            a.saves.readArchive(bytes.inputStream()) to got
        }) { res ->
            res.onSuccess { (inc, got) -> offer(a, inc, "unduhan (SHA-256 ${got.take(16)}…${if (sha.isNotEmpty()) ", cocok dengan katalog" else ""})") }
               .onFailure { a.alert("Unduhan ditolak", it.message ?: "") }
        }
    }

    private fun offer(a: MainActivity, inc: SaveStore.Incoming, src: String) {
        val tid = a.lastScan()?.optString("title_id") ?: ""
        val v = a.saves.verdict(inc, tid)
        val msg = "Sumber: $src\n\n" + v.lines.joinToString("\n") + "\n\n" +
            (if (v.ok) "Profil \"${a.settings.profile}\" dicadangkan dulu, lalu folder save dengan nama sama diganti."
             else "Arsip tidak cocok dengan game Anda dan tidak dipasang.")
        val d = AlertDialog.Builder(a).setTitle(if (v.ok) "Pasang save?" else "Save tidak cocok").setMessage(msg).setNegativeButton("Tutup", null)
        if (v.ok) d.setPositiveButton("Pasang") { _, _ ->
            a.async({ a.saves.install(inc, a.settings.profile) }) { r -> a.setStatus(r.fold({ "Save dipasang (cadangan: ${it.name})" }, { "Gagal: ${it.message}" })); a.refresh() }
        }
        d.show()
    }
}
