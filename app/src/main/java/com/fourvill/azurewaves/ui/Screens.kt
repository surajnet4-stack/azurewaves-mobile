package com.fourvill.azurewaves.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.R
import com.fourvill.azurewaves.data.Collection
import com.fourvill.azurewaves.data.LibraryRepo
import com.fourvill.azurewaves.data.Playlist
import com.fourvill.azurewaves.data.PlaylistShare
import com.fourvill.azurewaves.data.ResultItem
import com.fourvill.azurewaves.data.Store
import com.fourvill.azurewaves.data.Track
import com.fourvill.azurewaves.net.HomeShelf
import com.fourvill.azurewaves.net.YouTube
import com.fourvill.azurewaves.net.toMediaItem
import com.fourvill.azurewaves.play.PlaybackService
import com.fourvill.azurewaves.play.PlayerHub

// ---------------------------------------------------------------------------
// Playback helpers
// ---------------------------------------------------------------------------

fun playTracks(act: Activity, tracks: List<Track>, start: Int, shuffle: Boolean = false) {
    if (tracks.isEmpty()) return
    val c = PlayerHub.c
    if (c == null) {
        Ui.toast(act, "Player is starting. Try again.")
        return
    }
    c.setMediaItems(tracks.map { it.toMediaItem() }, start.coerceIn(0, tracks.size - 1), 0L)
    c.prepare()
    c.shuffleModeEnabled = shuffle
    c.play()
}

fun addNext(track: Track) {
    val c = PlayerHub.c ?: return
    val idx = if (c.mediaItemCount == 0) 0 else (c.currentMediaItemIndex + 1).coerceIn(0, c.mediaItemCount)
    c.addMediaItem(idx, track.toMediaItem())
}

fun addToQueue(track: Track) {
    PlayerHub.c?.addMediaItem(track.toMediaItem())
}

// ---------------------------------------------------------------------------
// Menus and dialogs
// ---------------------------------------------------------------------------

fun promptPlaylistName(act: Activity, title: String, initial: String = "", onOk: (String) -> Unit) {
    val input = EditText(act).apply {
        hint = "Playlist name"
        setText(initial)
        setSelection(initial.length)
        setTextColor(Prefs.INK)
        setHintTextColor(Prefs.DIM)
        textSize = 15f
        setSingleLine(true)
        background = act.getDrawable(R.drawable.bg_search)
        setPadding(Ui.dp(act, 14), Ui.dp(act, 10), Ui.dp(act, 14), Ui.dp(act, 10))
    }
    val box = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 20), Ui.dp(act, 8), Ui.dp(act, 20), 0)
        addView(input)
    }
    AlertDialog.Builder(act)
        .setTitle(title)
        .setView(box)
        .setPositiveButton("Save") { _, _ ->
            val name = input.text.toString().trim()
            if (name.isNotEmpty()) onOk(name) else Ui.toast(act, "Type a name")
        }
        .setNegativeButton("Cancel", null)
        .show()
}

fun showAddToPlaylist(act: Activity, track: Track) {
    val lists = Store.playlists()
    val names = ArrayList<String>()
    names.add("+ New playlist…")
    lists.forEach { names.add("${it.name} (${it.tracks.size})") }
    AlertDialog.Builder(act)
        .setTitle("Add to playlist")
        .setItems(names.toTypedArray()) { _, which ->
            if (which == 0) {
                promptPlaylistName(act, "New playlist") { name ->
                    val p = Store.createPlaylist(name)
                    Store.addToPlaylist(p.id, track)
                    Ui.toast(act, "Added to $name")
                    (act as? MainActivity)?.reload()
                }
            } else {
                val p = lists[which - 1]
                val added = Store.addToPlaylist(p.id, track)
                Ui.toast(act, if (added) "Added to ${p.name}" else "Already in ${p.name}")
                (act as? MainActivity)?.reload()
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

fun showTrackMenu(
    act: Activity,
    t: Track,
    extra: List<Pair<String, () -> Unit>> = emptyList(),
    onChanged: () -> Unit = {}
) {
    val fav = Store.isFavorite(t.id)
    val items = ArrayList<Pair<String, () -> Unit>>()
    items.add("Play now" to { playTracks(act, listOf(t), 0) })
    items.add("Play next" to {
        addNext(t)
        Ui.toast(act, "Plays next")
    })
    items.add("Add to queue" to {
        addToQueue(t)
        Ui.toast(act, "Added to queue")
    })
    items.add("Add to playlist" to { showAddToPlaylist(act, t) })
    items.add((if (fav) "Remove from Liked Songs" else "Add to Liked Songs") to {
        val now = Store.toggleFavorite(t)
        Ui.toast(act, if (now) "Added to Liked Songs" else "Removed from Liked Songs")
        onChanged()
        (act as? MainActivity)?.reload()
    })
    items.addAll(extra)
    AlertDialog.Builder(act)
        .setTitle(t.title)
        .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
        .setNegativeButton("Close", null)
        .show()
}

// ---------------------------------------------------------------------------
// Playlist share codes: share a playlist, import a playlist (no server, works offline)
// ---------------------------------------------------------------------------

private fun copyToClipboard(act: Activity, label: String, text: String) {
    val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Shows the share code of a playlist, with the user's own short UID beside it. */
fun showSharePlaylistDialog(act: Activity, p: Playlist) {
    val accent = Prefs.accentColor()
    val count = PlaylistShare.shareableCount(p.tracks)
    if (count == 0) {
        AlertDialog.Builder(act)
            .setTitle("Share \"${p.name}\"")
            .setMessage("This playlist has no YouTube Music songs to share. Local files stay on this phone and are not shared.")
            .setPositiveButton("OK", null)
            .show()
        return
    }
    val uid = Prefs.uid()
    val code = PlaylistShare.encode(p.name, uid, p.tracks)
    val skipped = p.tracks.size - count

    val box = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 20), Ui.dp(act, 8), Ui.dp(act, 20), 0)
    }
    val uidRow = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    uidRow.addView(Ui.tv(act, "Your UID", 13f, Prefs.DIM))
    uidRow.addView(Ui.tv(act, uid.ifEmpty { "AW-????" }, 18f, accent, medium = true).apply {
        setPadding(Ui.dp(act, 10), 0, 0, 0)
        setTextIsSelectable(true)
    })
    box.addView(uidRow)
    box.addView(Ui.tv(act, "Playlist code · $count ${if (count == 1) "song" else "songs"}", 13f, Prefs.DIM).apply {
        setPadding(0, Ui.dp(act, 12), 0, Ui.dp(act, 4))
    })
    box.addView(Ui.tv(act, code, 14f, Prefs.INK).apply {
        typeface = Typeface.MONOSPACE
        setTextIsSelectable(true)
        maxLines = 8
        ellipsize = TextUtils.TruncateAt.END
        background = act.getDrawable(R.drawable.bg_search)
        setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 12), Ui.dp(act, 10))
        setLineSpacing(0f, 1.2f)
    })
    box.addView(Ui.tv(act, "Give this code to the other AzureWaves user. They open Playlists › Import from code and paste it. It works without internet. The Copy button copies the full code.", 12.5f, Prefs.DIM).apply {
        setPadding(0, Ui.dp(act, 10), 0, 0)
        setLineSpacing(0f, 1.2f)
    })
    if (skipped > 0) {
        box.addView(Ui.tv(act, "$skipped local ${if (skipped == 1) "file stays" else "files stay"} on this phone and ${if (skipped == 1) "is" else "are"} not in the code.", 12f, Prefs.MUTED).apply {
            setPadding(0, Ui.dp(act, 8), 0, 0)
        })
    }
    AlertDialog.Builder(act)
        .setTitle("Share \"${p.name}\"")
        .setView(box)
        .setPositiveButton("Copy code") { _, _ ->
            copyToClipboard(act, "AzureWaves playlist code", code)
            Ui.toast(act, "Code copied")
        }
        .setNegativeButton("Close", null)
        .show()
}

