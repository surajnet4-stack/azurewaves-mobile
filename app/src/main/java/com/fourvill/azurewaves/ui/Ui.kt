package com.fourvill.azurewaves.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.fourvill.azurewaves.Prefs
import com.fourvill.azurewaves.R
import com.fourvill.azurewaves.data.LibraryRepo
import com.fourvill.azurewaves.data.Track

object Ui {
    fun dp(ctx: Context, v: Number): Int = (v.toFloat() * ctx.resources.displayMetrics.density).toInt()

    fun tv(ctx: Context, text: String = "", sp: Float = 14f, color: Int = Prefs.INK, medium: Boolean = false): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    fun icon(ctx: Context, res: Int, sizeDp: Int, tint: Int = Prefs.INK, ripple: Boolean = true): ImageView =
        ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
            setImageResource(res)
            setColorFilter(tint)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(ctx, sizeDp / 4)
            setPadding(pad, pad, pad, pad)
            if (ripple) background = rippleBackground(ctx)
        }

    fun iconButton(ctx: Context, res: Int, sizeDp: Int, tint: Int = Prefs.DIM, onClick: () -> Unit): ImageView =
        icon(ctx, res, sizeDp, tint).apply { setOnClickListener { onClick() } }

    fun rippleBackground(ctx: Context): android.graphics.drawable.Drawable? {
        val out = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
        return if (out.resourceId != 0) runCatching { ctx.getDrawable(out.resourceId) }.getOrNull() else null
    }

    fun round(color: Int, radiusDp: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp.toFloat()
            setColor(color)
        }

    fun pill(ctx: Context, text: String, filled: Boolean, accent: Int, onClick: () -> Unit): TextView =
        tv(ctx, text, 13f, if (filled) 0xFF241A0C.toInt() else Prefs.INK, medium = true).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
            background = ctx.getDrawable(if (filled) R.drawable.bg_pill else R.drawable.bg_pill_dim)
            backgroundTintList = ColorStateList.valueOf(if (filled) accent else Prefs.PANEL2)
            isClickable = true
            setOnClickListener { onClick() }
        }

    fun verticalRecycler(ctx: Context): RecyclerView =
        RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx)
            itemAnimator = null
            clipToPadding = false
            setPadding(0, dp(ctx, 2), 0, dp(ctx, 16))
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }

    fun horizontal(ctx: Context): RecyclerView =
        RecyclerView(ctx).apply {
            layoutManager = LinearLayoutManager(ctx, RecyclerView.HORIZONTAL, false)
            itemAnimator = null
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }

    fun fmtTime(ms: Long): String {
        if (ms <= 0) return "0:00"
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    fun toast(ctx: Context, msg: String) {
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
    }

    fun screenTitle(ctx: Context, text: String): TextView =
        tv(ctx, text, 24f, Prefs.INK, medium = true).apply {
            setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 6))
        }

    fun headerRow(ctx: Context, title: String, action: View?, topDp: Int = 12): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, topDp), dp(ctx, 16), dp(ctx, 6))
            addView(
                screenTitle(ctx, title).apply { setPadding(0, 0, 0, 0) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (action != null) addView(action)
        }

    fun spacer(ctx: Context, weight: Float = 1f): View =
        View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, weight) }

    fun emptyText(ctx: Context, text: String): TextView =
        tv(ctx, text, 14f, Prefs.DIM).apply {
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 24), dp(ctx, 36), dp(ctx, 24), dp(ctx, 36))
        }

    /** Loads a cover (https URL or content:// URI) with Coil into a small rounded image view. */
    fun cover(view: ImageView, data: Any?, sizePx: Int = 300) {
        if (data == null || (data is String && data.isEmpty())) {
            view.setImageResource(R.drawable.ic_placeholder)
            view.setColorFilter(Prefs.MUTED)
            return
        }
        view.clearColorFilter()
        view.load(data) {
            crossfade(false)
            placeholder(R.drawable.ic_placeholder)
            error(R.drawable.ic_placeholder)
            size(sizePx)
        }
    }

    /** Places the content under the status bar and above the navigation bar (edge-to-edge safe). */
    fun applyInsets(view: View, includeIme: Boolean = false) {
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val bottom = if (includeIme) {
                maxOf(bars.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            } else bars.bottom
            v.setPadding(bars.left, bars.top, bars.right, bottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}

fun Track.artData(): Any? = when {
    isLocal -> if (albumId > 0L) LibraryRepo.artUri(albumId) else null
    thumbnail.isNotEmpty() -> thumbnail
    else -> null
}

class SimpleAdapter<T>(
    private val layoutId: Int,
    private val bind: (View, T, Int) -> Unit
) : RecyclerView.Adapter<SimpleAdapter<T>.VH>() {
    private var items: List<T> = emptyList()

    fun submit(list: List<T>) {
        items = list
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    fun itemAt(position: Int): T? = items.getOrNull(position)

    inner class VH(view: View) : RecyclerView.ViewHolder(view)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(android.view.LayoutInflater.from(parent.context).inflate(layoutId, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) = bind(holder.itemView, items[position], position)
}

/** One row for every list (songs, albums, artists, folders, playlists, headers). */
class RowItem(
    val title: String,
    val sub: String = "",
    val art: String = "",
    val iconRes: Int = 0,
    val onClick: (() -> Unit)? = null,
    val onMore: (() -> Unit)? = null,
    val isHeader: Boolean = false
)

fun bindRow(act: Activity, v: View, item: RowItem) {
    val title = v.findViewById<TextView>(R.id.row_title)
    val sub = v.findViewById<TextView>(R.id.row_sub)
    val art = v.findViewById<ImageView>(R.id.row_art)
    val more = v.findViewById<ImageView>(R.id.row_more)
    if (item.isHeader) {
        title.text = item.title
        title.textSize = 13f
        title.setTextColor(Prefs.accentColor())
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        sub.visibility = View.GONE
        art.visibility = View.GONE
        more.visibility = View.GONE
        v.setOnClickListener(null)
        v.isClickable = false
        (v.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = Ui.dp(act, 6)
        v.setPadding(Ui.dp(act, 16), Ui.dp(act, 12), Ui.dp(act, 16), Ui.dp(act, 2))
        return
    }
    v.setPadding(Ui.dp(act, 14), Ui.dp(act, 6), Ui.dp(act, 4), Ui.dp(act, 6))
    art.visibility = View.VISIBLE
    title.text = item.title
    title.textSize = 14f
    title.setTextColor(Prefs.INK)
    title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    sub.text = item.sub
    sub.visibility = if (item.sub.isEmpty()) View.GONE else View.VISIBLE
    if (item.art.isNotEmpty()) {
        art.clearColorFilter()
        Ui.cover(art, item.art, 150)
    } else {
        art.setImageResource(if (item.iconRes != 0) item.iconRes else R.drawable.ic_placeholder)
        art.setColorFilter(Prefs.MUTED)
    }
    v.isClickable = item.onClick != null
    v.setOnClickListener { item.onClick?.invoke() }
    if (item.onMore != null) {
        more.visibility = View.VISIBLE
        more.setColorFilter(Prefs.DIM)
        more.setOnClickListener { item.onMore.invoke() }
    } else {
        more.visibility = View.GONE
        more.setOnClickListener(null)
    }
}

fun trackSubtitle(t: Track): String {
    val parts = ArrayList<String>(3)
    if (t.artist.isNotBlank()) parts.add(t.artist)
    if (!t.isLocal && t.album.isNotBlank() && t.album != t.artist) parts.add(t.album)
    if (t.durationMs > 0) parts.add(Ui.fmtTime(t.durationMs))
    return parts.joinToString(" · ")
}
