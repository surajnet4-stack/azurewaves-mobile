package com.fourvill.azurewaves.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.Player
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.R
import com.fourvill.azurewaves.data.Store
import com.fourvill.azurewaves.data.Track
import com.fourvill.azurewaves.net.toTrack
import com.fourvill.azurewaves.play.PlaybackService
import com.fourvill.azurewaves.play.PlayerHub

class NowPlayingActivity : Activity(), PlayerHub.Listener {
    private lateinit var art: ImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var fav: ImageView
    private lateinit var seek: SeekBar
    private lateinit var pos: TextView
    private lateinit var dur: TextView
    private lateinit var play: ImageView
    private lateinit var shuffle: ImageView
    private lateinit var repeat: ImageView
    private lateinit var prev: ImageView
    private lateinit var next: ImageView
    private lateinit var timer: ImageView
    private lateinit var more: ImageView
    private lateinit var queueBtn: ImageView
    private lateinit var back: ImageView

    private var dragging = false
    private var lastArtUrl: String? = null
    private val accent = Prefs.accentColor()
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_now_playing)
        val scroll = findViewById<ScrollView>(R.id.np_scroll)
        Ui.applyInsets(scroll, includeIme = false)

        art = findViewById(R.id.np_art)
        title = findViewById(R.id.np_title)
        artist = findViewById(R.id.np_artist)
        fav = findViewById(R.id.np_fav)
        seek = findViewById(R.id.np_seek)
        pos = findViewById(R.id.np_pos)
        dur = findViewById(R.id.np_dur)
        play = findViewById(R.id.np_play)
        shuffle = findViewById(R.id.np_shuffle)
        repeat = findViewById(R.id.np_repeat)
        prev = findViewById(R.id.np_prev)
        next = findViewById(R.id.np_next)
        timer = findViewById(R.id.np_timer)
        more = findViewById(R.id.np_more)
        queueBtn = findViewById(R.id.np_queue)
        back = findViewById(R.id.np_back)

        title.isSelected = true
        play.backgroundTintList = ColorStateList.valueOf(accent)
        prev.setColorFilter(Prefs.INK)
        next.setColorFilter(Prefs.INK)
        back.setColorFilter(Prefs.INK)
        timer.setColorFilter(Prefs.DIM)
        more.setColorFilter(Prefs.DIM)
        queueBtn.setColorFilter(Prefs.DIM)
        art.setImageResource(R.drawable.ic_placeholder)

        back.setOnClickListener { finish() }
        play.setOnClickListener {
            val c = PlayerHub.c ?: return@setOnClickListener
            if (c.isPlaying) c.pause() else if (c.currentMediaItem != null) c.play()
        }
        next.setOnClickListener { PlayerHub.c?.seekToNextMediaItem() }
        prev.setOnClickListener {
            val c = PlayerHub.c ?: return@setOnClickListener
            if (c.currentPosition > 3500) c.seekTo(0L) else c.seekToPreviousMediaItem()
        }
        shuffle.setOnClickListener {
            val c = PlayerHub.c ?: return@setOnClickListener
            c.shuffleModeEnabled = !c.shuffleModeEnabled
        }
        repeat.setOnClickListener {
            val c = PlayerHub.c ?: return@setOnClickListener
            c.repeatMode = when (c.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
        fav.setOnClickListener {
            val track = currentTrack() ?: return@setOnClickListener
            val now = Store.toggleFavorite(track)
            Ui.toast(this, if (now) "Added to Liked Songs" else "Removed from Liked Songs")
            updateFav()
        }
        more.setOnClickListener {
            val track = currentTrack() ?: return@setOnClickListener
            showTrackMenu(this, track, onChanged = { updateFav() })
        }
        queueBtn.setOnClickListener { showQueueDialog() }
        timer.setOnClickListener { showSleepDialog() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    dragging = true
                    pos.text = Ui.fmtTime(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                dragging = true
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                val p = sb?.progress?.toLong() ?: 0L
                PlayerHub.c?.seekTo(p)
                dragging = false
            }
        })
    }

    private fun currentTrack(): Track? = PlayerHub.c?.currentMediaItem?.toTrack()

    override fun onStart() {
        super.onStart()
        PlayerHub.acquire(this, this)
    }

    override fun onStop() {
        PlayerHub.release(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onPlayerUpdate() {
        val c = PlayerHub.c ?: return
        if (c.currentMediaItem == null) {
            if (!isFinishing) finish()
            return
        }
        val md = c.mediaMetadata
        title.text = md.title ?: "Unknown title"
        val a = md.artist?.toString().orEmpty()
        val al = md.albumTitle?.toString().orEmpty()
        artist.text = if (al.isNotEmpty() && al != a) "$a · $al" else a
        play.setImageResource(if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        play.setColorFilter(0xFF241A0C.toInt())
        shuffle.setColorFilter(if (c.shuffleModeEnabled) accent else Prefs.DIM)
        repeat.setImageResource(if (c.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        repeat.setColorFilter(if (c.repeatMode != Player.REPEAT_MODE_OFF) accent else Prefs.DIM)
        updateFav()

        val artUrl = md.artworkUri?.toString()
        if (artUrl != lastArtUrl) {
            lastArtUrl = artUrl
            Ui.cover(art, artUrl, 640)
        }
        updateProgress()
    }

    private fun updateFav() {
        val track = currentTrack()
        val isFav = track != null && Store.isFavorite(track.id)
        fav.setImageResource(if (isFav) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        fav.setColorFilter(if (isFav) accent else Prefs.DIM)
    }

    private fun updateProgress() {
        val c = PlayerHub.c ?: return
        val d = c.duration
        val total = if (d > 0) d else (c.mediaMetadata.durationMs ?: 0L)
        val p = c.currentPosition.coerceAtLeast(0L)
        dur.text = Ui.fmtTime(total)
        if (dragging) return
        seek.max = total.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        seek.progress = p.coerceAtMost(seek.max.toLong()).toInt()
        pos.text = Ui.fmtTime(p)
    }

    private fun showQueueDialog() {
        val c = PlayerHub.c ?: return
        val count = c.mediaItemCount
        if (count == 0) return
        var dialog: AlertDialog? = null
        val adapter = SimpleAdapter<Int>(R.layout.item_queue) { v, idx, _ ->
            if (idx >= c.mediaItemCount) return@SimpleAdapter
            val md = c.getMediaItemAt(idx).mediaMetadata
            v.findViewById<TextView>(R.id.q_title).text = md.title ?: "Unknown title"
            v.findViewById<TextView>(R.id.q_sub).text = md.artist ?: ""
            v.setBackgroundColor(if (idx == c.currentMediaItemIndex) 0x22E0A458 else 0)
            v.setOnClickListener {
                c.seekTo(idx, 0L)
                dialog?.dismiss()
            }
            val rm = v.findViewById<ImageView>(R.id.q_remove)
            rm.setColorFilter(Prefs.DIM)
            rm.visibility = if (c.mediaItemCount > 1) View.VISIBLE else View.GONE
            rm.setOnClickListener {
                c.removeMediaItem(idx)
                dialog?.dismiss()
                showQueueDialog()
            }
        }
        adapter.submit((0 until count).toList())
        val rv = Ui.verticalRecycler(this)
        rv.adapter = adapter
        dialog = AlertDialog.Builder(this)
            .setTitle("Queue · $count songs")
            .setView(rv)
            .setPositiveButton("Close", null)
            .create()
        dialog.show()
    }

    private fun showSleepDialog() {
        val mins = intArrayOf(0, 5, 15, 30, 60)
        val labels = arrayOf("Off", "5 minutes", "15 minutes", "30 minutes", "60 minutes")
        val left = PlaybackService.instance?.sleepRemainingMinutes() ?: Prefs.sleepMinutes()
        val titleText = if (left > 0) "Sleep timer: about $left min left" else "Sleep timer"
        AlertDialog.Builder(this)
            .setTitle(titleText)
            .setItems(labels) { _, which ->
                val m = mins[which]
                PlaybackService.instance?.setSleepTimer(m)
                Prefs.setSleepMinutes(m)
                Ui.toast(this, if (m == 0) "Sleep timer off" else "Pausing in $m minutes")
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
