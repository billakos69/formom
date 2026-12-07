package gr.reinatv.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class EpisodesActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SERIES = "seriesId"
    }

    private var series: Series? = null
    private var links: List<String> = emptyList()
    private var subs: Map<Int, String>? = null   // null = subtitles bundled in assets
    private var infoText: String? = null
    private var errorRes: Int = 0
    private lateinit var list: RecyclerView
    private lateinit var subtitle: TextView

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val s = series ?: return@registerForActivityResult
        if (uri == null) {
            // Cancelled: keep what we have, or fall back to the bundled list
            if (links.isEmpty()) loadBundled(s) else render()
            return@registerForActivityResult
        }
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            // Some providers do not allow persisting; it still works for this session
        }
        getSharedPreferences(Library.PREFS, MODE_PRIVATE).edit()
            .putString(Library.keyFolder(s.id), uri.toString())
            .apply()
        loadFolder(s, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)

        val id = intent.getStringExtra(EXTRA_SERIES)
        val s = Library.loadSeries(this).firstOrNull { it.id == id }
        if (s == null) {
            finish()
            return
        }
        series = s

        findViewById<TextView>(R.id.title).text = s.title
        subtitle = findViewById(R.id.subtitle)
        subtitle.text = getString(R.string.loading)
        list = findViewById(R.id.list)
        list.layoutManager = GridLayoutManager(this, Library.spanFor(this, 200))

        val saved = getSharedPreferences(Library.PREFS, MODE_PRIVATE).getString(Library.keyFolder(s.id), null)
        if (!Library.ALWAYS_ASK_FOLDER && saved != null && hasPermission(Uri.parse(saved))) {
            loadFolder(s, Uri.parse(saved))
        } else {
            askFolder()
        }
    }

    override fun onResume() {
        super.onResume()
        if (links.isNotEmpty()) render()
    }

    private fun hasPermission(uri: Uri): Boolean =
        contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    private fun askFolder() {
        Toast.makeText(this, R.string.pick_folder_hint, Toast.LENGTH_LONG).show()
        try {
            pickFolder.launch(null)
        } catch (e: ActivityNotFoundException) {
            // Some TV boxes have no system folder picker
            Toast.makeText(this, R.string.err_no_picker, Toast.LENGTH_LONG).show()
            series?.let { loadBundled(it) }
        }
    }

    private fun loadFolder(s: Series, uri: Uri) {
        subtitle.text = getString(R.string.loading)
        Library.loadFromFolder(this, uri) { r ->
            if (isFinishing || isDestroyed) return@loadFromFolder
            links = r.links
            subs = r.subs
            errorRes = r.errorRes
            infoText = r.folderName
            render()
        }
    }

    private fun loadBundled(s: Series) {
        subtitle.text = getString(R.string.loading)
        Library.loadEpisodes(this, s) { result ->
            if (isFinishing || isDestroyed) return@loadEpisodes
            if (result.isEmpty()) {
                Toast.makeText(this, R.string.err_no_episodes, Toast.LENGTH_LONG).show()
                finish()
            } else {
                links = result
                subs = null
                infoText = null
                errorRes = 0
                render()
            }
        }
    }

    /** Tile 0 = change folder, tiles 1..n = episodes. */
    private fun render() {
        val s = series ?: return
        val changeLabel = getString(R.string.change_folder)

        if (links.isEmpty()) {
            // Folder had no usable playlist: let the user pick again or use the bundled list
            subtitle.text = getString(if (errorRes != 0) errorRes else R.string.err_no_playlist_file)
            val labels = listOf(changeLabel, getString(R.string.use_bundled))
            list.adapter = TileAdapter(labels) { i ->
                if (i == 0) askFolder() else loadBundled(s)
            }
            focusTile(0)
            return
        }

        val prefs = getSharedPreferences(Library.PREFS, MODE_PRIVATE)
        val last = prefs.getInt(Library.keyLast(s.id), -1).let { if (it in links.indices) it else -1 }
        val savedPos = prefs.getLong(Library.keyPos(s.id), 0L)

        subtitle.text = if (infoText != null) {
            getString(R.string.folder_info, infoText, links.size)
        } else {
            getString(R.string.episodes_count, links.size)
        }

        val labels = ArrayList<String>()
        labels.add(changeLabel)
        links.indices.forEach { labels.add(getString(R.string.episode_fmt, it + 1)) }

        val snapshotLinks = links
        val snapshotSubs = subs
        list.adapter = TileAdapter(labels, if (last >= 0) last + 1 else -1) { tile ->
            if (tile == 0) {
                askFolder()
                return@TileAdapter
            }
            val index = tile - 1
            val pos = if (index == last && savedPos > 10_000L) savedPos else 0L
            val intent = Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_SERIES, s.id)
                .putStringArrayListExtra(PlayerActivity.EXTRA_URLS, ArrayList(snapshotLinks))
                .putExtra(PlayerActivity.EXTRA_INDEX, index)
                .putExtra(PlayerActivity.EXTRA_POSITION, pos)
            if (snapshotSubs != null) {
                intent.putExtra(PlayerActivity.EXTRA_SUBS, HashMap(snapshotSubs))
            }
            startActivity(intent)
        }

        val target = if (last >= 0) last + 1 else 1
        list.scrollToPosition(target)
        focusTile(target)
    }

    private fun focusTile(position: Int) {
        list.postDelayed({
            list.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
        }, 150)
    }
}