/** Paste a share code, see the playlist name and song count, then save it as a new playlist. */
fun showImportPlaylistDialog(act: Activity) {
    val errorColor = 0xFFD98C7A.toInt()
    val box = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 20), Ui.dp(act, 8), Ui.dp(act, 20), 0)
    }
    val input = EditText(act).apply {
        hint = "Paste the code here (starts with AWPL1.)"
        setHintTextColor(Prefs.DIM)
        setTextColor(Prefs.INK)
        textSize = 14f
        typeface = Typeface.MONOSPACE
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        background = act.getDrawable(R.drawable.bg_search)
        setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 12), Ui.dp(act, 10))
        minLines = 3
        maxLines = 5
        gravity = Gravity.TOP or Gravity.START
    }
    val preview = Ui.tv(act, "", 13.5f, Prefs.DIM).apply {
        setPadding(0, Ui.dp(act, 10), 0, 0)
        setLineSpacing(0f, 1.2f)
    }
    box.addView(input)
    box.addView(preview)

    val dialog = AlertDialog.Builder(act)
        .setTitle("Import from code")
        .setView(box)
        .setPositiveButton("Import", null)
        .setNegativeButton("Cancel", null)
        .create()
    var parsed: PlaylistShare.Result.Ok? = null
    var importBtn: Button? = null

    fun refresh() {
        val raw = input.text.toString()
        if (raw.isBlank()) {
            parsed = null
            preview.setTextColor(Prefs.DIM)
            preview.text = "Paste a code from another AzureWaves user."
            importBtn?.isEnabled = false
            importBtn?.alpha = 0.45f
            return
        }
        when (val r = PlaylistShare.decode(raw)) {
            is PlaylistShare.Result.Ok -> {
                parsed = r
                preview.setTextColor(Prefs.INK)
                val from = if (Prefs.isUid(r.senderUid)) "\nFrom ${r.senderUid}" else ""
                preview.text = "${r.name}\n${r.tracks.size} ${if (r.tracks.size == 1) "song" else "songs"}$from"
                importBtn?.isEnabled = true
                importBtn?.alpha = 1f
            }
            is PlaylistShare.Result.Error -> {
                parsed = null
                preview.setTextColor(errorColor)
                preview.text = r.message
                importBtn?.isEnabled = false
                importBtn?.alpha = 0.45f
            }
        }
    }
    input.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            refresh()
        }
    })
    dialog.setOnShowListener {
        importBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        importBtn?.setOnClickListener {
            val r = parsed ?: return@setOnClickListener
            val p = Store.importPlaylist(r.name, r.tracks)
            dialog.dismiss()
            Ui.toast(act, "Imported \"${p.name}\" · ${p.tracks.size} songs")
            (act as? MainActivity)?.reload()
        }
        refresh()
    }
    dialog.show()
}

fun circleSwatch(act: Activity, color: Int, selected: Boolean, sizeDp: Int): View {
    val v = View(act)
    v.background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (selected) setStroke(Ui.dp(act, 2), Prefs.INK)
    }
    v.layoutParams = LinearLayout.LayoutParams(Ui.dp(act, sizeDp), Ui.dp(act, sizeDp))
    return v
}

fun trackRowItem(
    act: Activity,
    t: Track,
    onClick: () -> Unit,
    extra: List<Pair<String, () -> Unit>> = emptyList(),
    onChanged: () -> Unit = {}
): RowItem = RowItem(
    title = t.title,
    sub = trackSubtitle(t),
    art = t.artData()?.toString() ?: "",
    onClick = onClick,
    onMore = { showTrackMenu(act, t, extra, onChanged) }
)

private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private fun actionsRow(act: Activity, buttons: List<View>): HorizontalScrollView {
    val row = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(act, 16), Ui.dp(act, 4), Ui.dp(act, 16), Ui.dp(act, 6))
    }
    buttons.forEachIndexed { i, b ->
        (b.layoutParams as? LinearLayout.LayoutParams)?.let { it.setMargins(if (i == 0) 0 else Ui.dp(act, 8), 0, 0, 0) }
        row.addView(b)
    }
    return HorizontalScrollView(act).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        addView(row)
    }
}

// ---------------------------------------------------------------------------
// Home: search entry, recently played, YouTube Music shelves (Latest, Today, Charts)
// ---------------------------------------------------------------------------

