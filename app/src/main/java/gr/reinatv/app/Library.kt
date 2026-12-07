package gr.reinatv.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Series(
    val id: String,
    val title: String,
    val note: String,
    val playlist: String,
    val remoteUrl: String,
    val subsDir: String,
    val subLang: String
)

object Library {
    const val PREFS = "reinatv"

    fun keyLast(id: String) = "last_$id"
    fun keyPos(id: String) = "pos_$id"

    fun loadSeries(ctx: Context): List<Series> {
        val text = ctx.assets.open("series.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val arr = JSONObject(text).getJSONArray("series")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Series(
                id = o.getString("id"),
                title = o.getString("title"),
                note = o.optString("note", ""),
                playlist = o.getString("playlist"),
                remoteUrl = o.optString("remoteUrl", ""),
                subsDir = o.optString("subsDir", ""),
                subLang = o.optString("subLang", "el")
            )
        }
    }

    fun parseLinks(text: String): List<String> =
        text.lineSequence()
            .map { it.trim().trimStart('\uFEFF').trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .toList()

    /** Loads the episode links in the background (remote list first if set, else the bundled one). */
    fun loadEpisodes(ctx: Context, s: Series, callback: (List<String>) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val remote = if (s.remoteUrl.isNotBlank()) fetchRemote(s.remoteUrl) else null
            val links = if (!remote.isNullOrEmpty()) {
                remote
            } else {
                try {
                    parseLinks(app.assets.open(s.playlist).bufferedReader(Charsets.UTF_8).use { it.readText() })
                } catch (e: Exception) {
                    emptyList()
                }
            }
            Handler(Looper.getMainLooper()).post { callback(links) }
        }.start()
    }

    private fun fetchRemote(url: String): List<String>? {
        return try {
            val sep = if (url.contains("?")) "&" else "?"
            val conn = URL(url + sep + "t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 8000
            try {
                if (conn.responseCode == 200) {
                    parseLinks(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Maps episode number -> subtitle file name. Matches names like S03E01 or 01.srt. */
    fun subtitleMap(ctx: Context, s: Series): Map<Int, String> {
        if (s.subsDir.isBlank()) return emptyMap()
        val names: List<String> = try {
            ctx.assets.list(s.subsDir)?.sorted() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val withEp = Regex("s\\d{1,2}e(\\d{1,3})", RegexOption.IGNORE_CASE)
        val plain = Regex("^(\\d{1,3})\\.srt$", RegexOption.IGNORE_CASE)
        val map = HashMap<Int, String>()
        for (n in names) {
            if (!n.endsWith(".srt", ignoreCase = true)) continue
            val digits = withEp.find(n)?.groupValues?.get(1) ?: plain.find(n)?.groupValues?.get(1)
            val ep = digits?.toIntOrNull() ?: continue
            if (!map.containsKey(ep)) map[ep] = n
        }
        return map
    }

    fun spanFor(ctx: Context, tileDp: Int = 200): Int {
        val dm = ctx.resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        return ((widthDp - 96) / tileDp).toInt().coerceIn(2, 6)
    }
}
