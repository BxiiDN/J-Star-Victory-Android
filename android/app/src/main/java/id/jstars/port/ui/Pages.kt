package id.jstars.port.ui

import android.app.ActivityManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import id.jstars.port.core.GameScanner
import id.jstars.port.core.Settings
import id.jstars.port.core.Shadow
import id.jstars.port.core.Util
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Home, game files, game module, graphics and diagnostics pages. */
object Pages {
    private fun checks(a: MainActivity, parent: LinearLayout, scan: JSONObject) {
        val c = scan.optJSONArray("checks") ?: return
        for (i in 0 until c.length()) { val o = c.getJSONObject(i); parent.addView(Ui.level(a, o.getString("level"), o.getString("what"), o.getString("detail"))) }
    }

    /** Cover art from the player's own disc (PS3_GAME/PIC1.PNG or ICON0.PNG), read through SAF; nothing is bundled. */
    private fun cover(a: MainActivity, scan: JSONObject?, name: String): android.graphics.Bitmap? {
        if (scan == null || a.settings.gameTree.isEmpty()) return null
        val disc = if (scan.isNull("disc_rel")) "" else scan.optString("disc_rel")
        val rel = (if (disc.isEmpty()) "" else "$disc/") + "PS3_GAME/$name"
        val e = GameScanner.loadInventory(a.paths.inventory).firstOrNull { it.rel.equals(rel, true) } ?: return null
        return runCatching {
            val u = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(a.settings.gameTree), e.docId)
            a.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }

    fun home(a: MainActivity): View {
        val root = Ui.row(a).apply { setPadding(Ui.dp(a, 20), Ui.dp(a, 20), Ui.dp(a, 20), Ui.dp(a, 20)); gravity = android.view.Gravity.TOP }
        val scan = a.lastScan()
        val left = Ui.col(a, 0).apply { layoutParams = LinearLayout.LayoutParams(Ui.dp(a, 300), -2).apply { rightMargin = Ui.dp(a, 20) } }
        val img = ImageView(a).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Ui.CARD)
            layoutParams = LinearLayout.LayoutParams(-1, Ui.dp(a, 300)) }
        left.addView(img)
        left.addView(Ui.dim(a, "Gambar diambil dari disc Anda (PS3_GAME/ICON0.PNG); aplikasi tidak membawa aset game."))
        a.async({ cover(a, scan, "ICON0.PNG") ?: cover(a, scan, "PIC1.PNG") }) { r -> r.getOrNull()?.let { img.setImageBitmap(it) } }
        root.addView(left)

        val right = Ui.col(a, 0).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        right.addView(Ui.h1(a, scan?.optString("title")?.ifEmpty { null } ?: "J-Stars Victory VS+"))
        if (scan != null && scan.optString("title_id").isNotEmpty())
            right.addView(Ui.p(a, "${scan.optString("edition")} · ${scan.optString("region")} · ${scan.optString("title_id")} · versi ${scan.optString("app_ver")}", Ui.DIM))
        val ready = Ui.card(a)
        ready.addView(Ui.h2(a, "Kesiapan"))
        val mod = scan?.let { a.modules.forTitle(it.optString("title_id")) }
        val fileOk = scan != null && scan.optJSONArray("checks")?.let { c -> (0 until c.length()).none { c.getJSONObject(it).getString("level") == "FAIL" } } == true
        ready.addView(Ui.level(a, if (fileOk) "OK" else "FAIL", "File game", when {
            a.scanning -> "sedang dipindai…"; scan == null -> "belum dipilih"; fileOk -> "${scan.optInt("files")} file, ${Util.mb(scan.optLong("total_bytes"))}"
            else -> "ada masalah — buka File game" }))
        val modProblems = if (mod == null) listOf("belum diimpor") else a.modules.check(mod, scan)
        ready.addView(Ui.level(a, if (modProblems.isEmpty()) "OK" else "FAIL", "Modul game (hasil rekompilasi statis)",
            if (modProblems.isEmpty()) "${mod!!.info.optString("so_name")}, dibangun ${mod.info.optString("built_utc")}" else modProblems.joinToString("; ")))
        val drv = a.drivers.byId(a.settings.driver)
        val probe = a.drivers.resultFor(drv.id)?.optJSONObject("probe")
        ready.addView(Ui.level(a, when { probe == null -> "WARN"; probe.optBoolean("ok") -> "OK"; else -> "FAIL" }, "Driver GPU",
            drv.label + when { probe == null -> " (belum diuji)"; probe.optBoolean("ok") -> " — Vulkan ${probe.optString("api_version")}"; else -> " — uji Vulkan gagal" }))
        ready.addView(Ui.level(a, "OK", "Profil save", a.settings.profile))
        right.addView(ready)
        val btns = Ui.row(a)
        val canPlay = fileOk && modProblems.isEmpty()
        val playedBefore = a.saves.saves(a.settings.profile).isNotEmpty()
        btns.addView(Ui.btn(a, if (playedBefore) "▶  Lanjutkan" else "▶  Main", primary = true) { a.launch(playedBefore) }.apply { alpha = if (canPlay) 1f else 0.5f })
        btns.addView(Ui.btn(a, "Pindai ulang") { a.scan() })
        right.addView(btns)
        if (playedBefore) right.addView(Ui.dim(a, "\"Lanjutkan\" membuka game dengan profil save \"${a.settings.profile}\"; game memuat save-nya sendiri dari menu (tidak ada save state)."))
        if (a.settings.lastPlayed > 0) right.addView(Ui.dim(a, "Terakhir dimainkan: ${Util.human(a.settings.lastPlayed)}"))
        right.addView(Ui.card(a).apply {
            addView(Ui.h2(a, "Penting"))
            addView(Ui.p(a, "Port ini menjalankan kode game yang sudah direkompilasi statis ke ARM64 sebelum game dijalankan. Tidak ada emulator, interpreter, atau JIT. " +
                "Modul game dibangun di PC dari EBOOT milik Anda sendiri; APK ini tidak membawa kode atau aset game.", Ui.DIM, 13f))
        })
        root.addView(right)
        return root
    }

    fun files(a: MainActivity): View {
        val c = Ui.col(a, 20)
        c.addView(Ui.h1(a, "File game"))
        val folder = a.settings.gameTree
        c.addView(Ui.p(a, if (folder.isEmpty()) "Belum ada folder. Pilih folder J-StarVic (mis. /storage/emulated/0/J-StarVic) yang berisi PS3_GAME."
                          else "Folder: " + Uri.decode(folder.substringAfterLast("/tree/")).replace("primary:", "/storage/emulated/0/")))
        val r = Ui.row(a)
        r.addView(Ui.btn(a, if (folder.isEmpty()) "Pilih folder game" else "Ganti folder") { a.pickGameFolder() })
        if (folder.isNotEmpty()) r.addView(Ui.btn(a, "Pindai ulang") { a.scan() })
        c.addView(r)
        c.addView(Ui.dim(a, "Akses folder hanya-baca melalui Storage Access Framework dan disimpan permanen. File game tidak pernah diubah atau disalin: " +
            "port membuat mirror berisi file sparse (tanpa data) di penyimpanan privat dan membaca file asli saat dibutuhkan."))
        val scan = a.lastScan()
        if (a.scanning) c.addView(Ui.p(a, "Memindai…", Ui.WARN))
        if (scan != null) {
            val card = Ui.card(a)
            card.addView(Ui.h2(a, "Hasil pemindaian (${Util.human(scan.optLong("scanned_at"))})"))
            checks(a, card, scan)
            c.addView(card)
            val m = Ui.card(a)
            m.addView(Ui.h2(a, "Mirror"))
            m.addView(Ui.p(a, "${scan.optInt("files")} entri, ukuran logis ${Util.mb(scan.optLong("total_bytes"))}"))
            val alloc = Ui.dim(a, "Menghitung ruang yang benar-benar dipakai…")
            m.addView(alloc)
            a.async({ Shadow.allocatedBytes(a.paths.shadow) }) { res -> alloc.text = "Ruang disk terpakai oleh mirror: ${Util.mb(res.getOrDefault(0L))} (file sparse)" }
            c.addView(m)
        }
        c.addView(Ui.card(a).apply {
            addView(Ui.h2(a, "Struktur yang diharapkan"))
            addView(Ui.p(a, "J-StarVic/\n  PS3_GAME/PARAM.SFO\n  PS3_GAME/ICON0.PNG\n  PS3_GAME/USRDIR/EBOOT.BIN\n  PS3_GAME/USRDIR/… (data game)\n  PS3_DISC.SFB (opsional)\n" +
                "  PS3_GAME/USRDIR/EBOOT.elf (opsional: hasil dekripsi Anda; bisa juga ikut di paket modul)", Ui.DIM, 13f).apply { typeface = android.graphics.Typeface.MONOSPACE })
            addView(Ui.dim(a, "Edisi yang didukung: J-Stars Victory VS+ disc US (BLUS31519) dan EU (BLES02136), EBOOT 1.00. " +
                "J-Stars Victory VS Jepang (BLJS10250) dikenali tetapi tidak didukung: patch port terikat ke alamat program VS+."))
        })
        return c
    }

    fun module(a: MainActivity): View {
        val c = Ui.col(a, 20)
        c.addView(Ui.h1(a, "Modul game"))
        c.addView(Ui.p(a, "Modul game adalah kode EBOOT Anda yang direkompilasi statis (PPU dan SPU) ke ARM64 di PC, sebelum game dijalankan. " +
            "Aplikasi ini memuatnya sebagai library native; tidak ada penerjemahan instruksi saat game berjalan.", Ui.DIM))
        c.addView(Ui.btn(a, "Impor modul (.zip)") {
            a.pickFile("application/zip") { uri ->
                a.setStatus("Mengimpor modul…")
                a.async({ a.modules.import(uri) { s -> a.setStatus(s) } }) { r ->
                    val p = r.getOrElse { listOf("Gagal: ${it.message}") }
                    a.setStatus(if (p.isEmpty()) "Modul terpasang." else "Impor modul gagal.")
                    if (p.isNotEmpty()) a.alert("Modul ditolak", p.joinToString("\n• ", "• ")); a.refresh()
                }
            }
        })
        val scan = a.lastScan()
        for (m in a.modules.installed()) {
            val k = Ui.card(a)
            k.addView(Ui.h2(a, "${m.titleId} — ${m.info.optString("edition")} ${m.info.optString("region")}"))
            val i = m.info
            k.addView(Ui.p(a, "Library: ${i.optString("so_name")} (${Util.mb(i.optLong("so_bytes"))})\nDibangun: ${i.optString("built_utc")}\n" +
                "EBOOT ELF SHA-256: ${i.optString("eboot_sha256").take(16)}…\nToolkit: ${i.optJSONObject("toolkit")?.optString("version") ?: i.optString("toolkit_version")}\n" +
                "Host API: ${i.optInt("host_api")}, ABI ${i.optString("abi")}\nEBOOT.elf di paket: ${if (m.eboot.isFile) "ya" else "tidak"}", Ui.TEXT, 13f))
            val pr = a.modules.check(m, scan)
            if (pr.isEmpty()) k.addView(Ui.level(a, "OK", "Cocok", "dengan folder game yang dipindai"))
            else pr.forEach { k.addView(Ui.level(a, "FAIL", "Tidak cocok", it)) }
            k.addView(Ui.btn(a, "Hapus modul") { a.confirm("Hapus modul ${m.titleId}?", "Library dan EBOOT.elf modul dihapus dari penyimpanan aplikasi.") {
                m.dir.setWritable(true); m.dir.listFiles()?.forEach { it.setWritable(true) }; m.dir.deleteRecursively(); a.refresh() } })
            c.addView(k)
        }
        c.addView(Ui.card(a).apply {
            addView(Ui.h2(a, "Membangun modul di PC (Linux/WSL)"))
            addView(Ui.p(a, "1. Dekripsi EBOOT.BIN dari disc Anda menjadi EBOOT.elf (mis. dengan RPCS3: Utilities → Decrypt PS3 Binaries).\n" +
                "2. Di repositori port: tools/module/build_game_module.py --eboot EBOOT.elf --disc <folder PS3_GAME> --ndk <Android NDK> --out out/\n" +
                "3. Salin out/jsx-module-<TITLE_ID>.zip ke tablet, lalu impor di sini.\n" +
                "Paket berisi kode game Anda sendiri: jangan dibagikan.", Ui.TEXT, 13f))
            addView(Ui.dim(a, "Lihat docs/MEMBANGUN_MODUL.md untuk langkah lengkap."))
        })
        return c
    }

    fun graphics(a: MainActivity): View {
        val s = a.settings
        val c = Ui.col(a, 20)
        c.addView(Ui.h1(a, "Grafis"))
        c.addView(Ui.dim(a, "Semua opsi di bawah benar-benar dipakai oleh backend Vulkan Android atau oleh kode game port. Berlaku saat game berikutnya dimulai; " +
            "batas FPS, filter pembesaran, dan FXAA juga bisa diubah langsung dari menu ☰ saat bermain (hanya untuk sesi itu)."))
        val k1 = Ui.card(a)
        k1.addView(Ui.h2(a, "Layar"))
        k1.addView(Ui.p(a, "Resolusi render: 1280×720 (asli PS3). Rasio: 16:9, dengan bilah hitam di layar 16:10 (tidak pernah diregangkan).", Ui.DIM, 13f))
        k1.addView(Ui.choice(a, "Pembesaran ke layar", listOf("Linear (halus)", "Nearest (tajam, piksel)"), if (s.upscaleNearest) 1 else 0) { s.upscaleNearest = it == 1 })
        k1.addView(Ui.sw(a, "FXAA (pass akhir)", s.fxaa, "Anti-aliasing pada gambar akhir sebelum dibesarkan; biaya kecil.") { s.fxaa = it })
        c.addView(k1)
        val k2 = Ui.card(a)
        k2.addView(Ui.h2(a, "Frame"))
        k2.addView(Ui.sw(a, "VSync", s.vsync, "Mati = mode present MAILBOX/IMMEDIATE bila didukung driver (bisa tearing).") { s.vsync = it })
        val caps = listOf(0, 30, 60, 90, 120)
        k2.addView(Ui.choice(a, "Batas FPS", caps.map { if (it == 0) "Tanpa batas" else "$it" }, caps.indexOf(s.fpsLimit).coerceAtLeast(0),
            "Membatasi frame yang ditampilkan; simulasi game tetap pada kecepatan aslinya (frame dilewati, bukan diperlambat).") { s.fpsLimit = caps[it] })
        k2.addView(Ui.sw(a, "Frame pacing", s.framePacing, "Menjaga jarak antar-present merata (mengurangi micro-stutter).") { s.framePacing = it })
        k2.addView(Ui.sw(a, "Overlay performa", s.perfOverlay, "FPS, waktu frame, dan RAM di pojok layar.") { s.perfOverlay = it })
        k2.addView(Ui.sw(a, "Penghitung FPS game (FPS_COUNTER)", s.fpsCounter, "Penghitung milik port jsp-vs-ex.") { s.fpsCounter = it })
        c.addView(k2)
        val k3 = Ui.card(a)
        k3.addView(Ui.h2(a, "Tekstur dan detail"))
        k3.addView(Ui.choice(a, "Filter anisotropik", listOf("Mati", "2×", "4×", "8×", "16×"), listOf(1, 2, 4, 8, 16).indexOf(s.anisotropy).coerceAtLeast(0)) {
            s.anisotropy = listOf(1, 2, 4, 8, 16)[it] })
        k3.addView(Ui.sw(a, "Paksa filter linear", s.forceLinear, "Tekstur yang diminta game dengan filter nearest dihaluskan. Bisa mengaburkan teks pixel-art.") { s.forceLinear = it })
        k3.addView(Ui.choice(a, "Jarak bayangan", Settings.SHADOW_RANGE_N.toList(), s.shadowRange) { s.shadowRange = it })
        k3.addView(Ui.choice(a, "Detail model (LOD)", Settings.MODEL_DETAIL_N.toList(), s.modelDetail) { s.modelDetail = it })
        k3.addView(Ui.choice(a, "Jarak objek", Settings.OBJECT_DISTANCE_N.toList(), s.objectDistance) { s.objectDistance = it })
        c.addView(k3)
        val k4 = Ui.card(a)
        k4.addView(Ui.h2(a, "Port"))
        k4.addView(Ui.sw(a, "Menu Port Settings di game", s.portMenu, "Halaman pengaturan milik port di menu game (tulisannya digambar oleh port).") { s.portMenu = it })
        k4.addView(Ui.sw(a, "Logo EX", s.exLogo, "Logo pengganti milik port jsp-vs-ex (gambar buatan port, bukan aset game).") { s.exLogo = it })
        c.addView(k4)
        val k5 = Ui.card(a)
        k5.addView(Ui.h2(a, "Shader cache"))
        k5.addView(Ui.sw(a, "Pipeline cache Vulkan", s.pipelineCache, "Menyimpan pipeline yang sudah dikompilasi agar stutter di sesi berikutnya berkurang.") { s.pipelineCache = it })
        val sz = a.paths.cache.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        k5.addView(Ui.p(a, "Ukuran cache: ${Util.mb(sz)}", Ui.DIM, 13f))
        k5.addView(Ui.btn(a, "Hapus shader cache") { a.confirm("Hapus shader cache?", "Pipeline akan dikompilasi ulang saat bermain (stutter sementara).") {
            a.paths.cache.listFiles()?.forEach { it.deleteRecursively() }; a.refresh() } })
        c.addView(k5)
        val k6 = Ui.card(a)
        k6.addView(Ui.h2(a, "Tidak tersedia di Android"))
        Settings.unavailable.forEach { (n, why) -> k6.addView(Ui.disabled(a, n, why)) }
        c.addView(k6)
        return c
    }

    fun diag(a: MainActivity): View {
        val c = Ui.col(a, 20)
        c.addView(Ui.h1(a, "Diagnostik"))
        val am = a.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val info = "Perangkat: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\nSoC: ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}\n" +
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nABI: ${Build.SUPPORTED_ABIS.joinToString()}\n" +
            "RAM: ${Util.mb(mi.totalMem)} total, ${Util.mb(mi.availMem)} tersedia\nGPU (uji terakhir): " +
            (a.drivers.resultFor("")?.optJSONObject("probe")?.let { "${it.optString("device")}, Vulkan ${it.optString("api_version")}, driver ${it.optString("driver_info")}" } ?: "belum diuji (halaman Driver GPU)")
        c.addView(Ui.card(a).apply { addView(Ui.h2(a, "Sistem")); addView(Ui.p(a, info, Ui.TEXT, 13f)) })
        val logs = (a.paths.logs.listFiles() ?: emptyArray()).filter { it.isFile }.sortedByDescending { it.lastModified() }
        val k = Ui.card(a)
        k.addView(Ui.h2(a, "Log sesi game (${logs.size})"))
        val r = Ui.row(a)
        r.addView(Ui.btn(a, "Ekspor semua log (.zip)") { a.createFile("jsx-logs-${Util.stamp()}.zip", "application/zip") { uri -> exportLogs(a, uri) } })
        r.addView(Ui.btn(a, "Hapus log") { a.confirm("Hapus semua log?", "") { logs.forEach { it.delete() }; a.refresh() } })
        k.addView(r)
        k.addView(Ui.dim(a, "Ekspor berisi log, hasil pemindaian (nama file dan ukuran, tanpa isi), hasil uji driver, dan info perangkat. Tidak ada data game."))
        logs.take(12).forEach { f ->
            k.addView(Ui.btn(a, "${f.name}  (${f.length() / 1024} KB)") { showLog(a, f) })
        }
        c.addView(k)
        return c
    }

    private fun showLog(a: MainActivity, f: File) {
        val txt = f.readLines().takeLast(400).joinToString("\n")
        val tv = Ui.p(a, txt, Ui.TEXT, 11f).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(24, 24, 24, 24) }
        android.app.AlertDialog.Builder(a).setTitle(f.name).setView(android.widget.ScrollView(a).apply { addView(tv) }).setPositiveButton("Tutup", null).show()
    }

    private fun exportLogs(a: MainActivity, uri: Uri) {
        a.async({
            a.contentResolver.openOutputStream(uri)!!.use { os ->
                ZipOutputStream(os.buffered()).use { z ->
                    fun put(name: String, f: File) { if (f.isFile) { z.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() } }
                    a.paths.logs.listFiles()?.forEach { put("logs/${it.name}", it) }
                    put("scan/last_scan.json", a.paths.scanJson)
                    put("scan/inventory.tsv", a.paths.inventory)
                    put("drivers/results.json", a.paths.driverResults)
                    z.putNextEntry(ZipEntry("device.txt"))
                    z.write("${Build.MANUFACTURER} ${Build.MODEL} ${Build.DEVICE}\n${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}\nAPI ${Build.VERSION.SDK_INT}\n${Build.FINGERPRINT}\n".toByteArray())
                    z.closeEntry()
                }
            }
        }) { r -> a.setStatus(if (r.isSuccess) "Log diekspor." else "Ekspor log gagal: ${r.exceptionOrNull()?.message}") }
    }
}