class HomeScreen(private val act: MainActivity) {
    private val accent = Prefs.accentColor()
    private val feed = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    val view: View

    init {
        val column = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, Ui.dp(act, 24))
        }
        column.addView(Ui.screenTitle(act, "AzureWaves"))
        column.addView(Ui.tv(act, "YouTube Music and local files · Made by Frz", 12f, Prefs.DIM).apply {
            setPadding(Ui.dp(act, 16), 0, Ui.dp(act, 16), Ui.dp(act, 12))
        })
        val searchBox = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = act.getDrawable(R.drawable.bg_search)
            setPadding(Ui.dp(act, 14), Ui.dp(act, 12), Ui.dp(act, 14), Ui.dp(act, 12))
            isClickable = true
            setOnClickListener { act.showTab(1) }
        }
        val sIcon = Ui.icon(act, R.drawable.ic_search, 22, Prefs.MUTED, ripple = false)
        sIcon.layoutParams = LinearLayout.LayoutParams(Ui.dp(act, 22), Ui.dp(act, 22))
        sIcon.setPadding(0, 0, 0, 0)
        searchBox.addView(sIcon)
        searchBox.addView(Ui.tv(act, "Search YouTube Music", 14f, Prefs.MUTED).apply {
            setPadding(Ui.dp(act, 10), 0, 0, 0)
        })
        column.addView(searchBox, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            setMargins(Ui.dp(act, 16), 0, Ui.dp(act, 16), Ui.dp(act, 4))
        })
        column.addView(feed)
        view = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            addView(column)
        }
        load()
    }

    private fun load() {
        feed.removeAllViews()
        val recent = Store.recent()
        if (recent.isNotEmpty()) {
            feed.addView(shelfView(act, "Recently played", "On this phone", recent.take(12)))
        }
        val cache = YouTube.HomeCache
        if (cache.fresh) {
            cache.shelves?.forEach { feed.addView(shelfView(act, it.title, it.subtitle, it.tracks)) }
            return
        }
        val loading = Ui.tv(act, "Loading YouTube Music…", 14f, Prefs.DIM).apply {
            setPadding(Ui.dp(act, 16), Ui.dp(act, 22), Ui.dp(act, 16), Ui.dp(act, 16))
        }
        feed.addView(loading)
        Thread {
            val result = runCatching { YouTube.fetchHome() }
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                feed.removeView(loading)
                result.onSuccess { shelves: List<HomeShelf> ->
                    YouTube.HomeCache.shelves = shelves
                    YouTube.HomeCache.loadedAt = System.currentTimeMillis()
                    shelves.forEach { feed.addView(shelfView(act, it.title, it.subtitle, it.tracks)) }
                }.onFailure { e ->
                    feed.addView(errorBlock(e.message ?: "Network error"))
                }
            }
        }.start()
    }

    private fun errorBlock(msg: String): View {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(act, 16), Ui.dp(act, 18), Ui.dp(act, 16), Ui.dp(act, 8))
        }
        box.addView(Ui.tv(act, "Could not load YouTube Music", 15f, Prefs.INK, medium = true))
        box.addView(Ui.tv(act, msg, 12f, Prefs.DIM).apply {
            setPadding(0, Ui.dp(act, 4), 0, Ui.dp(act, 4))
        })
        box.addView(Ui.tv(act, "Check your internet connection and try again.", 12f, Prefs.DIM))
        box.addView(Ui.pill(act, "Retry", true, accent) { load() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = Ui.dp(act, 10)
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.START }
        })
        return box
    }
}

fun shelfView(act: MainActivity, title: String, subtitle: String, tracks: List<Track>): View {
    val col = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, Ui.dp(act, 10), 0, Ui.dp(act, 4))
    }
    val head = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 16), 0, Ui.dp(act, 16), Ui.dp(act, 6))
    }
    head.addView(Ui.tv(act, title, 17f, Prefs.INK, medium = true))
    if (subtitle.isNotEmpty()) {
        head.addView(Ui.tv(act, subtitle, 12f, Prefs.DIM).apply { setPadding(0, Ui.dp(act, 2), 0, 0) })
    }
    col.addView(head)
    val rv = Ui.horizontal(act)
    rv.setHasFixedSize(true)
    rv.setPadding(Ui.dp(act, 16), 0, Ui.dp(act, 4), 0)
    val adapter = SimpleAdapter<Track>(R.layout.item_card) { v, t, i ->
        v.findViewById<TextView>(R.id.card_title).text = t.title
        v.findViewById<TextView>(R.id.card_sub).text = t.artist
        Ui.cover(v.findViewById(R.id.card_art), t.artData()?.toString(), 320)
        v.setOnClickListener { playTracks(act, tracks, i) }
        v.setOnLongClickListener {
            showTrackMenu(act, t)
            true
        }
    }
    adapter.submit(tracks)
    rv.adapter = adapter
    rv.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
    col.addView(rv)
    return col
}

// ---------------------------------------------------------------------------
// Search: YouTube Music songs, albums, playlists
// ---------------------------------------------------------------------------

class SearchScreen(private val act: MainActivity) {
    private val accent = Prefs.accentColor()
    private val adapter = SimpleAdapter<RowItem>(R.layout.item_track) { v, item, _ -> bindRow(act, v, item) }
    private val list = Ui.verticalRecycler(act)
    private val status = Ui.tv(act, "Search YouTube Music", 14f, Prefs.DIM).apply {
        gravity = Gravity.CENTER
        setPadding(Ui.dp(act, 24), Ui.dp(act, 36), Ui.dp(act, 24), Ui.dp(act, 36))
    }
    private val input = EditText(act).apply {
        hint = "Songs, albums, artists"
        setHintTextColor(Prefs.MUTED)
        setTextColor(Prefs.INK)
        textSize = 15f
        setSingleLine(true)
        background = null
        setPadding(0, Ui.dp(act, 2), 0, Ui.dp(act, 2))
        imeOptions = EditorInfo.IME_ACTION_SEARCH
    }
    private val chips = ArrayList<Pair<String, TextView>>()
    private var kind = "Song"
    private var token = 0
    val view: View

