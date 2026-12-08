package id.jstars.port.core

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Util {
    fun sha256(input: InputStream, progress: ((Long) -> Unit)? = null): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 20)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
            total += n
            progress?.invoke(total)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(f: File): String = f.inputStream().use { sha256(it) }

    fun stamp(t: Long = System.currentTimeMillis()): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(t))
    fun human(t: Long): String = SimpleDateFormat("d MMM yyyy HH:mm", Locale("id", "ID")).format(Date(t))
    fun mb(bytes: Long): String = if (bytes >= 1 shl 30) "%.2f GB".format(bytes / 1073741824.0) else "%.1f MB".format(bytes / 1048576.0)

    /** A path component safe for a folder name. */
    fun safeName(s: String): String = s.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifEmpty { "x" }
}

/** PARAM.SFO reader (key table, data table, 16-byte entries; strings are UTF-8, NUL-terminated). */
object Sfo {
    fun parse(d: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (d.size < 20 || d[0] != 0.toByte() || d[1] != 'P'.code.toByte() || d[2] != 'S'.code.toByte() || d[3] != 'F'.code.toByte()) return out
        fun u32(o: Int) = (d[o].toInt() and 255) or ((d[o + 1].toInt() and 255) shl 8) or ((d[o + 2].toInt() and 255) shl 16) or ((d[o + 3].toInt() and 255) shl 24)
        fun u16(o: Int) = (d[o].toInt() and 255) or ((d[o + 1].toInt() and 255) shl 8)
        val kt = u32(8); val dt = u32(12); val n = u32(16)
        for (i in 0 until minOf(n, 256)) {
            val e = 20 + 16 * i
            if (e + 16 > d.size) break
            val ko = u16(e); val fmt = u16(e + 2); val len = u32(e + 4); val doff = u32(e + 12)
            var k = kt + ko; val sb = StringBuilder()
            while (k < d.size && d[k] != 0.toByte()) { sb.append(d[k].toInt().toChar()); k++ }
            val a = dt + doff
            if (a < 0 || a + len > d.size) continue
            val v = if (fmt == 0x0404) u32(a).toString()
                    else String(d, a, len, Charsets.UTF_8).trimEnd('\u0000')
            out[sb.toString()] = v
        }
        return out
    }
}
