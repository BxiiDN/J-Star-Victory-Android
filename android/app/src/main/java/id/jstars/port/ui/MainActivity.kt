package id.jstars.port.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import id.jstars.port.core.AppPaths
import id.jstars.port.core.DriverStore
import id.jstars.port.core.Editions
import id.jstars.port.core.GameScanner
import id.jstars.port.core.ModuleStore
import id.jstars.port.core.SaveStore
import id.jstars.port.core.Settings
import id.jstars.port.core.Shadow
import id.jstars.port.game.ControlLayout
import id.jstars.port.game.GameActivity
import id.jstars.port.probe.ProbeActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** The launcher: one landscape activity, a navigation rail on the left and the selected page on the right. */
class MainActivity : Activity() {
    lateinit var paths: AppPaths
    lateinit var settings: Settings
    lateinit var editions: Editions
    lateinit var modules: ModuleStore
    lateinit var drivers: DriverStore
    lateinit var saves: SaveStore
    private val bg = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var content: ScrollView
    private lateinit var status: TextView
    private val navButtons = LinkedHashMap<String, TextView>()
    var page = "home"; private set
    var scanning = false; private set
    private val results = HashMap<Int, (Int, Intent?) -> Unit>()
    private var nextReq = 100

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        paths = AppPaths(this); settings = Settings(this); editions = Editions(this)
        modules = ModuleStore(this, paths); drivers = DriverStore(this, paths); saves = SaveStore(this, paths)
        window.decorView.setBackgroundColor(Ui.BG)
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val rail = Ui.col(this, 8).apply { setBackgroundColor(0xFF0E1016.toInt()); layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 168), -1) }
        rail.addView(TextView(this).apply { text = "JSX Port"; textSize = 20f; setTextColor(Ui.ACCENT); setPadding(16, 16, 16, 24) })
        for ((k, label) in listOf("home" to "Beranda", "files" to "File game", "module" to "Modul game", "gfx" to "Grafis",
                                  "controls" to "Kontrol", "saves" to "Save", "drivers" to "Driver GPU", "diag" to "Diagnostik")) {
            val t = TextView(this).apply {
                text = label; textSize = 16f; setPadding(24, 22, 16, 22); setTextColor(Ui.TEXT)
                setOnClickListener { show(k) }
            }
            navButtons[k] = t; rail.addView(t)
        }
        rail.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        status = Ui.dim(this, "").apply { setPadding(16, 8, 8, 16) }
        rail.addView(status)
        root.addView(rail)
        content = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(0, -1, 1f); isFillViewport = true }
        root.addView(content)
        setContentView(root)
        extractPortArt()
        checkDriverTrial()
        show("home")
        if (settings.gameTree.isNotEmpty()) scan()     // scan on every launcher start
    }

    override fun onResume() {
        super.onResume()
        checkDriverTrial()
        checkExit()
    }

    // ---- navigation ----
    fun show(p: String) {
        page = p
        navButtons.forEach { (k, v) -> v.setBackgroundColor(if (k == p) 0xFF262C3A.toInt() else 0); v.setTextColor(if (k == p) Ui.ACCENT else Ui.TEXT) }
        val v: View = when (p) {
            "home" -> Pages.home(this); "files" -> Pages.files(this); "module" -> Pages.module(this); "gfx" -> Pages.graphics(this)
            "controls" -> ControlsPage.build(this); "saves" -> SavesPage.build(this); "drivers" -> DriversPage.build(this)
            else -> Pages.diag(this)
        }
        content.removeAllViews()
        content.addView(v)
    }
    fun refresh() = show(page)
    fun setStatus(s: String) = ui.post { status.text = s }

    fun <T> async(work: () -> T, done: (Result<T>) -> Unit) {
        bg.execute { val r = runCatching(work); ui.post { done(r) } }
    }

    fun alert(title: String, msg: CharSequence) = AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    fun confirm(title: String, msg: CharSequence, yes: String = "Lanjut", then: () -> Unit) =
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> then() }.setNegativeButton("Batal", null).show()

    fun forResult(i: Intent, cb: (Int, Intent?) -> Unit) { val r = nextReq++; results[r] = cb; startActivityForResult(i, r) }
    @Deprecated("framework API") override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        results.remove(req)?.invoke(res, data)
    }

    fun pickFile(mime: String = "*/*", cb: (Uri) -> Unit) = forResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime)) { r, d ->
        if (r == RESULT_OK) d?.data?.let(cb)
    }
    fun createFile(name: String, mime: String, cb: (Uri) -> Unit) = forResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name)) { r, d ->
        if (r == RESULT_OK) d?.data?.let(cb)
    }

    // ---- game folder ----
    fun pickGameFolder() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        // start in /storage/emulated/0/J-StarVic when it exists
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:J-StarVic"))
        forResult(i) { r, d ->
            val uri = d?.data ?: return@forResult
            if (r != RESULT_OK) return@forResult
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)   // read only, kept across restarts
            settings.gameTree = uri.toString()
            scan()
        }
    }

    fun lastScan(): JSONObject? = if (paths.scanJson.isFile) JSONObject(paths.scanJson.readText()) else null

    fun scan() {
        if (scanning || settings.gameTree.isEmpty()) return
        val tree = Uri.parse(settings.gameTree)
        if (contentResolver.persistedUriPermissions.none { it.uri == tree && it.isReadPermission }) {
            setStatus("Izin folder game hilang: pilih ulang folder."); return
        }
        scanning = true
        setStatus("Memindai folder game…")
        refresh()
        async({
            val sc = GameScanner(this, tree)
            val r = sc.scan(editions) { setStatus(it) }
            val old = GameScanner.loadInventory(paths.inventory)
            val diff = if (old.isNotEmpty() && r.titleId.isNotEmpty() && lastScan()?.optString("title_id") == r.titleId) GameScanner.diff(old, r.files) else emptyList()
            val all = r.copy(checks = r.checks + diff)
            if (all.ok) {
                setStatus("Menyiapkan mirror (file sparse, tanpa menyalin data)…")
                GameScanner.saveInventory(paths.inventory, r.files)
                Shadow.build(paths.shadow, r.files) { i, n -> setStatus("Mirror: $i / $n") }
            }
            paths.scanJson.writeText(GameScanner.resultJson(all).toString(1))
            all
        }) { res ->
            scanning = false
            res.onSuccess { setStatus(if (it.ok) "Folder game siap: ${it.edition} ${it.region}" else "Folder game bermasalah — lihat File game") }
               .onFailure { setStatus("Pemindaian gagal: ${it.message}") }
            refresh()
        }
    }

    // ---- port art (our own, from the APK assets) ----
    private fun extractPortArt() {
        val ver = File(paths.portArt, ".version")
        val want = packageManager.getPackageInfo(packageName, 0).longVersionCode.toString()
        if (ver.isFile && ver.readText() == want) return
        assets.list("port_art")?.forEach { n -> assets.open("port_art/$n").use { i -> File(paths.portArt, n).outputStream().use { i.copyTo(it) } } }
        ver.writeText(want)
    }

    // ---- driver trial and game exit ----
    private fun checkDriverTrial() {
        val failed = drivers.failedTrial() ?: return
        if (File(paths.files, "launch/running").exists() && isGameRunning()) return
        drivers.putResult(failed, "trial", JSONObject().put("ok", false).put("note", "game process ended before the first frame"))
        drivers.clearTrial()
        if (settings.driver == failed) settings.driver = ""
        alert("Driver dikembalikan ke bawaan",
            "Game dengan driver \"${drivers.byId(failed).label}\" berhenti sebelum frame pertama tampil. Driver bawaan sistem dipakai lagi. Log ada di Diagnostik.")
    }

    private fun isGameRunning(): Boolean =
        (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).runningAppProcesses?.any { it.processName.endsWith(":game") } == true

    private fun checkExit() {
        val f = File(paths.files, "launch/exit_code")
        if (!f.isFile) return
        val rc = f.readText().trim()
        f.delete()
        File(paths.files, "launch/running").delete()
        if (paths.trialMarker.isFile && paths.trialMarker.readText().trim() == "ok") {
            drivers.putResult(settings.driver, "trial", JSONObject().put("ok", true)); drivers.clearTrial()
        }
        if (rc != "0") alert("Game selesai dengan kode $rc", "Kode bukan 0 berarti game berhenti karena kesalahan. Buka Diagnostik untuk log sesi.")
    }

    /** Everything the game process needs, checked; returns problems or starts GameActivity. */
    fun launch(cont: Boolean) {
        val scan = lastScan()
        val problems = ArrayList<String>()
        if (scan == null) problems += "Pilih dan pindai folder game dulu (File game)."
        else if (scan.optJSONArray("checks")?.let { a -> (0 until a.length()).any { a.getJSONObject(it).getString("level") == "FAIL" } } == true)
            problems += "Pemeriksaan folder game gagal (File game)."
        val mod = scan?.let { modules.forTitle(it.optString("title_id")) }
        if (scan != null && mod == null) problems += "Belum ada modul game untuk ${scan.optString("title_id")}. Bangun di PC dari EBOOT Anda lalu impor (Modul game)."
        if (mod != null) problems += modules.check(mod, scan)
        if (problems.isNotEmpty()) { alert("Belum bisa main", problems.joinToString("\n• ", "• ")); return }
        mod!!; scan!!
        val tree = Uri.parse(settings.gameTree)
        val discRel = if (scan.isNull("disc_rel")) "" else scan.optString("disc_rel")
        val disc = if (discRel.isEmpty()) paths.shadow.path else File(paths.shadow, discRel).path
        // a decrypted EBOOT.elf the player put in the game folder is read through the mirror like every other file
        val eboot = if (mod.eboot.isFile) mod.eboot.path else File(paths.shadow, scan.optString("eboot_elf_rel")).path
        val profile = paths.profileDir(settings.profile).apply { mkdirs() }
        val drv = drivers.byId(settings.driver)
        val launchDir = File(paths.files, "launch").apply { mkdirs() }
        val layout = File(paths.controls, "${settings.layout}.json").let { if (it.isFile) it.readText() else (ControlLayout.templates[settings.layout] ?: ControlLayout.templates.getValue("arena"))().toJson().toString() }
        val spec = JSONObject()
            .put("module", mod.so.path)
            .put("argv", JSONArray(listOf(mod.so.name, eboot, "--disc", disc, "--hdd0", File(profile, "dev_hdd0").path)))
            .put("env", JSONArray(settings.gameEnv(paths).toList()))
            .put("paths", JSONArray(listOf(paths.shadow.path, disc, profile.path, paths.cache.path, paths.logs.path, eboot,
                                           mod.titleId, paths.trialMarker.path)))
            .put("gfx", JSONArray(settings.gfxArray().toList()))
            .put("driver_dir", drv.dir?.path ?: "").put("driver_name", drv.lib).put("driver_label", drv.label)
            .put("tmp_dir", paths.tmp.path).put("tree", tree.toString()).put("inventory", paths.inventory.path)
            .put("layout", layout).put("left_handed", settings.leftHanded).put("touch_auto", settings.touchAuto)
            .put("perf_overlay", settings.perfOverlay).put("exit_file", File(launchDir, "exit_code").path).put("continue", cont)
        val sf = File(launchDir, "spec.json"); sf.writeText(spec.toString())
        if (!drv.builtIn) drivers.beginTrial(drv.id) else drivers.clearTrial()
        File(launchDir, "running").writeText("1")
        settings.lastPlayed = System.currentTimeMillis()
        startActivity(Intent(this, GameActivity::class.java).putExtra("spec", sf.path))
    }

    /** Runs a driver probe or benchmark in the :probe process. */
    fun probe(d: DriverStore.Driver, bench: Boolean, done: (JSONObject) -> Unit) {
        val out = File(cacheDir, "probe-${System.nanoTime()}.json")
        val i = Intent(this, ProbeActivity::class.java).putExtra("mode", if (bench) "bench" else "probe").putExtra("out", out.path)
            .putExtra("driver_dir", d.dir?.path ?: "").putExtra("driver_name", d.lib).putExtra("frames", 300).putExtra("iters", 48)
        forResult(i) { _, _ ->
            // the result file is written before the probe process ends; give a crashed process a moment to be noticed
            ui.postDelayed({
                val r = if (out.isFile) JSONObject(out.readText())
                        else JSONObject().put("ok", false).put("stage", if (File(out.path + ".started").isFile) "crash" else "start")
                            .put("error", "proses uji berhenti tanpa hasil (driver crash)")
                out.delete(); File(out.path + ".started").delete()
                drivers.putResult(d.id, if (bench) "bench" else "probe", r)
                done(r)
            }, 400)
        }
    }

    fun gravityCenter(v: View) = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER).also { v.layoutParams = it }
}