    init {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        root.addView(Ui.headerRow(act, "Search", null))

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = act.getDrawable(R.drawable.bg_search)
            setPadding(Ui.dp(act, 14), Ui.dp(act, 6), Ui.dp(act, 6), Ui.dp(act, 6))
        }
        box.addView(input, LinearLayout.LayoutParams(0, WRAP, 1f))
        val go = Ui.iconButton(act, R.drawable.ic_search, 40, accent) { runSearch() }
        box.addView(go)
        root.addView(box, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            setMargins(Ui.dp(act, 16), Ui.dp(act, 2), Ui.dp(act, 16), Ui.dp(act, 6))
        })
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch()
                true
            } else false
        }

        val chipRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(act, 12), Ui.dp(act, 2), Ui.dp(act, 12), Ui.dp(act, 4))
        }
        listOf("Song", "Album", "Playlist").forEach { k ->
            val label = when (k) {
                "Song" -> "Songs"
                "Album" -> "Albums"
                else -> "Playlists"
            }
            val chip = Ui.pill(act, label, k == kind, accent) {
                kind = k
                refreshChips()
                runSearch()
            }
            (chip.layoutParams as LinearLayout.LayoutParams).setMargins(Ui.dp(act, 4), 0, Ui.dp(act, 4), 0)
            chipRow.addView(chip)
            chips.add(k to chip)
        }
        val scroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(chipRow)
        }
        root.addView(scroll)

        root.addView(status)
        list.adapter = adapter
        list.visibility = View.GONE
        root.addView(list, LinearLayout.LayoutParams(MATCH, 0, 1f))
        view = root
    }

    private fun refreshChips() {
        chips.forEach { (k, chip) ->
            val on = k == kind
            chip.setTextColor(if (on) 0xFF241A0C.toInt() else Prefs.INK)
            chip.backgroundTintList = android.content.res.ColorStateList.valueOf(if (on) accent else Prefs.PANEL2)
        }
    }

    private fun runSearch() {
        val q = input.text.toString().trim()
        if (q.isEmpty()) {
            status.text = "Search YouTube Music"
            status.visibility = View.VISIBLE
            list.visibility = View.GONE
            return
        }
        val myToken = ++token
        val myKind = kind
        status.text = "Searching…"
        status.visibility = View.VISIBLE
        list.visibility = View.GONE
        Thread {
            val result = runCatching {
                when (myKind) {
                    "Song" -> YouTube.searchSongs(q, 30)
                    "Album" -> YouTube.searchCollections(q, "Album", 20)
                    else -> YouTube.searchCollections(q, "Playlist", 20)
                }
            }
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing || myToken != token) return@runOnUiThread
                result.onSuccess { data ->
                    if (myKind == "Song") {
                        @Suppress("UNCHECKED_CAST")
                        val tracks = data as List<Track>
                        if (tracks.isEmpty()) {
                            status.text = "No songs found for \"$q\""
                            status.visibility = View.VISIBLE
                            list.visibility = View.GONE
                        } else {
                            status.visibility = View.GONE
                            adapter.submit(tracks.mapIndexed { i, t -> trackRowItem(act, t, { playTracks(act, tracks, i) }) })
                            list.visibility = View.VISIBLE
                        }
                    } else {
                        @Suppress("UNCHECKED_CAST")
                        val items = data as List<ResultItem>
                        if (items.isEmpty()) {
                            status.text = "No ${if (myKind == "Album") "albums" else "playlists"} found for \"$q\""
                            status.visibility = View.VISIBLE
                            list.visibility = View.GONE
                        } else {
                            status.visibility = View.GONE
                            adapter.submit(items.map { item ->
                                RowItem(
                                    title = item.title,
                                    sub = "${item.kind} · ${item.subtitle}",
                                    art = item.thumbnail,
                                    onClick = { act.open { ytCollectionScreen(act, item.browseId, item.title, item.subtitle, item.thumbnail) } }
                                )
                            })
                            list.visibility = View.VISIBLE
                        }
                    }
                }.onFailure { e ->
                    status.text = "Search failed: ${e.message ?: "network error"}"
                    status.visibility = View.VISIBLE
                    list.visibility = View.GONE
                }
            }
        }.start()
    }
}

// ---------------------------------------------------------------------------
// Local files: Songs, Albums, Artists, Folders
// ---------------------------------------------------------------------------

class LocalScreen(private val act: MainActivity) {
    val view: View

    init {
        view = if (!act.hasAudioPermission()) {
            val box = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(Ui.dp(act, 28), Ui.dp(act, 40), Ui.dp(act, 28), Ui.dp(act, 28))
            }
            val ic = Ui.icon(act, R.drawable.ic_library, 56, Prefs.accentColor(), ripple = false)
            ic.layoutParams = LinearLayout.LayoutParams(Ui.dp(act, 56), Ui.dp(act, 56))
            box.addView(ic)
            box.addView(Ui.tv(act, "Local music", 20f, Prefs.INK, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(act, 14), 0, Ui.dp(act, 6))
            })
            box.addView(Ui.tv(act, "Allow access to your audio files to play songs saved on this phone. YouTube Music search works without it.", 14f, Prefs.DIM).apply {
                gravity = Gravity.CENTER
            })
            box.addView(Ui.pill(act, "Allow access", true, Prefs.accentColor()) { act.requestAudioPermission() }, LinearLayout.LayoutParams(WRAP, WRAP).apply {
                topMargin = Ui.dp(act, 18)
                gravity = Gravity.CENTER_HORIZONTAL
            })
            box
        } else {
            LocalList(act).view
        }
    }
}

private class LocalList(private val act: MainActivity) {
    private val accent = Prefs.accentColor()
    private val adapter = SimpleAdapter<RowItem>(R.layout.item_track) { v, item, _ -> bindRow(act, v, item) }
    private val list = Ui.verticalRecycler(act)
    private var currentTab = 0
    private val tabs = listOf("Songs", "Albums", "Artists", "Folders")
    private val tabButtons = ArrayList<TextView>()
    val view: View

