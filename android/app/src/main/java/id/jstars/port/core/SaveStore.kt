package id.jstars.port.core

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Saves made by the GAME'S OWN save system (cellSaveData), stored per profile in
 * <profile>/dev_hdd0/home/00000001/savedata/<TITLE_ID…>/ — the layout of a PS3 and of RPCS3. The launcher only
 * manages those folders (profiles, backup, restore, import, export, community downloads). There are no save states.
 */
class SaveStore(private val ctx: Context, private val paths: AppPaths) {
    data class Save(val dir: File, val sfo: Map<String, String>, val bytes: Long, val mtime: Long) {
        val title get() = sfo["TITLE"] ?: dir.name
        val subtitle get() = sfo["SUB_TITLE"] ?: ""
        val detail get() = sfo["DETAIL"] ?: ""
    }

    data class Incoming(val dirs: Map<String, Map<String, ByteArray>>) {
        /** Save folder name -> PARAM.SFO fields */
        val sfos: Map<String, Map<String, String>> get() = dirs.mapValues { (_, f) -> f["PARAM.SFO"]?.let { Sfo.parse(it) } ?: emptyMap() }
    }

    data class Verdict(val ok: Boolean, val lines: List<String>)

    fun profiles(): List<String> = (paths.profiles.listFiles() ?: emptyArray()).filter { it.isDirectory }.map { it.name }.sorted()
        .ifEmpty { listOf("Utama").also { paths.savedata("Utama").mkdirs() } }

    fun createProfile(name: String) = paths.savedata(name).mkdirs()

    fun saves(profile: String): List<Save> = (paths.savedata(profile).listFiles() ?: emptyArray()).filter { it.isDirectory }.map { d ->
        val sfo = File(d, "PARAM.SFO").let { if (it.isFile) Sfo.parse(it.readBytes()) else emptyMap() }
        val files = d.walkTopDown().filter { it.isFile }.toList()
        Save(d, sfo, files.sumOf { it.length() }, files.maxOfOrNull { it.lastModified() } ?: d.lastModified())
    }.sortedByDescending { it.mtime }

    // ---- zip helpers ----
    private fun zipDir(src: File, out: OutputStream) = ZipOutputStream(out.buffered()).use { z ->
        src.walkTopDown().filter { it.isFile }.forEach { f ->
            z.putNextEntry(ZipEntry(f.relativeTo(src).path.replace('\\', '/')))
            f.inputStream().use { it.copyTo(z) }
            z.closeEntry()
        }
    }

