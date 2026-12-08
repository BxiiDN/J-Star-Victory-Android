package id.jstars.port.ui

import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import id.jstars.port.core.Util
import id.jstars.port.game.ControlLayout
import id.jstars.port.game.ControllerInput
import id.jstars.port.game.Ctl
import id.jstars.port.game.TouchOverlay
import org.json.JSONObject
import java.io.File

/** Touch layout editor (templates, move/resize/opacity/visibility, left-hand mode, import/export) and controllers. */
object ControlsPage {
    fun load(a: MainActivity, key: String): ControlLayout {
        val f = File(a.paths.controls, "$key.json")
        if (f.isFile) runCatching { return ControlLayout.fromJson(JSONObject(f.readText())) }
        return (ControlLayout.templates[key] ?: ControlLayout.templates.getValue("arena"))()
    }

    private fun keys(a: MainActivity): List<String> =
        ControlLayout.templates.keys.toList() + (a.paths.controls.listFiles() ?: emptyArray()).map { it.name.removeSuffix(".json") }
            .filter { it !in ControlLayout.templates.keys }.sorted()

    fun build(a: MainActivity): View {
        val s = a.settings
        val c = Ui.col(a, 20)
        c.addView(Ui.h1(a, "Kontrol"))
        val ks = keys(a)
        val names = ks.map { k -> ControlLayout.templates[k]?.invoke()?.name?.let { n -> if (File(a.paths.controls, "$k.json").isFile) "$n (diubah)" else n } ?: k }
        c.addView(Ui.choice(a, "Layout sentuh", names, ks.indexOf(s.layout).coerceAtLeast(0),
            "J-Stars Arena = tata letak untuk game ini (gerak, lompat, serang, kartu dukungan). Fighting / Racing / Shooter / RPG = template umum.") {
            if (ks[it] != s.layout) { s.layout = ks[it]; a.refresh() } })

        // ---- editor: a 16:9 preview of the game area with the overlay in edit mode ----
        val layout = load(a, s.layout)
        val ed = Ui.card(a)
        ed.addView(Ui.h2(a, "Editor (seret tombol untuk memindahkan)"))
        val box = FrameLayout(a).apply { setBackgroundColor(0xFF05070B.toInt()) }
        val w = Ui.dp(a, 560)
        box.layoutParams = LinearLayout.LayoutParams(w, w * 10 / 16)    // the tablet screen is 16:10
        val ov = TouchOverlay(a).apply { this.layout = if (s.leftHanded) layout.mirrored() else layout; editMode = true }
        box.addView(ov, FrameLayout.LayoutParams(-1, -1))
        ed.addView(box)
        val props = Ui.col(a, 0)
        ed.addView(props)
        fun save() {
            val src = if (s.leftHanded) ov.layout.mirrored() else ov.layout   // stored right-handed; mirrored at play time
            File(a.paths.controls, "${s.layout}.json").writeText(src.toJson().toString(1))
        }
        fun showProps(sel: Ctl?) {
            props.removeAllViews()
            if (sel == null) { props.addView(Ui.dim(a, "Ketuk sebuah kontrol untuk mengubah ukuran, transparansi, atau menyembunyikannya.")); return }
            props.addView(Ui.p(a, "Dipilih: ${sel.label.ifEmpty { sel.type }}"))
            props.addView(Ui.slider(a, "Ukuran", 4, 40, (sel.size * 100).toInt(), { "$it%" }) { sel.size = it / 100f; ov.invalidate(); save() })
            props.addView(Ui.slider(a, "Transparansi", 5, 100, (sel.opacity * 100).toInt(), { "$it%" }) { sel.opacity = it / 100f; ov.invalidate(); save() })
            props.addView(Ui.sw(a, "Tampilkan", sel.visible) { sel.visible = it; ov.invalidate(); save() })
        }
        ov.onSelect = { showProps(it) }
        ov.setOnTouchListener { v, e -> v.onTouchEvent(e).also { if (e.actionMasked == android.view.MotionEvent.ACTION_UP) save() } }
        showProps(null)
        val r = Ui.row(a)
        r.addView(Ui.btn(a, "Semua transparansi…") {
            AllOpacity.ask(a) { op -> ov.layout.ctls.forEach { it.opacity = op }; ov.invalidate(); save() }
        })
        r.addView(Ui.btn(a, "Kembalikan ke template") {
            File(a.paths.controls, "${s.layout}.json").delete(); a.refresh() }.apply { isEnabled = s.layout in ControlLayout.templates })
        r.addView(Ui.btn(a, "Simpan sebagai baru") {
            val et = EditText(a).apply { hint = "nama layout" }
            android.app.AlertDialog.Builder(a).setTitle("Nama layout").setView(et).setPositiveButton("Simpan") { _, _ ->
                val k = Util.safeName(et.text.toString().ifBlank { "layout-${Util.stamp()}" })
                val src = (if (s.leftHanded) ov.layout.mirrored() else ov.layout).also { it.name = et.text.toString().ifBlank { k } }
                File(a.paths.controls, "$k.json").writeText(src.toJson().toString(1)); s.layout = k; a.refresh()
            }.setNegativeButton("Batal", null).show()
        })
        ed.addView(r)
        val r2 = Ui.row(a)
        r2.addView(Ui.btn(a, "Ekspor JSON") { a.createFile("${s.layout}.jsx-layout.json", "application/json") { uri ->
            a.contentResolver.openOutputStream(uri)?.use { it.write((if (s.leftHanded) ov.layout.mirrored() else ov.layout).toJson().toString(1).toByteArray()) }
            a.setStatus("Layout diekspor.") } })
        r2.addView(Ui.btn(a, "Impor JSON") { a.pickFile("*/*") { uri ->
            val res = runCatching { ControlLayout.fromJson(JSONObject(a.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) })) }
            res.onSuccess { l -> val k = Util.safeName("impor-" + l.name); File(a.paths.controls, "$k.json").writeText(l.toJson().toString(1)); s.layout = k; a.refresh() }
               .onFailure { a.alert("Impor gagal", it.message ?: "file tidak valid") }
        } })
        if (s.layout !in ControlLayout.templates) r2.addView(Ui.btn(a, "Hapus layout") { File(a.paths.controls, "${s.layout}.json").delete(); s.layout = "arena"; a.refresh() })
        ed.addView(r2)
        c.addView(ed)

        val k = Ui.card(a)
        k.addView(Ui.h2(a, "Opsi"))
        k.addView(Ui.sw(a, "Mode tangan kiri", s.leftHanded, "Analog dan tombol bertukar sisi (layout dicerminkan).") { s.leftHanded = it; a.refresh() })
        k.addView(Ui.sw(a, "Sembunyikan kontrol sentuh saat controller dipakai", s.touchAuto,
            "Beralih otomatis: tombol controller/analog menyembunyikan overlay; menyentuh layar memunculkannya lagi.") { s.touchAuto = it })
        c.addView(k)

        val g = Ui.card(a)
        g.addView(Ui.h2(a, "Controller USB / Bluetooth"))
        val devs = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { ControllerInput.isController(it) }
        if (devs.isEmpty()) g.addView(Ui.dim(a, "Tidak ada controller terhubung. Sambungkan lewat USB-C atau Bluetooth; langsung dikenali tanpa pengaturan."))
        devs.forEachIndexed { i, d -> g.addView(Ui.level(a, "OK", "Pemain ${i + 1}", "${d.name} (vendor ${"%04x".format(d.vendorId)}, produk ${"%04x".format(d.productId)})")) }
        g.addView(Ui.dim(a, "Pemetaan standar Android: A=✕, B=○, X=□, Y=△, L1/R1, L2/R2 (analog), stik L3/R3, Start, Select/Back, D-pad atau hat. " +
            "Controller pertama = pemain 1; controller berikutnya mengisi port 2–4."))
        val im = a.getSystemService(InputManager::class.java)
        im.registerInputDeviceListener(object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) { im.unregisterInputDeviceListener(this); if (a.page == "controls") a.refresh() }
            override fun onInputDeviceRemoved(id: Int) { im.unregisterInputDeviceListener(this); if (a.page == "controls") a.refresh() }
            override fun onInputDeviceChanged(id: Int) {}
        }, null)
        c.addView(g)
        return c
    }

    private object AllOpacity {
        fun ask(a: MainActivity, on: (Float) -> Unit) {
            var v = 60
            val view = Ui.slider(a, "Transparansi semua kontrol", 5, 100, v, { "$it%" }) { v = it }
            android.app.AlertDialog.Builder(a).setTitle("Transparansi").setView(Ui.col(a).apply { addView(view) })
                .setPositiveButton("Terapkan") { _, _ -> on(v / 100f) }.setNegativeButton("Batal", null).show()
        }
    }
}