    init {
        val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        root.addView(Ui.headerRow(act, "Local", null))
        val scroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(Ui.dp(act, 12), 0, Ui.dp(act, 12), 0)
        }
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, Ui.dp(act, 2), 0, Ui.dp(act, 4))
        }
        tabs.forEachIndexed { i, label ->
            val b = Ui.pill(act, label, i == 0, accent) { select(i) }
            (b.layoutParams as LinearLayout.LayoutParams).setMargins(Ui.dp(act, 4), 0, Ui.dp(act, 4), 0)
            row.addView(b)
            tabButtons.add(b)
        }
        scroll.addView(row)
        root.addView(scroll)
        list.adapter = adapter
        root.addView(list, LinearLayout.LayoutParams(MATCH, 0, 1f))
        view = root
        fill()
    }

    private fun select(i: Int) {
        if (currentTab == i) return
        currentTab = i
        tabButtons.forEachIndexed { index, b ->
            val on = index == i
            b.setTextColor(if (on) 0xFF241A0C.toInt() else Prefs.INK)
            b.backgroundTintList = android.content.res.ColorStateList.valueOf(if (on) accent else Prefs.PANEL2)
        }
        fill()
    }

    private fun fill() {
        if (act.isScanning()) {
            adapter.submit(listOf(RowItem("Scanning your phone…", "Looking for audio files", iconRes = R.drawable.ic_note)))
            return
        }
        val rows: List<RowItem> = when (currentTab) {
            0 -> {
                val tracks = LibraryRepo.tracks
                tracks.mapIndexed { i, t -> trackRowItem(act, t, { playTracks(act, tracks, i) }) }
            }
            1 -> LibraryRepo.albums().map { a ->
                RowItem(a.name, "${a.artist} · ${a.count} songs", art = LibraryRepo.artUri(a.id).toString(), onClick = {
                    act.open { localCollectionScreen(act, a.name, "${a.artist} · ${a.count} songs", { LibraryRepo.byAlbum(a.id) }) }
                })
            }
            2 -> LibraryRepo.artists().map { a ->
                RowItem(a.name, "${a.count} songs", iconRes = R.drawable.ic_person, onClick = {
                    act.open { localCollectionScreen(act, a.name, "${a.count} songs", { LibraryRepo.byArtist(a.name) }) }
                })
            }
            else -> LibraryRepo.folders().map { f ->
                RowItem(f.name, "${f.count} songs", iconRes = R.drawable.ic_folder, onClick = {
                    act.open { localCollectionScreen(act, f.name, "${f.count} songs", { LibraryRepo.byFolder(f.path) }) }
                })
            }
        }
        if (rows.isEmpty()) {
            adapter.submit(listOf(RowItem("No local songs found", "Add music to this phone, then tap Settings › Rescan", iconRes = R.drawable.ic_note)))
        } else {
            adapter.submit(rows)
        }
    }
}

fun localCollectionScreen(act: MainActivity, title: String, subtitle: String, tracksProvider: () -> List<Track>): View {
    val accent = Prefs.accentColor()
    val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    val tracks = tracksProvider()
    val adapter = SimpleAdapter<RowItem>(R.layout.item_track) { v, item, _ -> bindRow(act, v, item) }
    val head = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 16), Ui.dp(act, 14), Ui.dp(act, 16), 0)
    }
    head.addView(Ui.tv(act, title, 20f, Prefs.INK, medium = true))
    head.addView(Ui.tv(act, subtitle, 13f, Prefs.DIM).apply { setPadding(0, Ui.dp(act, 2), 0, 0) })
    root.addView(head)
    root.addView(
        actionsRow(
            act,
            listOf(
                Ui.pill(act, "Play", true, accent) { playTracks(act, tracks, 0) },
                Ui.pill(act, "Shuffle", false, accent) { playTracks(act, tracks, 0, true) }
            )
        )
    )
    if (tracks.isEmpty()) {
        root.addView(Ui.emptyText(act, "No songs here yet."))
    } else {
        adapter.submit(tracks.mapIndexed { i, t -> trackRowItem(act, t, { playTracks(act, tracks, i) }) })
        val rv = Ui.verticalRecycler(act)
        rv.adapter = adapter
        root.addView(rv, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }
    return root
}

// ---------------------------------------------------------------------------
// Playlists, Liked Songs, saved YouTube albums and playlists
// ---------------------------------------------------------------------------

class PlaylistsScreen(private val act: MainActivity) {
    private val accent = Prefs.accentColor()
    private val rows = ArrayList<RowItem>()

