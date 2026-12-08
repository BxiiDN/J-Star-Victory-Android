package id.jstars.port.core

import android.content.Context
import org.json.JSONObject

/** assets/editions.json: the known J-Stars discs and EBOOT hashes (generated from jsp-vs-ex's eboot_ids.json by
 *  tools/build_apk.sh; ids and hashes only, no game data). */
class Editions(ctx: Context) {
    data class Build(val titleId: String, val region: String, val appVer: String, val elfSha: String, val selfSha: String,
                     val segmentSha: String, val size: Long)
    data class Title(val titleId: String, val edition: String, val region: String, val supported: Boolean, val note: String)

    val builds: List<Build>
    val titles: Map<String, Title>

    init {
        val j = JSONObject(ctx.assets.open("editions.json").bufferedReader().readText())
        val b = j.getJSONArray("builds")
        builds = (0 until b.length()).map { i ->
            val e = b.getJSONObject(i)
            Build(e.getString("title_id"), e.getString("region"), e.getString("app_ver"), e.getString("sha256"),
                  e.optString("self_sha256"), e.optString("segment_sha256"), e.optLong("size"))
        }
        val t = j.getJSONArray("titles")
        titles = (0 until t.length()).associate { i ->
            val e = t.getJSONObject(i)
            e.getString("title_id") to Title(e.getString("title_id"), e.getString("edition"), e.getString("region"),
                                              e.getBoolean("supported"), e.optString("note"))
        }
    }

    fun bySelf(sha: String) = builds.firstOrNull { it.selfSha.equals(sha, true) }
    fun byElf(sha: String) = builds.firstOrNull { it.elfSha.equals(sha, true) }
}
