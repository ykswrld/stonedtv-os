package os.cube.launcher

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import org.json.JSONArray
import org.json.JSONObject

/**
 * «Продолжить» source. Android TV's Watch Next provider is empty on this firmware, so the launcher
 * watches media sessions instead (notification-listener access, granted by install.sh:
 * `cmd notification allow_listener os.cube.launcher/os.cube.launcher.MediaWatch`).
 * Every app that publishes a session (SmartTube, Spotify, VLC, AniLiberty…) leaves its last
 * title + position here. Nothing leaves the projector: it is one SharedPreferences file.
 */
class MediaWatch : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private val watched = HashMap<MediaController.Callback, MediaController>()
    private var msm: MediaSessionManager? = null
    private val me get() = ComponentName(this, MediaWatch::class.java)

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> track(list.orEmpty()) }

    /** While something plays, refresh the stored position every 15 s so a hard power-off loses little. */
    private val tick = object : Runnable {
        override fun run() {
            watched.values.forEach { record(it) }
            if (watched.values.any { it.playbackState?.state == PlaybackState.STATE_PLAYING }) main.postDelayed(this, 15_000)
        }
    }

    /**
     * This firmware clears the accessibility list on every HOME press (system uid, ~2 s after).
     * Put AniWatch back: a few tries after each change (3, 10, 30 s), then rest until the next one.
     */
    private val a11yWatch = object : android.database.ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(fix)
            tries = 0; main.postDelayed(fix, 3000)
        }
    }
    private var tries = 0
    private val fix = object : Runnable {
        override fun run() {
            AniGuard.ensure(this@MediaWatch)
            val delays = longArrayOf(10_000, 30_000)
            if (tries < delays.size) main.postDelayed(this, delays[tries++])
        }
    }

    private fun ensureAniWatch() = AniGuard.ensure(this)

    override fun onListenerConnected() {
        runCatching {
            contentResolver.registerContentObserver(android.provider.Settings.Secure.getUriFor("enabled_accessibility_services"), false, a11yWatch)
        }
        ensureAniWatch()
        val m = getSystemService(MediaSessionManager::class.java) ?: return
        msm = m
        try {
            m.addOnActiveSessionsChangedListener(sessionsChanged, me, main)
            track(m.getActiveSessions(me))
        } catch (_: SecurityException) { }
    }

    override fun onListenerDisconnected() {
        runCatching { contentResolver.unregisterContentObserver(a11yWatch) }
        main.removeCallbacks(fix)
        try { msm?.removeOnActiveSessionsChangedListener(sessionsChanged) } catch (_: Exception) { }
        untrackAll()
    }

    override fun onDestroy() { untrackAll(); super.onDestroy() }

    private fun untrackAll() {
        watched.forEach { (cb, c) -> record(c); c.unregisterCallback(cb) }
        watched.clear(); main.removeCallbacks(tick)
    }

    private fun track(list: List<MediaController>) {
        // sessions that went away: save their last known position first
        val alive = list.map { it.sessionToken }
        watched.entries.filter { it.value.sessionToken !in alive }.forEach { (cb, c) ->
            record(c, ended = true); c.unregisterCallback(cb); watched.remove(cb)
        }
        list.filter { c -> watched.values.none { it.sessionToken == c.sessionToken } && c.packageName != packageName }.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) { record(c) }
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    record(c)
                    if (state?.state == PlaybackState.STATE_PLAYING) { main.removeCallbacks(tick); main.postDelayed(tick, 15_000) }
                }
                override fun onSessionDestroyed() { record(c, ended = true) }
            }
            c.registerCallback(cb, main)
            watched[cb] = c
            record(c)
        }
    }

    private fun record(c: MediaController, ended: Boolean = false) {
        val md = c.metadata ?: return
        val title = (md.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: md.description?.title?.toString()).orEmpty().trim()
        if (title.isEmpty()) return
        val sub = (md.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: md.description?.subtitle?.toString()).orEmpty().trim()
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0)
        val st = c.playbackState
        val playing = !ended && st?.state == PlaybackState.STATE_PLAYING
        var pos = st?.position?.coerceAtLeast(0) ?: 0L
        if (st != null && st.state == PlaybackState.STATE_PLAYING && st.lastPositionUpdateTime > 0)
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        if (dur > 0) pos = pos.coerceAtMost(dur)
        WatchHistory.saveArt(this, c.packageName, title, md)
        WatchHistory.put(this, WatchHistory.Entry(c.packageName, title, sub, pos, dur, System.currentTimeMillis(), playing,
            md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()))
    }
}

/** The stored «Продолжить» list, newest first, one entry per app (the app's latest title). */
object WatchHistory {
    data class Entry(val pkg: String, val title: String, val sub: String, val pos: Long, val dur: Long,
                     val at: Long, val playing: Boolean, val mediaId: String) {
        /**
         * Playing and written recently. While a session plays, [put] writes at least once a minute,
         * so an older "playing" entry was left by a power cut or a killed process: not playing.
         */
        val live get() = playing && System.currentTimeMillis() - at < LIVE_MS

        /** Position now — a playing entry keeps advancing between writes (at most [LIVE_MS]). */
        fun posNow(): Long {
            if (!playing) return pos
            val p = pos + (System.currentTimeMillis() - at).coerceIn(0, LIVE_MS)
            return if (dur > 0) minOf(p, dur) else p
        }
    }

