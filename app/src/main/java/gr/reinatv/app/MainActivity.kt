package gr.reinatv.app

import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_list)

        findViewById<TextView>(R.id.title).text = getString(R.string.app_name)
        findViewById<TextView>(R.id.subtitle).text = getString(R.string.pick_series)

        val series = Library.loadSeries(this)
        val list = findViewById<RecyclerView>(R.id.list)
        list.layoutManager = GridLayoutManager(this, Library.spanFor(this, 260))
        list.adapter = TileAdapter(
            series.map { if (it.note.isNotBlank()) it.title + "\n" + it.note else it.title }
        ) { i ->
            startActivity(
                Intent(this, EpisodesActivity::class.java)
                    .putExtra(EpisodesActivity.EXTRA_SERIES, series[i].id)
            )
        }
        list.postDelayed({
            list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
        }, 150)
    }
}
