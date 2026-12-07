package gr.reinatv.app

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class EpisodesActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SERIES = "seriesId"
    }

    private var series: Series? = null
    private var links: List<String> = emptyList()
    private lateinit var list: RecyclerView
    private lateinit var subtitle: TextView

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

        Library.loadEpisodes(this, s) { result ->
            if (isFinishing || isDestroyed) return@loadEpisodes
            if (result.isEmpty()) {
                Toast.makeText(this, R.string.err_no_episodes, Toast.LENGTH_LONG).show()
                finish()
            } else {
                links = result
                render()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (links.isNotEmpty()) render()
    }

    private fun render() {
        val s = series ?: return
        val prefs = getSharedPreferences(Library.PREFS, MODE_PRIVATE)
        val last = prefs.getInt(Library.keyLast(s.id), -1).let { if (it in links.indices) it else -1 }
        val savedPos = prefs.getLong(Library.keyPos(s.id), 0L)

        subtitle.text = getString(R.string.episodes_count, links.size)
        val labels = links.indices.map { getString(R.string.episode_fmt, it + 1) }
        list.adapter = TileAdapter(labels, last) { index ->
            val pos = if (index == last && savedPos > 10_000L) savedPos else 0L
            val urls = ArrayList(links)
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_SERIES, s.id)
                    .putStringArrayListExtra(PlayerActivity.EXTRA_URLS, urls)
                    .putExtra(PlayerActivity.EXTRA_INDEX, index)
                    .putExtra(PlayerActivity.EXTRA_POSITION, pos)
            )
        }

        val target = if (last >= 0) last else 0
        list.scrollToPosition(target)
        list.postDelayed({
            list.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus()
        }, 150)
    }
}
