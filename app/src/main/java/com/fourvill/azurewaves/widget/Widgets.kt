package com.fourvill.azurewaves.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.fourvill.azurewaves.App
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.R
import com.fourvill.azurewaves.play.PlaybackService
import com.fourvill.azurewaves.ui.MainActivity
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors

/**
 * Home screen widgets (medium 4x2 and small 2x2). They show the state that PlaybackService
 * pushes from the MediaSession and send play/pause/next back through the same MediaSession.
 * No polling and no extra service: the widgets never keep the app alive.
 */
object Widgets {
    const val ACTION_TOGGLE = "com.fourvill.azurewaves.widget.TOGGLE"
    const val ACTION_NEXT = "com.fourvill.azurewaves.widget.NEXT"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val targets = listOf(
        MediumWidgetProvider::class.java to R.layout.widget_medium,
        SmallWidgetProvider::class.java to R.layout.widget_small
    )
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val memCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Called by PlaybackService whenever the MediaSession state changes. */
    fun pushState(context: Context, title: String, artist: String, playing: Boolean, hasTrack: Boolean, artUrl: String) {
        Prefs.pushWidgetState(title, artist, playing, hasTrack, artUrl)
        updateAll(context)
    }

    private fun token(): String =
        "${Prefs.widgetHasTrack()}|${Prefs.widgetTitle()}|${Prefs.widgetArtist()}|${Prefs.widgetPlaying()}|${Prefs.widgetArtUrl()}"

    private fun widgetIds(context: Context): List<Pair<Int, Int>> {
        val mgr = AppWidgetManager.getInstance(context) ?: return emptyList()
        val out = ArrayList<Pair<Int, Int>>()
        for ((cls, layout) in targets) {
            val ids = mgr.getAppWidgetIds(ComponentName(context, cls)) ?: continue
            for (id in ids) out.add(id to layout)
        }
        return out
    }

    fun updateAll(context: Context) {
        val app = context.applicationContext
        if (widgetIds(app).isEmpty()) return
        val startToken = token()
        val artUrl = Prefs.widgetArtUrl()
        if (artUrl.isEmpty()) {
            applyAll(app, null, startToken)
            return
        }
        executor.execute {
            val bmp = loadCover(app, artUrl, 160)
            main.post { applyAll(app, bmp, startToken) }
        }
    }

    private fun applyAll(context: Context, art: Bitmap?, startToken: String) {
        if (token() != startToken) return
        val mgr = AppWidgetManager.getInstance(context) ?: return
        for ((id, layout) in widgetIds(context)) {
            runCatching { mgr.updateAppWidget(id, build(context, layout, art)) }
        }
    }

    private fun build(context: Context, layout: Int, art: Bitmap?): RemoteViews {
        val rv = RemoteViews(context.packageName, layout)
        val has = Prefs.widgetHasTrack()
        rv.setTextViewText(R.id.w_title, if (has) Prefs.widgetTitle() else "AzureWaves")
        rv.setTextViewText(R.id.w_artist, if (has) Prefs.widgetArtist() else "Tap to open AzureWaves")
        rv.setImageViewResource(
            R.id.w_play,
            if (Prefs.widgetPlaying()) R.drawable.ic_pause_accent else R.drawable.ic_play_accent
        )
        if (art != null) rv.setImageViewBitmap(R.id.w_art, art) else rv.setImageViewResource(R.id.w_art, R.drawable.ic_placeholder)
        rv.setOnClickPendingIntent(R.id.w_play, actionPending(context, ACTION_TOGGLE, 1))
        rv.setOnClickPendingIntent(R.id.w_next, actionPending(context, ACTION_NEXT, 2))
        rv.setOnClickPendingIntent(R.id.w_root, openAppPending(context))
        return rv
    }

    private fun actionPending(context: Context, action: String, requestCode: Int): PendingIntent {
        val i = Intent(context, MediumWidgetProvider::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context, requestCode, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openAppPending(context: Context): PendingIntent {
        val i = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context, 3, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Sends a widget button press to the MediaSession, then lets the controller go. */
    fun handleAction(context: Context, action: String?) {
        if (action != ACTION_TOGGLE && action != ACTION_NEXT) return
        val app = context.applicationContext
        if (!Prefs.widgetHasTrack()) return
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            try {
                val ctrl = future.get()
                if (action == ACTION_TOGGLE) {
                    if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
                } else {
                    ctrl.seekToNextMediaItem()
                }
                ctrl.release()
            } catch (_: Throwable) {
                runCatching { MediaController.releaseFuture(future) }
            }
        }, ContextCompat.getMainExecutor(app))
    }

    // ---- cover loading for widgets (small bitmap, disk cache) ----

    private fun loadCover(context: Context, url: String, size: Int): Bitmap? {
        memCache.get(url)?.let { return it }
        val file = File(context.cacheDir, "widget_covers")
        if (!file.exists()) file.mkdirs()
        val cacheFile = File(file, Integer.toHexString(url.hashCode()) + ".img")
        var bmp: Bitmap? = null
        if (cacheFile.exists() && cacheFile.length() > 0) {
            bmp = decodeScaled(cacheFile.readBytes(), size)
        }
        if (bmp == null) {
            try {
                val bytes: ByteArray? = if (url.startsWith("content://")) {
                    val uri = Uri.parse(url)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        runCatching { context.contentResolver.loadThumbnail(uri, Size(size, size), null) }
                            .getOrNull()?.let { thumb ->
                                bmp = thumb
                                null
                            } ?: context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    }
                } else {
                    val req = Request.Builder().url(url).header("User-Agent", UA).build()
                    App.http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.bytes() else null
                    }
                }
                if (bmp == null && bytes != null && bytes.size in 1..3_000_000) {
                    bmp = decodeScaled(bytes, size)
                    if (bmp != null) runCatching { cacheFile.writeBytes(bytes) }
                }
            } catch (_: Throwable) {
            }
        }
        val result = bmp?.let { rounded(it, 14f) }
        if (result != null) memCache.put(url, result)
        return result
    }

    private fun decodeScaled(bytes: ByteArray, size: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= size && bounds.outHeight / (sample * 2) >= size) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun rounded(src: Bitmap, radiusPx: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), radiusPx, radiusPx, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }
}

abstract class BaseWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        Widgets.updateAll(context)
    }

    override fun onEnabled(context: Context) {
        Widgets.updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        Widgets.handleAction(context, intent.action)
    }
}

class MediumWidgetProvider : BaseWidgetProvider()
class SmallWidgetProvider : BaseWidgetProvider()