    val view: View = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        addView(
            Ui.headerRow(
                act, "Playlists",
                Ui.pill(act, "+ New", true, accent) {
                    promptPlaylistName(act, "New playlist") { name ->
                        Store.createPlaylist(name)
                        act.reload()
                    }
                }
            )
        )
        addView(
            actionsRow(
                act,
                listOf(
                    Ui.pill(act, "Import from code", false, accent) { showImportPlaylistDialog(act) },
                    Ui.pill(act, "Your UID: ${Prefs.uid().ifEmpty { "AW-????" }}", false, accent) {
                        val uid = Prefs.uid()
                        if (uid.isNotEmpty()) {
                            copyToClipboard(act, "AzureWaves UID", uid)
                            Ui.toast(act, "Your UID copied: $uid")
                        }
                    }
                )
            )
        )
        rows.add(
            RowItem(
                "Liked Songs", "${Store.favorites().size} songs", iconRes = R.drawable.ic_heart,
                onClick = { act.open { likedSongsScreen(act) } }
            )
        )
        Store.playlists().forEach { p ->
            rows.add(
                RowItem(
                    p.name, "${p.tracks.size} songs", iconRes = R.drawable.ic_queue,
                    onClick = { act.open { playlistDetailScreen(act, p.id) } },
                    onMore = {
                        AlertDialog.Builder(act)
                            .setTitle(p.name)
                            .setItems(arrayOf("Share", "Rename", "Delete")) { _, which ->
                                if (which == 0) {
                                    showSharePlaylistDialog(act, p)
                                } else if (which == 1) {
                                    promptPlaylistName(act, "Rename playlist", p.name) { name ->
                                        Store.renamePlaylist(p.id, name)
                                        act.reload()
                                    }
                                } else {
                                    AlertDialog.Builder(act)
                                        .setTitle("Delete \"${p.name}\"?")
                                        .setMessage("The playlist is removed. Your songs stay in the library.")
                                        .setPositiveButton("Delete") { _, _ ->
                                            Store.deletePlaylist(p.id)
                                            act.reload()
                                        }
                                        .setNegativeButton("Cancel", null)
                                        .show()
                                }
                            }
                            .show()
                    }
                )
            )
        }
        val saved = Store.collections()
        if (saved.isNotEmpty()) {
            rows.add(RowItem("Saved from YouTube Music", isHeader = true))
            saved.forEach { c ->
                rows.add(
                    RowItem(
                        c.name, c.subtitle.ifEmpty { "${c.tracks.size} songs" }, art = c.thumbnail,
                        onClick = { act.open { ytCollectionScreen(act, c.browseId, c.name, c.subtitle, c.thumbnail) } },
                        onMore = {
                            AlertDialog.Builder(act)
                                .setTitle("Remove \"${c.name}\"?")
                                .setMessage("It is removed from your saved albums and playlists.")
                                .setPositiveButton("Remove") { _, _ ->
                                    Store.removeCollection(c.browseId)
                                    act.reload()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    )
                )
            }
        } else if (Store.playlists().isEmpty()) {
            rows.add(RowItem("No playlists yet", "Tap + New, or use ⋮ on a song to add it to a playlist. To import a friend's playlist, tap Import from code.", isHeader = true))
        }
        val adapter = SimpleAdapter<RowItem>(R.layout.item_track) { v, item, _ -> bindRow(act, v, item) }
        adapter.submit(rows)
        val rv = Ui.verticalRecycler(act)
        rv.adapter = adapter
        addView(rv, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }
}

fun playlistDetailScreen(act: MainActivity, playlistId: String): View {
    val accent = Prefs.accentColor()
    val p = Store.playlist(playlistId) ?: return Ui.emptyText(act, "Playlist not found.")
    val tracks = p.tracks
    val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

    val head = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 16), Ui.dp(act, 14), Ui.dp(act, 16), 0)
    }
    head.addView(Ui.tv(act, p.name, 22f, Prefs.INK, medium = true))
    head.addView(Ui.tv(act, "${tracks.size} songs", 13f, Prefs.DIM).apply { setPadding(0, Ui.dp(act, 2), 0, 0) })
    root.addView(head)

    val rename = Ui.iconButton(act, R.drawable.ic_edit, 38, Prefs.DIM) {
        promptPlaylistName(act, "Rename playlist", p.name) { name ->
            Store.renamePlaylist(p.id, name)
            act.reload()
        }
    }
    val delete = Ui.iconButton(act, R.drawable.ic_delete, 38, Prefs.DIM) {
        AlertDialog.Builder(act)
            .setTitle("Delete \"${p.name}\"?")
            .setMessage("The playlist is removed. Your songs stay in the library.")
            .setPositiveButton("Delete") { _, _ ->
                Store.deletePlaylist(p.id)
                @Suppress("DEPRECATION")
                act.onBackPressed()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
    root.addView(
        actionsRow(
            act,
            listOf(
                Ui.pill(act, "Play", true, accent) { playTracks(act, tracks, 0) },
                Ui.pill(act, "Shuffle", false, accent) { playTracks(act, tracks, 0, true) },
                Ui.pill(act, "+ Add songs", false, accent) { showAddSongsDialog(act, p.id) },
                Ui.pill(act, "Share", false, accent) { showSharePlaylistDialog(act, p) },
                rename,
                delete
            )
        )
    )
    if (tracks.isEmpty()) {
        root.addView(Ui.emptyText(act, "No songs yet.\nUse ⋮ on any song and pick \"Add to playlist\", or tap \"+ Add songs\" for local files."))
    } else {
        val adapter = SimpleAdapter<RowItem>(R.layout.item_track) { v, item, _ -> bindRow(act, v, item) }
        adapter.submit(tracks.mapIndexed { i, t ->
            trackRowItem(
                act, t, { playTracks(act, tracks, i) },
                extra = listOf(
                    "Move up" to { Store.moveInPlaylist(p.id, t.id, true); act.reload() },
                    "Move down" to { Store.moveInPlaylist(p.id, t.id, false); act.reload() },
                    "Remove from playlist" to { Store.removeFromPlaylist(p.id, t.id); act.reload() }
                )
            )
        })
        val rv = Ui.verticalRecycler(act)
        rv.adapter = adapter
        root.addView(rv, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }
    return root
}

fun showAddSongsDialog(act: MainActivity, playlistId: String) {
    val all = LibraryRepo.tracks
    val inList = HashSet(Store.playlist(playlistId)?.tracks?.map { it.id } ?: emptyList())
    val adapter = SimpleAdapter<Track>(R.layout.item_pick) { v, t, _ ->
        v.findViewById<TextView>(R.id.row_title).text = t.title
        v.findViewById<TextView>(R.id.row_sub).text = "${t.artist} · ${t.album}"
        val box = v.findViewById<CheckBox>(R.id.pick_box)
        box.isChecked = inList.contains(t.id)
        v.setOnClickListener {
            if (inList.contains(t.id)) {
                Store.removeFromPlaylist(playlistId, t.id)
                inList.remove(t.id)
            } else if (Store.addToPlaylist(playlistId, t)) {
                inList.add(t.id)
            }
            box.isChecked = inList.contains(t.id)
        }
    }
    val rv = Ui.verticalRecycler(act)
    rv.adapter = adapter
    adapter.submit(all)
    val search = EditText(act).apply {
        hint = "Search local songs"
        setHintTextColor(Prefs.DIM)
        setTextColor(Prefs.INK)
        textSize = 14f
        setSingleLine(true)
        background = act.getDrawable(R.drawable.bg_search)
        setPadding(Ui.dp(act, 12), Ui.dp(act, 9), Ui.dp(act, 12), Ui.dp(act, 9))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                adapter.submit(if (q.isEmpty()) all else all.filter { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) })
            }
        })
    }
    val box = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 16), Ui.dp(act, 6), Ui.dp(act, 16), 0)
        addView(search)
        if (all.isEmpty()) {
            addView(Ui.tv(act, "No local songs on this phone. Add songs from Search with the ⋮ menu instead.", 13f, Prefs.DIM).apply {
                setPadding(0, Ui.dp(act, 12), 0, Ui.dp(act, 12))
            })
        } else {
            addView(rv, LinearLayout.LayoutParams(MATCH, Ui.dp(act, 300)).apply { topMargin = Ui.dp(act, 8) })
        }
    }
    AlertDialog.Builder(act)
        .setTitle("Add local songs")
        .setView(box)
        .setPositiveButton("Done") { _, _ -> act.reload() }
        .setOnDismissListener { act.reload() }
        .show()
}

