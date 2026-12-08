package id.jstars.port.core

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Scans the game folder the player picked (Storage Access Framework, read-only) and identifies the disc:
 * PARAM.SFO (title id, version), the encrypted EBOOT.BIN by SHA-256 against the known 1.00 discs, an optional
 * decrypted EBOOT.elf, and an inventory of every file (relative path, size) that the shadow tree and later scans use.
 * Nothing in the folder is written.
 */
class GameScanner(private val ctx: Context, private val tree: Uri) {
    data class Entry(val rel: String, val docId: String, val size: Long, val isDir: Boolean, val mtime: Long)

    enum class Level { OK, WARN, FAIL }
    data class Check(val level: Level, val what: String, val detail: String)

    data class Result(
        val discRel: String?,               // folder (relative to the picked root) that holds PS3_GAME
        val sfo: Map<String, String>,
        val titleId: String,
        val edition: String,
        val region: String,
        val supported: Boolean,
        val appVer: String,
        val ebootSelfSha: String,
        val knownBuild: Editions.Build?,
        val ebootElfRel: String?,
        val ebootElfSha: String,
        val files: List<Entry>,
        val totalBytes: Long,
        val checks: List<Check>,
        val scannedAt: Long,
    ) {
        val ok get() = checks.none { it.level == Level.FAIL }
    }

    private val cr: ContentResolver = ctx.contentResolver