    /** Reads a save archive into memory (saves are small) as folder -> file -> bytes. Accepts savedata/<dir>/…,
     *  <dir>/… or the files of one save at the root (then named after SAVEDATA_DIRECTORY). */
    fun readArchive(ins: InputStream, limitBytes: Long = 256L shl 20): Incoming {
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(ins.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val n = e.name.replace('\\', '/').trimStart('/')
                if (n.split('/').any { it == ".." }) continue
                val b = z.readBytes(); total += b.size
                if (total > limitBytes) throw IllegalArgumentException("Arsip lebih dari ${limitBytes shr 20} MB: bukan save PS3 biasa.")
                files[n] = b
            }
        }
        val dirs = LinkedHashMap<String, MutableMap<String, ByteArray>>()
        for ((n, b) in files) {
            val parts = n.split('/').toMutableList()
            val i = parts.indexOfFirst { it.equals("savedata", true) }
            if (i >= 0) repeat(i + 1) { parts.removeAt(0) }
            if (parts.size == 1) {
                // a single save at the root: its folder name comes from PARAM.SFO
                dirs.getOrPut("") { LinkedHashMap() }[parts[0]] = b
            } else {
                dirs.getOrPut(parts[parts.size - 2]) { LinkedHashMap() }[parts.last()] = b
            }
        }
        dirs[""]?.let { root ->
            dirs.remove("")
            val name = root["PARAM.SFO"]?.let { Sfo.parse(it)["SAVEDATA_DIRECTORY"] }
            if (!name.isNullOrEmpty()) dirs[name] = root
        }
        return Incoming(dirs)
    }

    /** Checks an incoming save set against the scanned disc; says plainly what is known and what is not. */
    fun verdict(inc: Incoming, titleId: String): Verdict {
        val lines = ArrayList<String>()
        var ok = true
        if (inc.dirs.isEmpty()) return Verdict(false, listOf("Tidak ada folder save (folder dengan PARAM.SFO) di arsip."))
        for ((name, files) in inc.dirs) {
            val sfo = files["PARAM.SFO"]?.let { Sfo.parse(it) }
            if (sfo == null || sfo.isEmpty()) { lines += "✗ $name: tidak ada PARAM.SFO yang valid."; ok = false; continue }
            if (sfo["CATEGORY"] != null && sfo["CATEGORY"] != "SD") lines += "! $name: CATEGORY=${sfo["CATEGORY"]} (save = SD)."
            val dirName = sfo["SAVEDATA_DIRECTORY"] ?: name
            when {
                titleId.isNotEmpty() && dirName.startsWith(titleId) -> lines += "✓ $dirName: untuk $titleId (\"${sfo["TITLE"] ?: ""}\")."
                dirName.startsWith("BLUS31519") || dirName.startsWith("BLES02136") -> {
                    lines += "✗ $dirName: save region lain (${dirName.take(9)}); game $titleId tidak akan melihatnya. Tidak diubah otomatis."
                    ok = false
                }
                else -> { lines += "✗ $dirName: bukan save J-Stars Victory VS+."; ok = false }
            }
            if (files.containsKey("PARAM.PFD"))
                lines += "! $dirName: ada PARAM.PFD. Save dari konsol PS3 asli terenkripsi dan tidak bisa dibaca port ini; save dari RPCS3/jsp-vs-ex dibaca apa adanya. Kecocokan baru pasti setelah game memuatnya."
        }
        return Verdict(ok, lines)
    }

    /** Backs the profile up first, then writes the incoming folders (replacing folders of the same name). */
    fun install(inc: Incoming, profile: String): File {
        val bak = backup(profile, "sebelum-impor")
        val sd = paths.savedata(profile).apply { mkdirs() }
        for ((name, files) in inc.dirs) {
            val d = File(sd, Util.safeName(name))
            d.deleteRecursively(); d.mkdirs()
            files.forEach { (fn, b) -> File(d, Util.safeName(fn)).writeBytes(b) }
        }
        return bak
    }

    fun backup(profile: String, why: String = "manual"): File {
        paths.backups.mkdirs()
        val f = File(paths.backups, "${Util.safeName(profile)}_${Util.stamp()}_$why.zip")
        f.outputStream().use { zipDir(paths.savedata(profile).apply { mkdirs() }, it) }
        return f
    }

    fun backups(): List<File> = (paths.backups.listFiles() ?: emptyArray()).filter { it.name.endsWith(".zip") }.sortedByDescending { it.lastModified() }

    fun restore(zip: File, profile: String): File {
        val bak = backup(profile, "sebelum-restore")
        val sd = paths.savedata(profile)
        sd.deleteRecursively(); sd.mkdirs()
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory || e.name.split('/').any { it == ".." }) continue
                val t = File(sd, e.name); t.parentFile?.mkdirs()
                t.outputStream().use { z.copyTo(it) }
            }
        }
        return bak
    }

    fun exportTo(profile: String, uri: Uri) = ctx.contentResolver.openOutputStream(uri)?.use { zipDir(paths.savedata(profile), it) }

    fun importFrom(uri: Uri): Incoming = ctx.contentResolver.openInputStream(uri)!!.use { readArchive(it) }

    // ---- community saves: a catalog (JSON) or a direct URL the player enters. No built-in catalog. ----
    data class CatalogItem(val name: String, val url: String, val sha256: String, val titleId: String, val description: String, val author: String)

    fun fetchCatalog(url: String): List<CatalogItem> {
        val j = String(download(url, 2L shl 20).first, Charsets.UTF_8)
        val arr = if (j.trimStart().startsWith("[")) JSONArray(j) else JSONObject(j).getJSONArray("saves")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            CatalogItem(o.optString("name"), o.getString("url"), o.optString("sha256"), o.optString("title_id"),
                        o.optString("description"), o.optString("author"))
        }
    }

    /** Downloads (https only), returns bytes and their SHA-256. */
    fun download(url: String, limit: Long = 256L shl 20): Pair<ByteArray, String> {
        require(url.startsWith("https://")) { "Hanya URL https:// yang diterima." }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "JSXPort-SaveDownloader")
        c.instanceFollowRedirects = true
        if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
        val md = MessageDigest.getInstance("SHA-256")
        val out = java.io.ByteArrayOutputStream()
        c.inputStream.use { ins ->
            val buf = ByteArray(65536)
            while (true) {
                val n = ins.read(buf); if (n < 0) break
                out.write(buf, 0, n); md.update(buf, 0, n)
                if (out.size() > limit) throw IllegalStateException("Unduhan melebihi ${limit shr 20} MB.")
            }
        }
        return out.toByteArray() to md.digest().joinToString("") { "%02x".format(it) }
    }
}
