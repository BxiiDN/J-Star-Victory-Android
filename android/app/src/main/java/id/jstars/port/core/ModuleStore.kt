package id.jstars.port.core

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Game modules (libjsx_game_<TITLE_ID>.so) made by tools/module/build_game_module.py on the player's PC from the
 * player's own EBOOT. Imported from a jsx-module-<TITLE_ID>.zip; checked against the scanned disc; kept in private
 * storage, read-only. The APK ships none.
 */
class ModuleStore(private val ctx: Context, private val paths: AppPaths) {
    data class Module(val dir: File, val info: JSONObject) {
        val titleId get() = info.optString("title_id")
        val so get() = File(dir, info.optString("so_name"))
        val eboot get() = File(dir, "EBOOT.elf")
    }

    fun installed(): List<Module> = (paths.modules.listFiles() ?: emptyArray()).mapNotNull { d ->
        val j = File(d, "module.json")
        if (j.isFile) Module(d, JSONObject(j.readText())) else null
    }

    fun forTitle(tid: String) = installed().firstOrNull { it.titleId == tid }

    /** Imports a module package; returns a list of problems (empty = installed). */
    fun import(uri: Uri, progress: (String) -> Unit): List<String> {
        val stage = File(paths.modules, ".import").apply { deleteRecursively(); mkdirs() }
        val problems = ArrayList<String>()
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            ZipInputStream(ins.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name.replace('\\', '/')
                    val target = when {
                        name == "module.json" -> File(stage, "module.json")
                        name.startsWith("lib/arm64-v8a/") && name.endsWith(".so") -> File(stage, name.substringAfterLast('/'))
                        name == "eboot/EBOOT.elf" -> File(stage, "EBOOT.elf")
                        else -> null
                    } ?: continue
                    progress("Mengekstrak ${target.name}…")
                    target.outputStream().use { z.copyTo(it, 1 shl 20) }
                }
            }
        } ?: return listOf("Tidak bisa membuka file.")
        val mj = File(stage, "module.json")
        if (!mj.isFile) return listOf("module.json tidak ada: ini bukan paket modul dari build_game_module.py.")
        val info = JSONObject(mj.readText())
        if (info.optString("kind") != "jsx-game-module") problems += "kind bukan jsx-game-module."
        if (info.optInt("host_api") != HOST_API) problems += "Versi ABI host ${info.optInt("host_api")} ≠ $HOST_API: bangun ulang modul dengan versi alat yang sama dengan APK ini."
        if (info.optString("abi") != "arm64-v8a") problems += "ABI ${info.optString("abi")} bukan arm64-v8a."
        val so = File(stage, info.optString("so_name"))
        if (!so.isFile) problems += "Library ${info.optString("so_name")} tidak ada di paket."
        else {
            progress("Memeriksa SHA-256 library…")
            val sha = Util.sha256(so)
            if (!sha.equals(info.optString("so_sha256"), true)) problems += "SHA-256 library tidak cocok dengan module.json (paket rusak)."
            val head = so.inputStream().use { val b = ByteArray(20); it.read(b); b }
            if (!(head[0] == 0x7f.toByte() && head[1] == 'E'.code.toByte() && head[4] == 2.toByte() && head[18] == 0xB7.toByte()))
                problems += "Library bukan ELF AArch64."
        }
        val elf = File(stage, "EBOOT.elf")
        if (elf.isFile) {
            progress("Memeriksa EBOOT.elf…")
            if (!Util.sha256(elf).equals(info.optString("eboot_sha256"), true)) problems += "EBOOT.elf di paket tidak sama dengan yang dipakai saat membangun modul."
        }
        if (problems.isNotEmpty()) { stage.deleteRecursively(); return problems }
        val dest = paths.module(info.optString("title_id"))
        dest.deleteRecursively()
        stage.renameTo(dest)
        dest.listFiles()?.forEach { it.setReadOnly() }
        return emptyList()
    }

    /** Problems that stop this module from running the scanned disc. */
    fun check(m: Module, scan: JSONObject?): List<String> {
        val out = ArrayList<String>()
        if (scan == null) { out += "Folder game belum dipindai."; return out }
        if (m.titleId != scan.optString("title_id")) out += "Modul untuk ${m.titleId}, folder game ${scan.optString("title_id")}."
        val self = m.info.optString("eboot_self_sha256")
        if (self.isNotEmpty() && !self.equals(scan.optString("eboot_self_sha256"), true))
            out += "Modul dibangun dari EBOOT disc lain (hash EBOOT.BIN berbeda)."
        if (!m.so.isFile) out += "Library modul hilang."
        if (!m.eboot.isFile && scan.optString("eboot_elf_sha256").let { it.isEmpty() || !it.equals(m.info.optString("eboot_sha256"), true) })
            out += "EBOOT.elf hasil dekripsi tidak tersedia (tidak ada di paket modul maupun di folder game)."
        return out
    }

    companion object { const val HOST_API = 1 }
}