    private fun children(docId: String): List<Triple<String, String, Array<Any?>>> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                           DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
                           DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val out = ArrayList<Triple<String, String, Array<Any?>>>()
        cr.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += Triple(c.getString(0), c.getString(1) ?: "?",
                              arrayOf(c.getString(2), if (c.isNull(3)) 0L else c.getLong(3), if (c.isNull(4)) 0L else c.getLong(4)))
            }
        }
        return out
    }

    /** Every file and folder under the picked root (depth-first), relative paths with '/'. */
    fun walk(progress: (Int) -> Unit = {}): List<Entry> {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val out = ArrayList<Entry>()
        val stack = ArrayDeque<Pair<String, String>>()
        stack.addLast(root to "")
        while (stack.isNotEmpty()) {
            val (id, rel) = stack.removeLast()
            for ((cid, name, meta) in children(id)) {
                val r = if (rel.isEmpty()) name else "$rel/$name"
                val dir = meta[0] == DocumentsContract.Document.MIME_TYPE_DIR
                out += Entry(r, cid, meta[1] as Long, dir, meta[2] as Long)
                if (dir) stack.addLast(cid to r)
                if (out.size % 200 == 0) progress(out.size)
            }
        }
        return out.sortedBy { it.rel }
    }

    fun docUri(docId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)

    private fun readAll(e: Entry): ByteArray = cr.openInputStream(docUri(e.docId))!!.use { it.readBytes() }
    private fun sha(e: Entry): String = cr.openInputStream(docUri(e.docId))!!.use { Util.sha256(it) }

    fun scan(editions: Editions, progress: (String) -> Unit = {}): Result {
        progress("Membaca daftar file…")
        val files = walk { n -> progress("Membaca daftar file… $n") }
        val byRel = files.associateBy { it.rel.lowercase() }
        val checks = ArrayList<Check>()
        // The disc folder: the picked folder itself, or a folder up to two levels below it, that holds PS3_GAME/PARAM.SFO.
        val sfoEntry = files.filter { it.rel.lowercase().endsWith("ps3_game/param.sfo") && it.rel.count { c -> c == '/' } <= 3 }
            .minByOrNull { it.rel.length }
        val discRel = sfoEntry?.rel?.dropLast("PS3_GAME/PARAM.SFO".length)?.trimEnd('/')
        fun under(p: String) = if (discRel.isNullOrEmpty()) p else "$discRel/$p"

        if (sfoEntry == null) {
            checks += Check(Level.FAIL, "PS3_GAME/PARAM.SFO", "tidak ditemukan. Pilih folder yang berisi PS3_GAME (folder disc hasil salinan Anda sendiri).")
            return Result(null, emptyMap(), "", "", "", false, "", "", null, null, "", files, files.sumOf { it.size }, checks, System.currentTimeMillis())
        }
        val sfo = Sfo.parse(readAll(sfoEntry))
        val tid = sfo["TITLE_ID"] ?: ""
        val title = editions.titles[tid]
        checks += Check(Level.OK, "PARAM.SFO", "${sfo["TITLE"] ?: "?"} — $tid, versi ${sfo["APP_VER"] ?: sfo["VERSION"] ?: "?"}")
        when {
            title == null -> checks += Check(Level.FAIL, "Edisi", "TITLE_ID $tid tidak dikenal. Yang didukung: J-Stars Victory VS+ disc US (BLUS31519) dan EU (BLES02136).")
            !title.supported -> checks += Check(Level.FAIL, "Edisi", "${title.edition} ($tid): ${title.note}")
            else -> checks += Check(Level.OK, "Edisi", "${title.edition}, ${title.region} ($tid)")
        }
        if (sfo["CATEGORY"] != null && sfo["CATEGORY"] != "DG")
            checks += Check(Level.WARN, "Kategori", "CATEGORY=${sfo["CATEGORY"]} (disc = DG). Versi digital/HDD belum diuji oleh port ini.")

        val bin = byRel[under("PS3_GAME/USRDIR/EBOOT.BIN").lowercase()]
        var selfSha = ""
        var known: Editions.Build? = null
        if (bin == null) {
            checks += Check(Level.FAIL, "EBOOT.BIN", "PS3_GAME/USRDIR/EBOOT.BIN tidak ada.")
        } else {
            progress("Menghitung SHA-256 EBOOT.BIN…")
            selfSha = sha(bin)
            known = editions.bySelf(selfSha)
            checks += when {
                known == null -> Check(Level.FAIL, "EBOOT.BIN", "SHA-256 $selfSha bukan EBOOT disc 1.00 yang dikenal (berubah, rusak, atau edisi lain). Hook port terikat ke alamat program 1.00.")
                known.titleId != tid -> Check(Level.FAIL, "EBOOT.BIN", "EBOOT dari disc ${known.titleId} (${known.region}) tetapi PARAM.SFO menyebut $tid.")
                else -> Check(Level.OK, "EBOOT.BIN", "disc ${known.region} ${known.appVer} (${known.titleId}), hash cocok.")
            }
        }
        // A decrypted EBOOT.elf the player put beside it (optional: the game module package can carry it instead).
        val elf = files.firstOrNull { !it.isDir && it.rel.equals(under("PS3_GAME/USRDIR/EBOOT.elf"), true) }
            ?: files.firstOrNull { !it.isDir && it.rel.substringAfterLast('/').equals("EBOOT.elf", true) }
        var elfSha = ""
        if (elf != null) {
            progress("Menghitung SHA-256 EBOOT.elf…")
            elfSha = sha(elf)
            val k = editions.byElf(elfSha)
            checks += if (k != null && k.titleId == tid) Check(Level.OK, "EBOOT.elf", "${elf.rel}: hasil dekripsi yang dikenal (${k.region} ${k.appVer}).")
                      else Check(Level.WARN, "EBOOT.elf", "${elf.rel}: SHA-256 $elfSha tidak dikenal; tidak dipakai.")
        }
        val usr = files.filter { !it.isDir && it.rel.startsWith(under("PS3_GAME/USRDIR/"), true) }
        val usrBytes = usr.sumOf { it.size }
        checks += if (usr.size < 3) Check(Level.FAIL, "USRDIR", "hanya ${usr.size} file: data game tidak lengkap.")
                  else Check(Level.OK, "USRDIR", "${usr.size} file, ${Util.mb(usrBytes)}")
        if (byRel[under("PS3_DISC.SFB").lowercase()] == null)
            checks += Check(Level.WARN, "PS3_DISC.SFB", "tidak ada (biasa untuk salinan folder; tidak dibutuhkan port).")
        val empty = usr.filter { it.size == 0L }
        if (empty.isNotEmpty()) checks += Check(Level.WARN, "File kosong", "${empty.size} file berukuran 0: ${empty.take(5).joinToString { it.rel }}")

        return Result(discRel, sfo, tid, title?.edition ?: "tidak dikenal", known?.region ?: title?.region ?: "",
                      title?.supported == true, sfo["APP_VER"] ?: "", selfSha, known,
                      elf?.rel, elfSha, files, files.sumOf { it.size }, checks, System.currentTimeMillis())
    }

    companion object {
        /** Compares a new scan with the inventory of the last good one: missing files and changed sizes. */
        fun diff(old: List<Entry>, new: List<Entry>): List<Check> {
            val n = new.associateBy { it.rel }
            val out = ArrayList<Check>()
            val missing = old.filter { !it.isDir && n[it.rel] == null }
            val changed = old.filter { !it.isDir && n[it.rel] != null && n[it.rel]!!.size != it.size }
            if (missing.isNotEmpty()) out += Check(Level.FAIL, "Hilang sejak pemindaian terakhir",
                "${missing.size} file: " + missing.take(8).joinToString { it.rel } + if (missing.size > 8) " …" else "")
            if (changed.isNotEmpty()) out += Check(Level.WARN, "Ukuran berubah",
                "${changed.size} file: " + changed.take(8).joinToString { "${it.rel} (${it.size} → ${n[it.rel]!!.size})" })
            return out
        }

        fun saveInventory(f: File, files: List<Entry>) {
            f.parentFile?.mkdirs()
            f.bufferedWriter().use { w -> files.forEach { w.write("${it.rel}\t${it.size}\t${if (it.isDir) 1 else 0}\t${it.docId}\t${it.mtime}\n") } }
        }

        fun loadInventory(f: File): List<Entry> = if (!f.isFile) emptyList() else f.readLines().mapNotNull { l ->
            val p = l.split('\t')
            if (p.size < 5) null else Entry(p[0], p[3], p[1].toLong(), p[2] == "1", p[4].toLong())
        }

        fun resultJson(r: Result): JSONObject = JSONObject().apply {
            put("disc_rel", r.discRel ?: JSONObject.NULL); put("title_id", r.titleId); put("edition", r.edition)
            put("region", r.region); put("supported", r.supported); put("app_ver", r.appVer)
            put("eboot_self_sha256", r.ebootSelfSha); put("known_build", r.knownBuild != null)
            put("eboot_elf_rel", r.ebootElfRel ?: JSONObject.NULL); put("eboot_elf_sha256", r.ebootElfSha)
            put("files", r.files.size); put("total_bytes", r.totalBytes); put("scanned_at", r.scannedAt)
            put("title", r.sfo["TITLE"] ?: "")
            put("checks", JSONArray().apply { r.checks.forEach { put(JSONObject().put("level", it.level.name).put("what", it.what).put("detail", it.detail)) } })
        }
    }
}