    const val PREFS = "watch"
    private const val KEY = "history"
    private const val KEEP = 6
    const val LIVE_MS = 120_000L
    /** A playing entry is rewritten at least this often (driven by MediaWatch's 15 s tick). */
    private const val HEARTBEAT_MS = 60_000L

    fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(c: Context): List<Entry> = try {
        val a = JSONArray(prefs(c).getString(KEY, "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Entry(o.getString("p"), o.getString("t"), o.optString("s"), o.optLong("pos"), o.optLong("dur"),
                o.optLong("at"), o.optBoolean("on"), o.optString("id"))
        }
    } catch (_: Exception) { emptyList() }

    fun put(c: Context, e: Entry) {
        val old = list(c)
        val same = old.firstOrNull { it.pkg == e.pkg }
        // unchanged except for a few seconds of drift: skip the disk write (but a playing entry
        // still gets one small write a minute, so a power cut cannot leave it "playing")
        if (same != null && same.title == e.title && same.sub == e.sub && same.mediaId == e.mediaId &&
            same.playing == e.playing && same.dur == e.dur &&
            kotlin.math.abs(same.posNow() - e.pos) < 5_000 && !(same.playing && !e.playing) &&
            !(e.playing && e.at - same.at >= HEARTBEAT_MS)) return
        val next = (listOf(e) + old.filter { it.pkg != e.pkg }).take(KEEP)
        val a = JSONArray()
        next.forEach {
            a.put(JSONObject().put("p", it.pkg).put("t", it.title).put("s", it.sub).put("pos", it.pos)
                .put("dur", it.dur).put("at", it.at).put("on", it.playing).put("id", it.mediaId))
        }
        prefs(c).edit().putString(KEY, a.toString()).apply()
    }

    // keeps its historical .png name; the content is JPEG (BitmapFactory ignores the extension)
    private fun artFile(c: Context, pkg: String, title: String) =
        java.io.File(java.io.File(c.filesDir, "art"), "${pkg}_${Integer.toHexString(title.hashCode())}.png")

    /** Art encoding runs here, never on the main thread MediaWatch's callbacks share with home. */
    private val artIo = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** File names known to be on disk / being written: no disk stat per session callback. */
    private val artDone = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val artBusy = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * The session's artwork, square-cropped to 256 px, once per title; older art of the app is
     * dropped. Written in the background; when a new file lands, the "art_v" key is bumped so the
     * home screen's prefs listener redraws the shelf with it.
     */
    fun saveArt(c: Context, pkg: String, title: String, md: android.media.MediaMetadata) {
        val f = artFile(c, pkg, title)
        val name = f.name
        if (name in artDone || name in artBusy) return
        // the metadata bitmap is ours (parcelled into this process) and is only read, never recycled
        val bmp = md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON) ?: return
        if (!artBusy.add(name)) return
        val app = c.applicationContext
        artIo.execute {
            try {
                if (f.exists()) { artDone += name; return@execute }
                val ok = runCatching {
                    val dir = f.parentFile!!
                    dir.mkdirs()
                    dir.listFiles { x -> x.name.startsWith(pkg + "_") }?.forEach { artDone.remove(it.name); it.delete() }
                    val side = minOf(bmp.width, bmp.height)
                    val sq = android.graphics.Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
                    val out = android.graphics.Bitmap.createScaledBitmap(sq, 256, 256, true)
                    // write aside, then rename: a death mid-write never leaves a truncated file behind
                    val tmp = java.io.File(f.path + ".tmp")
                    try {
                        tmp.outputStream().use { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
                    } finally {
                        // createBitmap / createScaledBitmap may hand back their source: never recycle bmp
                        if (sq !== bmp && sq !== out) sq.recycle()
                        if (out !== bmp) out.recycle()
                    }
                    check(tmp.renameTo(f)) { tmp.delete(); "rename" }
                }.isSuccess
                if (ok) {
                    artDone += name
                    prefs(app).edit().putLong("art_v", System.currentTimeMillis()).apply()
                }
            } finally { artBusy.remove(name) }
        }
    }

    /** Whether [e]'s art is on disk (part of the shelf signature, so late art redraws the shelf). */
    fun hasArt(c: Context, e: Entry): Boolean = artFile(c, e.pkg, e.title).let { it.name in artDone || it.exists() }

    fun artPath(c: Context, e: Entry): String = artFile(c, e.pkg, e.title).path

    fun art(c: Context, e: Entry): android.graphics.Bitmap? =
        artFile(c, e.pkg, e.title).takeIf { it.exists() }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() }
}

/** Keeps the AniLiberty reader (AniWatch) in the accessibility list; needs WRITE_SECURE_SETTINGS. */
object AniGuard {
    fun ensure(c: Context): Boolean {
        if (!WatchHistory.prefs(c).getBoolean("aniwatch", true)) return false
        val cr = c.contentResolver
        val me = "${c.packageName}/${AniWatch::class.java.name}"
        val cur = android.provider.Settings.Secure.getString(cr, "enabled_accessibility_services").orEmpty()
        if (cur.split(':').any { it == me || it == "${c.packageName}/.AniWatch" }) return true
        return runCatching {
            android.provider.Settings.Secure.putString(cr, "enabled_accessibility_services", if (cur.isBlank() || cur == "null") me else "$cur:$me")
            android.provider.Settings.Secure.putString(cr, "accessibility_enabled", "1")
        }.isSuccess
    }
}