fun likedSongsScreen(act: MainActivity): View {
    val accent = Prefs.accentColor()
    val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    val tracks = Store.favorites()
    val head = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 16), Ui.dp(act, 14), Ui.dp(act, 16), 0)
    }
    head.addView(Ui.tv(act, "Liked Songs", 22f, Prefs.INK, medium = true))
    head.addView(Ui.tv(act, "${tracks.size} songs", 13f, Prefs.DIM).apply { setPadding(0, Ui.dp(act, 2), 0, 0) })
    root.addView(head)
    root.addView(
        actionsRow(
            act,
            listOf(
                Ui.pill(act, "Play", true, accent) { playTracks(act, tracks, 0) },
                Ui.pill(act, "Shuffle", false, accent) { playTracks(act, tracks, 0, true) }
            )
        )
    )
    if (tracks.isEmpty()) {
        root.addView(Ui.emptyText(act, "Songs you like show up here. Tap the heart on any song."))
    } else {
        val adapter = SimpleAdapter<RowItem>(R.layout.item_track) { v, item, _ -> bindRow(act, v, item) }
        adapter.submit(tracks.mapIndexed { i, t ->
            trackRowItem(
                act, t, { playTracks(act, tracks, i) },
                extra = listOf("Remove from Liked Songs" to {
                    Store.toggleFavorite(t)
                    act.reload()
                })
            )
        })
        val rv = Ui.verticalRecycler(act)
        rv.adapter = adapter
        root.addView(rv, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }
    return root
}

