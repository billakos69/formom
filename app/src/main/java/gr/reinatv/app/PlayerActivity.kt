package gr.reinatv.app

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.TimeBar

class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SERIES = "seriesId"
        const val EXTRA_URLS = "urls"
        const val EXTRA_INDEX = "index"
        const val EXTRA_POSITION = "position"
        const val EXTRA_SUBS = "subs"
        private const val SEEK_MS = 10_000L
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
    }

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var titleView: TextView
    private var timeBar: TimeBar? = null

    private lateinit var seriesId: String
    private lateinit var urls: List<String>
    private var subtitles: Map<Int, String> = emptyMap()
    private var externalSubs = false
    private var subDir = ""
    private var subLang = "el"
    private var startIndex = 0
    private var startPosition = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val hideTitle = Runnable { titleView.visibility = View.GONE }
    private val prefs by lazy { getSharedPreferences(Library.PREFS, MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        playerView = findViewById(R.id.player_view)
        titleView = findViewById(R.id.episode_title)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insets = WindowInsetsControllerCompat(window, playerView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())

        val id = intent.getStringExtra(EXTRA_SERIES)
        val list = intent.getStringArrayListExtra(EXTRA_URLS)
        val series = Library.loadSeries(this).firstOrNull { it.id == id }
        if (series == null || list.isNullOrEmpty()) {
            finish()
            return
        }
        seriesId = series.id
        urls = list
        subDir = series.subsDir
        subLang = series.subLang
        @Suppress("UNCHECKED_CAST", "DEPRECATION")
        val extSubs = intent.getSerializableExtra(EXTRA_SUBS) as? HashMap<Int, String>
        externalSubs = extSubs != null
        subtitles = extSubs ?: Library.subtitleMap(this, series)
        startIndex = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, list.size - 1)
        startPosition = intent.getLongExtra(EXTRA_POSITION, 0L)

        playerView.subtitleView?.apply {
            setApplyEmbeddedStyles(false)
            setStyle(
                CaptionStyleCompat(
                    Color.WHITE,
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                    Color.BLACK,
                    null
                )
            )
            setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.15f)
        }

        timeBar = playerView.findViewById<View>(androidx.media3.ui.R.id.exo_progress) as? TimeBar
        timeBar?.setKeyTimeIncrement(SEEK_MS)
    }

    override fun onStart() {
        super.onStart()
        initPlayer()
    }

    override fun onStop() {
        super.onStop()
        releasePlayer()
    }

    private fun initPlayer() {
        if (player != null || !::urls.isInitialized) return

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
        val dataSource = DefaultDataSource.Factory(this, http)

        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setSeekBackIncrementMs(SEEK_MS)
            .setSeekForwardIncrementMs(SEEK_MS)
            .build()

        p.trackSelectionParameters = p.trackSelectionParameters
            .buildUpon()
            .setPreferredTextLanguage(subLang)
            .build()
        p.addListener(listener)
        p.setMediaItems(urls.mapIndexed { i, u -> buildItem(i, u) }, startIndex, startPosition)
        p.prepare()
        p.playWhenReady = true

        playerView.player = p
        player = p
        showTitle(startIndex)
    }

    private fun buildItem(index: Int, url: String): MediaItem {
        val b = MediaItem.Builder()
            .setUri(url)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setMediaId((index + 1).toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(getString(R.string.episode_fmt, index + 1))
                    .build()
            )
        val file = subtitles[index + 1]
        if (file != null) {
            val uri = if (externalSubs) {
                Uri.parse(file)
            } else {
                Uri.parse("asset:///" + Uri.encode("$subDir/$file", "/"))
            }
            b.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(uri)
                        .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                        .setLanguage(subLang)
                        .setLabel(getString(R.string.subs_label))
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            )
        }
        return b.build()
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val idx = player?.currentMediaItemIndex ?: return
            showTitle(idx)
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                prefs.edit()
                    .putInt(Library.keyLast(seriesId), idx)
                    .putLong(Library.keyPos(seriesId), 0L)
                    .apply()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                finish()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val httpError = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()
            val msg = if (httpError != null) {
                getString(R.string.err_http, httpError.responseCode)
            } else {
                getString(R.string.err_generic, error.errorCodeName)
            }
            Toast.makeText(this@PlayerActivity, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun showTitle(index: Int) {
        titleView.text = getString(R.string.episode_fmt, index + 1)
        titleView.visibility = View.VISIBLE
        handler.removeCallbacks(hideTitle)
        handler.postDelayed(hideTitle, 3500)
    }

    private fun saveProgress() {
        val p = player ?: return
        val duration = p.duration
        var pos = p.currentPosition
        if (p.playbackState == Player.STATE_ENDED || (duration != C.TIME_UNSET && pos > duration - 5_000L)) {
            pos = 0L
        }
        startIndex = p.currentMediaItemIndex
        startPosition = pos
        prefs.edit()
            .putInt(Library.keyLast(seriesId), startIndex)
            .putLong(Library.keyPos(seriesId), pos)
            .apply()
    }

    private fun releasePlayer() {
        handler.removeCallbacks(hideTitle)
        saveProgress()
        playerView.player = null
        player?.release()
        player = null
    }

    private fun seekBy(delta: Long) {
        val p = player ?: return
        var target = p.currentPosition + delta
        val duration = p.duration
        if (duration != C.TIME_UNSET) target = target.coerceAtMost(duration)
        p.seekTo(target.coerceAtLeast(0L))
        playerView.showController()
        timeBar?.let { (it as? View)?.requestFocus() }
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        playerView.showController()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (player != null && event.action == KeyEvent.ACTION_DOWN) {
            val controllerHidden = !playerView.isControllerFullyVisible
            val onBar = timeBar != null && currentFocus === (timeBar as? View)
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (controllerHidden) {
                    seekBy(-SEEK_MS)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (controllerHidden) {
                    seekBy(SEEK_MS)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (controllerHidden) {
                    playerView.showController()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (controllerHidden || onBar) {
                        togglePlay()
                        return true
                    }
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
