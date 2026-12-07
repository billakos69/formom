package gr.reinatv.app

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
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

/** Result of loading a playlist. subs == null means "use the subtitles bundled in assets". */
data class Loaded(
    val links: List<String>,
    val subs: Map<Int, String>?,
    val folderName: String? = null,
    val errorRes: Int = 0
)

object Library {
    const val PREFS = "reinatv"

    /** true = ask for the folder every time a series is opened. false = ask once, remember it
     *  (you can always change it with the "Αλλαγή φακέλου" tile). */
    const val ALWAYS_ASK_FOLDER = false

    fun keyFolder(id: String) = "folder_$id"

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

    /** Loads the playlist (.txt with links) and the subtitles (.srt) from a folder picked by the user. */
    fun loadFromFolder(ctx: Context, treeUri: Uri, callback: (Loaded) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val result = try {
                readFolder(app, treeUri)
            } catch (e: Exception) {
                Loaded(emptyList(), null, null, R.string.err_folder_unreadable)
            }
            Handler(Looper.getMainLooper()).post { callback(result) }
        }.start()
    }

    private fun readFolder(app: Context, treeUri: Uri): Loaded {
        val root = DocumentFile.fromTreeUri(app, treeUri)
        if (root == null || !root.exists() || !root.canRead()) {
            return Loaded(emptyList(), null, null, R.string.err_folder_unreadable)
        }
        val txts = ArrayList<DocumentFile>()
        val srts = ArrayList<DocumentFile>()
        collect(root, 0, txts, srts)

        var links: List<String> = emptyList()
        for (f in txts.sortedBy { it.name?.lowercase() ?: "" }) {
            val text = try {
                app.contentResolver.openInputStream(f.uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            } catch (e: Exception) {
                null
            } ?: continue
            val found = parseLinks(text)
            if (found.isNotEmpty()) {
                links = found
                break
            }
        }
        if (links.isEmpty()) {
            return Loaded(emptyList(), null, root.name, R.string.err_no_playlist_file)
        }

        val map = HashMap<Int, String>()
        for (f in srts.sortedBy { it.name?.lowercase() ?: "" }) {
            val ep = episodeNumber(f.name ?: continue) ?: continue
            if (!map.containsKey(ep)) map[ep] = f.uri.toString()
        }
        return Loaded(links, map, root.name ?: "")
    }

    private fun collect(dir: DocumentFile, depth: Int, txts: MutableList<DocumentFile>, srts: MutableList<DocumentFile>) {
        for (f in dir.listFiles()) {
            if (f.isDirectory) {
                if (depth < 2) collect(f, depth + 1, txts, srts)
            } else {
                val n = f.name?.lowercase() ?: continue
                if (n.endsWith(".txt")) txts.add(f) else if (n.endsWith(".srt")) srts.add(f)
            }
        }
    }

    private val epWithSeason = Regex("s\\d{1,2}e(\\d{1,3})", RegexOption.IGNORE_CASE)
    private val epPlain = Regex("^(\\d{1,3})\\.srt$", RegexOption.IGNORE_CASE)

    private fun episodeNumber(name: String): Int? {
        if (!name.endsWith(".srt", ignoreCase = true)) return null
        val digits = epWithSeason.find(name)?.groupValues?.get(1) ?: epPlain.find(name)?.groupValues?.get(1)
        return digits?.toIntOrNull()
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
