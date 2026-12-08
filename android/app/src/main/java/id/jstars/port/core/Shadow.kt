package id.jstars.port.core

import java.io.File
import java.io.RandomAccessFile

/**
 * The game folder as the game sees it: a mirror in private storage with the real directory tree and SPARSE files of the
 * real sizes (no data, no storage used), so stat/opendir/readdir work unchanged. Every open() of a file under it is
 * served by the native host with a read-only descriptor of the real file through the Storage Access Framework
 * (native/module/jsx_module_glue.c). The game folder is never copied or written.
 */
object Shadow {
    fun build(root: File, files: List<GameScanner.Entry>, progress: (Int, Int) -> Unit = { _, _ -> }) {
        root.deleteRecursively()
        root.mkdirs()
        files.forEachIndexed { i, e ->
            val f = File(root, e.rel)
            if (e.isDir) f.mkdirs()
            else {
                f.parentFile?.mkdirs()
                RandomAccessFile(f, "rw").use { it.setLength(e.size) }
            }
            if (i % 500 == 0) progress(i, files.size)
        }
        File(root, ".jsx_shadow").writeText("mirror of the player's game folder; sparse files, no game data\n")
    }

    /** Disk blocks the mirror really uses (should be ~0 for sparse files). */
    fun allocatedBytes(root: File): Long = root.walkTopDown().filter { it.isFile }.sumOf {
        try { android.system.Os.stat(it.path).st_blocks * 512L } catch (e: Exception) { 0L }
    }
}
