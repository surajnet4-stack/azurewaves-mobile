package com.fourvill.azurewaves.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.R
import com.fourvill.azurewaves.data.LibraryRepo
import com.fourvill.azurewaves.play.PlayerHub

class MainActivity : Activity(), PlayerHub.Listener {
    lateinit var content: FrameLayout
    private lateinit var root: View
    private lateinit var mini: View
    private lateinit var miniArt: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniPlay: ImageView
    private lateinit var miniNext: ImageView
    private val navIcons = ArrayList<Pair<ImageView, TextView>>()
    private val stack = ArrayDeque<() -> View>()
    var tab = 0
        private set
    private var scanning = false
    private var scanStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        root = findViewById(R.id.root)
        Ui.applyInsets(root, includeIme = true)
        content = findViewById(R.id.content)
        mini = findViewById(R.id.mini)
        miniArt = findViewById(R.id.mini_art)
        miniTitle = findViewById(R.id.mini_title)
        miniArtist = findViewById(R.id.mini_artist)
        miniPlay = findViewById(R.id.mini_play)
        miniNext = findViewById(R.id.mini_next)
        buildNav()
        mini.setOnClickListener { startActivity(Intent(this, NowPlayingActivity::class.java)) }
        miniPlay.setOnClickListener {
            PlayerHub.c?.let { if (it.isPlaying) it.pause() else if (it.currentMediaItem != null) it.play() }
        }
        miniNext.setOnClickListener { PlayerHub.c?.seekToNextMediaItem() }
        mini.visibility = View.GONE

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 11)
        }
        if (hasAudioPermission()) {
            ensureScan()
        }
        showTab(0)
    }

    override fun onStart() {
        super.onStart()
        PlayerHub.acquire(this, this)
        updateMini()
    }

    override fun onStop() {
        PlayerHub.release(this)
        super.onStop()
    }

    // ---- permissions ----
    private fun audioPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasAudioPermission(): Boolean =
        checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED

    fun requestAudioPermission() {
        requestPermissions(arrayOf(audioPermission()), 10)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            if (hasAudioPermission()) {
                ensureScan()
                reload()
            } else {
                Ui.toast(this, "Access to audio files was not allowed")
            }
        }
    }

    // ---- navigation ----
    private fun buildNav() {
        val nav = findViewById<LinearLayout>(R.id.nav)
        val items = listOf(
            "Home" to R.drawable.ic_home,
            "Search" to R.drawable.ic_search,
            "Local" to R.drawable.ic_library,
            "Playlists" to R.drawable.ic_queue,
            "Settings" to R.drawable.ic_settings
        )
        items.forEachIndexed { index, (label, iconRes) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(this@MainActivity, 8), 0, Ui.dp(this@MainActivity, 6))
                isClickable = true
                isFocusable = true
                background = Ui.rippleBackground(this@MainActivity)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val icon = Ui.icon(this, iconRes, 24, Prefs.MUTED, ripple = false)
            icon.layoutParams = LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24))
            val text = Ui.tv(this, label, 10.5f, Prefs.MUTED, medium = true).apply {
                setPadding(0, Ui.dp(this@MainActivity, 3), 0, 0)
                maxLines = 1
            }
            item.addView(icon)
            item.addView(text)
            item.setOnClickListener { showTab(index) }
            nav.addView(item)
            navIcons.add(icon to text)
        }
    }

    private fun applyNav() {
        navIcons.forEachIndexed { i, (icon, label) ->
            val color = if (i == tab) Prefs.accentColor() else Prefs.MUTED
            icon.setColorFilter(color)
            label.setTextColor(color)
        }
    }

    fun showTab(index: Int) {
        tab = index
        stack.clear()
        when (index) {
            0 -> stack.addLast { HomeScreen(this).view }
            1 -> stack.addLast { SearchScreen(this).view }
            2 -> stack.addLast { LocalScreen(this).view }
            3 -> stack.addLast { PlaylistsScreen(this).view }
            else -> stack.addLast { SettingsScreen(this).view }
        }
        applyNav()
        render()
    }

    /** Opens a detail screen. Back returns to the previous screen. */
    fun open(builder: () -> View) {
        stack.addLast(builder)
        render()
    }

    /** Rebuilds the current screen (for example after a playlist change). */
    fun reload() {
        if (stack.isNotEmpty()) render()
    }

    private fun render() {
        if (stack.isEmpty()) return
        content.removeAllViews()
        runCatching { content.addView(stack.last()()) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (stack.size > 1) {
            stack.removeLast()
            render()
        } else if (tab != 0) {
            showTab(0)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // ---- local library scan ----
    fun isScanning(): Boolean = scanning

    fun ensureScan() {
        if (scanning) return
        scanning = true
        scanStarted = true
        val onLocalTab = tab == 2 && stack.size == 1
        if (onLocalTab) render()
        Thread {
            LibraryRepo.rescan(this)
            runOnUiThread {
                scanning = false
                if (stack.isNotEmpty() && tab == 2 && stack.size == 1) render()
                updateMini()
            }
        }.start()
    }

    fun libraryReady(): Boolean = scanStarted && !scanning

    // ---- mini player ----
    override fun onPlayerUpdate() {
        updateMini()
    }

    private fun updateMini() {
        val c = PlayerHub.c
        val item = c?.currentMediaItem
        if (c == null || item == null) {
            mini.visibility = View.GONE
            return
        }
        mini.visibility = View.VISIBLE
        val md = c.mediaMetadata
        miniTitle.text = md.title ?: "Unknown title"
        val artist = md.artist?.toString() ?: ""
        val album = md.albumTitle?.toString() ?: ""
        miniArtist.text = if (album.isNotEmpty() && album != artist) "$artist · $album" else artist
        miniPlay.setImageResource(if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        miniPlay.setColorFilter(Prefs.accentColor())
        miniNext.setColorFilter(Prefs.DIM)
        Ui.cover(miniArt, md.artworkUri, 140)
    }
}
