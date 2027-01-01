package com.fourvill.azurewaves

import android.content.Context
import android.content.SharedPreferences

/** Small key-value settings store (SharedPreferences). Lists live in DataStore (see data.Store). */
object Prefs {
    const val BG = 0xFF14120F.toInt()
    const val PANEL = 0xFF191612.toInt()
    const val PANEL2 = 0xFF221E1A.toInt()
    const val INK = 0xFFF3EDE3.toInt()
    const val DIM = 0xFFB6AA98.toInt()
    const val MUTED = 0xFF8B8173.toInt()

    // Warm accents only, Amber first (same as the desktop app).
    val ACCENTS = listOf(
        "Amber" to 0xFFE0A458.toInt(),
        "Copper" to 0xFFC8845A.toInt(),
        "Gold" to 0xFFE9C46A.toInt(),
        "Rose" to 0xFFD98C7A.toInt(),
        "Sand" to 0xFFD6B98C.toInt()
    )

    private lateinit var sp: SharedPreferences
    private lateinit var widgetSp: SharedPreferences

    fun init(context: Context) {
        if (::sp.isInitialized) return
        sp = context.applicationContext.getSharedPreferences("azurewaves", Context.MODE_PRIVATE)
        widgetSp = context.applicationContext.getSharedPreferences("widget_state", Context.MODE_PRIVATE)
    }

    private fun s(): SharedPreferences = sp
    private fun w(): SharedPreferences = widgetSp

    // ---- appearance ----
    fun accentIndex(): Int = s().getInt("accent_index", 0).coerceIn(0, ACCENTS.size - 1)
    fun accentColor(): Int = ACCENTS[accentIndex()].second
    fun setAccentIndex(i: Int) = s().edit().putInt("accent_index", i).apply()

    // ---- equalizer ----
    fun eqPreset(): String = s().getString("eq_preset", "Off") ?: "Off"
    fun setEqPreset(v: String) = s().edit().putString("eq_preset", v).apply()

    // ---- sleep timer ----
    fun sleepMinutes(): Int = s().getInt("sleep_minutes", 0)
    fun setSleepMinutes(v: Int) = s().edit().putInt("sleep_minutes", v).apply()

    // ---- YouTube visitor id (kept so stream requests use the same session) ----
    fun visitorData(): String? = s().getString("visitor_data", null)
    fun setVisitorData(v: String) = s().edit().putString("visitor_data", v).apply()

    // ---- sharing uid (short id shown next to playlist share codes, like AW-7K3M) ----
    val UID_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

    fun isUid(v: String): Boolean =
        v.length == 7 && v.startsWith("AW-") && v.substring(3).all { it in UID_ALPHABET }

    /** The user's own short UID. Made once on the phone (no account, no server) and kept. */
    fun uid(): String {
        if (!::sp.isInitialized) return ""
        val saved = s().getString("uid", null)
        if (saved != null && isUid(saved)) return saved
        val rnd = java.security.SecureRandom()
        val sb = StringBuilder("AW-")
        repeat(4) { sb.append(UID_ALPHABET[rnd.nextInt(UID_ALPHABET.length)]) }
        val id = sb.toString()
        s().edit().putString("uid", id).apply()
        return id
    }

    // ---- widget / notification mirror ----
    fun widgetTitle(): String = w().getString("title", "AzureWaves") ?: "AzureWaves"
    fun widgetArtist(): String = w().getString("artist", "Nothing playing") ?: "Nothing playing"
    fun widgetPlaying(): Boolean = w().getBoolean("playing", false)
    fun widgetHasTrack(): Boolean = w().getBoolean("has_track", false)
    fun widgetArtUrl(): String = w().getString("art_url", "") ?: ""

    fun pushWidgetState(title: String, artist: String, playing: Boolean, hasTrack: Boolean, artUrl: String) {
        w().edit()
            .putString("title", title)
            .putString("artist", artist)
            .putBoolean("playing", playing)
            .putBoolean("has_track", hasTrack)
            .putString("art_url", artUrl)
            .apply()
    }
}