/** Album or playlist from YouTube Music (search result or saved). Loads its songs with browse(). */
fun ytCollectionScreen(
    act: MainActivity,
    browseId: String,
    name: String,
    subtitle: String,
    thumbnail: String
): View {
    val accent = Prefs.accentColor()
    val isAlbum = browseId.startsWith("MPREb_")
    val fallbackArtist = if (isAlbum) subtitle.substringBefore(" · ").substringBefore(" • ").trim() else ""
    val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    val adapter = SimpleAdapter<RowItem>(R.layout.item_track) { v, item, _ -> bindRow(act, v, item) }
    val rv = Ui.verticalRecycler(act)
    rv.adapter = adapter
    val status = Ui.tv(act, "Loading songs…", 14f, Prefs.DIM).apply {
        gravity = Gravity.CENTER
        setPadding(Ui.dp(act, 24), Ui.dp(act, 30), Ui.dp(act, 24), Ui.dp(act, 30))
    }
    var tracks: List<Track> = Store.collection(browseId)?.tracks ?: emptyList()

    lateinit var playBtn: TextView
    lateinit var shuffleBtn: TextView
    lateinit var saveBtn: TextView

    fun refreshSaveLabel() {
        val saved = Store.collection(browseId) != null
        saveBtn.text = if (saved) "Saved ✓" else "Save"
        saveBtn.setTextColor(if (saved) accent else Prefs.INK)
        saveBtn.backgroundTintList = android.content.res.ColorStateList.valueOf(Prefs.PANEL2)
    }

    playBtn = Ui.pill(act, "Play", true, accent) { playTracks(act, tracks, 0) }
    shuffleBtn = Ui.pill(act, "Shuffle", false, accent) { playTracks(act, tracks, 0, true) }
    saveBtn = Ui.pill(act, "Save", false, accent) {
        if (tracks.isEmpty()) {
            Ui.toast(act, "Songs are still loading")
        } else if (Store.collection(browseId) != null) {
            Store.removeCollection(browseId)
            refreshSaveLabel()
            Ui.toast(act, "Removed from your library")
        } else {
            Store.saveCollection(Collection(browseId, name, subtitle, thumbnail, browseId, tracks))
            refreshSaveLabel()
            Ui.toast(act, "Saved to your library")
        }
    }
    refreshSaveLabel()

    val head = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(act, 16), Ui.dp(act, 14), Ui.dp(act, 16), 0)
    }
    head.addView(Ui.tv(act, name, 20f, Prefs.INK, medium = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
    if (subtitle.isNotEmpty()) {
        head.addView(Ui.tv(act, subtitle, 13f, Prefs.DIM).apply { setPadding(0, Ui.dp(act, 2), 0, 0) })
    } else {
        head.addView(Ui.tv(act, if (browseId.startsWith("MPREb_")) "Album · YouTube Music" else "Playlist · YouTube Music", 13f, Prefs.DIM).apply {
            setPadding(0, Ui.dp(act, 2), 0, 0)
        })
    }
    root.addView(head)
    root.addView(actionsRow(act, listOf(playBtn, shuffleBtn, saveBtn)))
    root.addView(status)
    rv.visibility = View.GONE
    root.addView(rv, LinearLayout.LayoutParams(MATCH, 0, 1f))

    fun show(list: List<Track>) {
        status.visibility = View.GONE
        if (list.isEmpty()) {
            status.text = "No songs found in this ${if (browseId.startsWith("MPREb_")) "album" else "playlist"}."
            status.visibility = View.VISIBLE
            rv.visibility = View.GONE
            return
        }
        adapter.submit(list.mapIndexed { i, t -> trackRowItem(act, t, { playTracks(act, list, i) }) })
        rv.visibility = View.VISIBLE
    }

    fun load() {
        if (tracks.isNotEmpty()) {
            show(tracks)
            return
        }
        status.text = "Loading songs…"
        status.visibility = View.VISIBLE
        rv.visibility = View.GONE
        Thread {
            val result = runCatching { YouTube.browse(browseId, 120, fallbackArtist) }
            act.runOnUiThread {
                if (act.isDestroyed || act.isFinishing) return@runOnUiThread
                result.onSuccess { list ->
                    tracks = list
                    if (list.isNotEmpty() && Store.collection(browseId) != null) {
                        Store.saveCollection(Collection(browseId, name, subtitle, thumbnail, browseId, list))
                    }
                    show(list)
                }.onFailure { e ->
                    status.text = "Could not load songs: ${e.message ?: "network error"}"
                    status.visibility = View.VISIBLE
                    rv.visibility = View.GONE
                }
            }
        }.start()
    }
    load()
    return root
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

class SettingsScreen(private val act: MainActivity) {
    private val accent = Prefs.accentColor()

    val view: View = ScrollView(act).apply {
        isVerticalScrollBarEnabled = false
        addView(buildContent())
    }

    private fun section(title: String, hint: String = ""): LinearLayout {
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.getDrawable(R.drawable.bg_card)
            setPadding(Ui.dp(act, 16), Ui.dp(act, 14), Ui.dp(act, 16), Ui.dp(act, 14))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                setMargins(Ui.dp(act, 16), 0, Ui.dp(act, 16), Ui.dp(act, 12))
            }
        }
        col.addView(Ui.tv(act, title, 15f, Prefs.INK, medium = true))
        if (hint.isNotEmpty()) {
            col.addView(Ui.tv(act, hint, 12f, Prefs.DIM).apply {
                setPadding(0, Ui.dp(act, 3), 0, Ui.dp(act, 8))
            })
        }
        return col
    }

    private fun buildContent(): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, Ui.dp(act, 24))
        }
        root.addView(Ui.screenTitle(act, "Settings"))

        // Accent color
        val accentSec = section("Accent color", "Warm tones only. The default is Amber.")
        val swatchRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(act, 6), 0, 0)
        }
        Prefs.ACCENTS.forEachIndexed { i, (_, color) ->
            val sw = circleSwatch(act, color, i == Prefs.accentIndex(), 36)
            sw.setOnClickListener {
                Prefs.setAccentIndex(i)
                act.recreate()
            }
            swatchRow.addView(sw, LinearLayout.LayoutParams(Ui.dp(act, 36), Ui.dp(act, 36)).apply {
                marginEnd = Ui.dp(act, 14)
            })
        }
        accentSec.addView(swatchRow)
        accentSec.addView(Ui.tv(act, "Current: ${Prefs.ACCENTS[Prefs.accentIndex()].first}", 12.5f, Prefs.DIM).apply {
            setPadding(0, Ui.dp(act, 8), 0, 0)
        })
        root.addView(accentSec)

        // Equalizer
        val eqSec = section("Equalizer", "Uses the Android built-in audio effect on the player session.")
        val eqRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val presets = listOf("Off", "Flat", "Bass", "Vocal", "Treble", "Electronic")
        val current = Prefs.eqPreset()
        presets.forEach { name ->
            val b = Ui.pill(act, name, name == current, accent) {
                Prefs.setEqPreset(name)
                PlaybackService.instance?.applyEq()
                act.reload()
            }
            (b.layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, Ui.dp(act, 6), 0)
            eqRow.addView(b)
        }
        eqSec.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            addView(eqRow)
        })
        root.addView(eqSec)

        // Local library
        val libSec = section("Local music", "AzureWaves also plays audio files saved on this phone.")
        libSec.addView(Ui.tv(act, "${LibraryRepo.tracks.size} songs on this phone", 13f, Prefs.DIM).apply {
            setPadding(0, Ui.dp(act, 2), 0, Ui.dp(act, 8))
        })
        libSec.addView(Ui.pill(act, "Rescan local music", true, accent) {
            if (act.hasAudioPermission()) {
                Ui.toast(act, "Scanning your phone…")
                act.ensureScan()
            } else {
                act.requestAudioPermission()
            }
        })
        root.addView(libSec)

        // Sharing
        val shareSec = section("Sharing", "Your short UID is shown to other users when you share a playlist.")
        shareSec.addView(Ui.tv(act, Prefs.uid().ifEmpty { "AW-????" }, 18f, accent, medium = true).apply {
            setPadding(0, Ui.dp(act, 2), 0, Ui.dp(act, 6))
            setTextIsSelectable(true)
        })
        shareSec.addView(Ui.tv(act, "Share a playlist: Playlists › ⋮ › Share. Import one: Playlists › Import from code. Share codes work without internet.", 12.5f, Prefs.DIM).apply {
            setLineSpacing(0f, 1.2f)
        })
        root.addView(shareSec)

        // About
        val about = section("About")
        val aboutRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(act, 8), 0, 0)
        }
        val logo = ImageView(act).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(act, 56), Ui.dp(act, 56))
            setImageResource(R.drawable.ic_launcher_foreground)
            background = Ui.round(0xFF1B1815.toInt(), 14)
            setPadding(Ui.dp(act, 2), Ui.dp(act, 2), Ui.dp(act, 2), Ui.dp(act, 2))
        }
        aboutRow.addView(logo)
        val aboutText = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(act, 14), 0, 0, 0)
        }
        aboutText.addView(Ui.tv(act, "AzureWaves", 17f, Prefs.INK, medium = true))
        aboutText.addView(Ui.tv(act, "Version 1.2.0 · Android", 12f, Prefs.DIM))
        aboutText.addView(Ui.tv(act, "Made by Frz", 13f, accent, medium = true).apply {
            setPadding(0, Ui.dp(act, 4), 0, 0)
        })
        aboutText.addView(Ui.tv(act, "4VILL LABS", 11f, Prefs.MUTED))
        aboutRow.addView(aboutText)
        about.addView(aboutRow)
        about.addView(Ui.tv(act, "AzureWaves searches and streams YouTube Music (same youtubei API as the desktop app) and also plays local files. Built with Kotlin and Media3 (ExoPlayer). No accounts, no ads, no analytics, no background sync.", 12.5f, Prefs.DIM).apply {
            setPadding(0, Ui.dp(act, 10), 0, 0)
            setLineSpacing(0f, 1.25f)
        })
        root.addView(about)

        return root
    }
}
