package com.fourvill.azurewaves

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.fourvill.azurewaves.data.Collection
import com.fourvill.azurewaves.data.Store
import com.fourvill.azurewaves.data.Track
import com.fourvill.azurewaves.net.HomeShelf
import com.fourvill.azurewaves.net.YouTube
import com.fourvill.azurewaves.ui.MainActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders the app screens with Robolectric's native graphics at phone sizes and writes PNGs to
 * build/screenshots. This is a layout check, not a UI test: the build script can copy the PNGs
 * out for review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenshotTest {
    private val sampleTracks = listOf(
        Track("kJQP7kiw5Fk", "Despacito", "Luis Fonsi, Daddy Yankee", "Despacito", 282_000, ""),
        Track("JGwWNGJdvx8", "Shape of You", "Ed Sheeran", "Divide", 263_000, ""),
        Track("xTvyyoF_LZY", "Kesariya", "Pritam, Arijit Singh, Amitabh Bhattacharya", "Brahmastra", 269_000, ""),
        Track("MJyKN-8UncM", "Shayad", "Pritam & Arijit Singh", "Love Aaj Kal", 248_000, ""),
        Track("aDFEb_W2t1Y", "Pal", "Javed - Mohsin, Arijit Singh", "Pal Pal Dil Ke Paas", 248_000, "")
    )

    private fun seed() {
        Store.toggleFavorite(sampleTracks[0])
        Store.toggleFavorite(sampleTracks[1])
        Store.addRecent(sampleTracks[2])
        Store.addRecent(sampleTracks[0])
        Store.addRecent(sampleTracks[3])
        if (Store.playlists().isEmpty()) {
            val p = Store.createPlaylist("Chill Mix")
            Store.addToPlaylist(p.id, sampleTracks[0])
            Store.addToPlaylist(p.id, sampleTracks[2])
            Store.addToPlaylist(p.id, sampleTracks[4])
        }
        Store.saveCollection(
            Collection("MPREb_H647khRwcJr", "Arijit Singh (All Time Hits)", "Arijit Singh · 2023", "", "MPREb_H647khRwcJr", sampleTracks)
        )
        YouTube.HomeCache.shelves = listOf(
            HomeShelf("latest", "Latest", "New songs this week (2026)", sampleTracks),
            HomeShelf("today", "Today", "Trending on YouTube Music today", sampleTracks.reversed())
        )
        YouTube.HomeCache.loadedAt = System.currentTimeMillis()
    }

    private fun capture(view: View, name: String) {
        println("SCREENSHOT $name size=${view.width}x${view.height}")
        val w = view.width
        val h = view.height
        require(w > 0 && h > 0) { "View $name has no size" }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        view.draw(canvas)
        val dir = File("build/screenshots").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun layout(act: MainActivity) {
        val dm = act.resources.displayMetrics
        val decor = act.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, dm.widthPixels, dm.heightPixels)
    }

    // create() only, then measure and lay out by hand. setup() would start the activity and
    // bind the media service, which Robolectric cannot simulate for media3.
    private fun launch(): MainActivity {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val act = controller.get()
        seed()
        act.reload()
        layout(act)
        return act
    }

    private fun shot(act: MainActivity, suffix: String) {
        layout(act)
        val decor = act.window.decorView
        capture(decor, "${suffix}_${decor.width}x${decor.height}")
    }

    private fun findEditText(v: View?): android.widget.EditText? {
        if (v == null) return null
        if (v is android.widget.EditText) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findEditText(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun dismissDialog() {
        org.robolectric.shadows.ShadowDialog.getLatestDialog()?.dismiss()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun shotDialog(act: MainActivity, name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        if (dialog == null) {
            println("DIALOG $name MISSING")
            return
        }
        val decor = dialog.window!!.decorView
        val dm = act.resources.displayMetrics
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.AT_MOST)
        )
        decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
        println("DIALOG $name size=${decor.measuredWidth}x${decor.measuredHeight}")
        if (decor.measuredWidth > 0 && decor.measuredHeight > 0) capture(decor, name)
    }

    private fun runAll(suffix: String) {
        val act = launch()
        shot(act, "01_home_$suffix")
        act.showTab(1)
        shot(act, "02_search_$suffix")
        act.showTab(2)
        shot(act, "03_local_$suffix")
        act.showTab(3)
        shot(act, "04_playlists_$suffix")
        com.fourvill.azurewaves.ui.showSharePlaylistDialog(act, Store.playlists().first())
        shotDialog(act, "04b_share_$suffix")
        dismissDialog()
        com.fourvill.azurewaves.ui.showImportPlaylistDialog(act)
        findEditText(org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView)?.setText(
            com.fourvill.azurewaves.data.PlaylistShare.encode("Trip", "AW-7K3M", sampleTracks.take(3))
        )
        shotDialog(act, "04c_import_$suffix")
        dismissDialog()
        com.fourvill.azurewaves.ui.showImportPlaylistDialog(act)
        findEditText(org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView)?.setText("AWPL2.broken")
        shotDialog(act, "04d_import_error_$suffix")
        dismissDialog()
        act.open { com.fourvill.azurewaves.ui.playlistDetailScreen(act, Store.playlists().first().id) }
        shot(act, "05_playlist_detail_$suffix")
        act.open { com.fourvill.azurewaves.ui.likedSongsScreen(act) }
        shot(act, "06_liked_$suffix")
        act.open { com.fourvill.azurewaves.ui.ytCollectionScreen(act, "MPREb_H647khRwcJr", "Arijit Singh (All Time Hits)", "Arijit Singh · 2023", "") }
        shot(act, "07_collection_$suffix")
        act.showTab(4)
        shot(act, "08_settings_$suffix")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun screens1080x1920() {
        runAll("1080x1920")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun screens720x1600() {
        runAll("720x1600")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun nowPlaying1080x1920() {
        nowPlaying("nowplaying_1080x1920")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun nowPlaying720x1600() {
        nowPlaying("nowplaying_720x1600")
    }

    private fun nowPlaying(name: String) {
        // create() only: the screen is rendered from its XML, no service binding in the test VM.
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val act = controller.get()
        val root = LayoutInflater.from(act).inflate(R.layout.activity_now_playing, null) as ViewGroup
        root.findViewById<TextView>(R.id.np_title).text = "Kesariya"
        root.findViewById<TextView>(R.id.np_artist).text = "Pritam, Arijit Singh, Amitabh Bhattacharya · Brahmastra"
        root.findViewById<TextView>(R.id.np_pos).text = "1:12"
        root.findViewById<TextView>(R.id.np_dur).text = "4:29"
        (root.findViewById<android.widget.SeekBar>(R.id.np_seek)).progress = 72000
        root.findViewById<ImageView>(R.id.np_art).setImageResource(R.drawable.bg_art)
        val display = act.resources.displayMetrics
        val wSpec = View.MeasureSpec.makeMeasureSpec(display.widthPixels, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(display.heightPixels, View.MeasureSpec.EXACTLY)
        root.measure(wSpec, hSpec)
        root.layout(0, 0, display.widthPixels, display.heightPixels)
        capture(root, name)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun widgets() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val act: Activity = controller.get()
        val d = act.resources.displayMetrics.density
        fun shotWidget(layout: Int, wDp: Int, hDp: Int, name: String) {
            val v = LayoutInflater.from(act).inflate(layout, null)
            v.findViewById<TextView>(R.id.w_title)?.text = "Kesariya"
            v.findViewById<TextView>(R.id.w_artist)?.text = "Pritam, Arijit Singh"
            val box = FrameLayout(act)
            box.addView(v, FrameLayout.LayoutParams((wDp * d).toInt(), (hDp * d).toInt()))
            box.measure(
                View.MeasureSpec.makeMeasureSpec((wDp * d).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((hDp * d).toInt(), View.MeasureSpec.EXACTLY)
            )
            box.layout(0, 0, (wDp * d).toInt(), (hDp * d).toInt())
            capture(box, name)
        }
        shotWidget(R.layout.widget_medium, 320, 140, "widget_medium_4x2")
        shotWidget(R.layout.widget_medium, 320, 80, "widget_medium_4x1")
        shotWidget(R.layout.widget_small, 140, 140, "widget_small_2x2")
    }
}
