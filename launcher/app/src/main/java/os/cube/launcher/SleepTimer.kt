package os.cube.launcher

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings

/**
 * Off, 15, 30, 45, 60 or 90 minutes, picked from the sheet on the СОН plate.
 *
 * This firmware has no device-admin feature, so the timer uses the system's own
 * "inattentive sleep" (Settings.Secure attentive_timeout): when the alarm fires it drops
 * the timeout to one minute. If nobody touches the remote, Android shows its "still
 * watching?" notice and puts the projector into standby, even while a video holds the
 * screen on. Pressing any key on that notice cancels it. The previous value is restored
 * a few minutes later, or on the next start of the launcher.
 *
 * Needs WRITE_SECURE_SETTINGS, granted once by install.sh (`pm grant`). Only the
 * attentive_timeout key is ever written.
 */
object SleepTimer {
    val steps = listOf(0, 15, 30, 45, 60, 90)
    private const val KEY = "sleep_at_rt"          // deadline, SystemClock.elapsedRealtime()
    private const val PREV = "attentive_prev"      // saved attentive_timeout while armed
    private const val ATTENTIVE = "attentive_timeout"
    private const val FIRE_TIMEOUT = 60_000        // inactivity before standby once fired
    /** FIRE_TIMEOUT + ~60 s for the platform's attentive warning; shorter would cancel the warning. */
    private const val RESTORE_AFTER = 2 * 60_000L

    private fun prefs(c: Context) = c.getSharedPreferences("cube", Context.MODE_PRIVATE)

    private fun pi(c: Context, cls: Class<*>, flags: Int = 0) =
        PendingIntent.getBroadcast(c, 0, Intent(c, cls), PendingIntent.FLAG_IMMUTABLE or flags)

    private fun alarmPending(c: Context) = pi(c, Fire::class.java, PendingIntent.FLAG_NO_CREATE) != null

    fun canSleep(c: Context) =
        c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun minutesLeft(c: Context): Int {
        val at = prefs(c).getLong(KEY, 0)
        if (at == 0L) return 0
        // alarms (and elapsedRealtime) do not survive a reboot: no alarm means no timer
        if (!alarmPending(c)) { prefs(c).edit().remove(KEY).apply(); return 0 }
        val left = at - SystemClock.elapsedRealtime()
        return if (left <= 0) 0 else ((left + 59_999) / 60_000).toInt()
    }

    fun totalMinutes(c: Context) = if (minutesLeft(c) == 0) 0 else prefs(c).getInt("sleep_total", 0)

    /** Milliseconds until the timer fires (0 = off) — for the live "СОН 04:59" plate. */
    fun msLeft(c: Context): Long {
        if (minutesLeft(c) == 0) return 0
        return (prefs(c).getLong(KEY, 0) - SystemClock.elapsedRealtime()).coerceAtLeast(0)
    }

    /** Remaining share of the set time, 0…1 (0 = off): drives the 12-dot sleep row on the СОН plate. */
    fun fraction(c: Context): Float {
        val total = totalMinutes(c)
        if (total <= 0) return 0f
        return (msLeft(c).toFloat() / (total * 60_000L)).coerceIn(0f, 1f)
    }

    fun set(c: Context, minutes: Int) {
        val am = c.getSystemService(AlarmManager::class.java)
        // a timer that already fired left attentive_timeout at one minute: put it back first
        restore(c)
        pi(c, Restore::class.java, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
        pi(c, Fire::class.java).let { am.cancel(it); it.cancel() }
        if (minutes == 0) { prefs(c).edit().remove(KEY).apply(); return }
        val at = SystemClock.elapsedRealtime() + minutes * 60_000L
        prefs(c).edit().putLong(KEY, at).putInt("sleep_total", minutes).apply()
        // a one-minute window is plenty for a 30–90 min timer and needs no exact-alarm permission
        am.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, 60_000L, pi(c, Fire::class.java))
    }

    /** Put back the user's attentive_timeout if a fired timer left it at one minute. */
    fun restore(c: Context) {
        val p = prefs(c)
        if (!p.contains(PREV)) return
        // stored as the raw string ("" = the key was unset); older versions stored an Int, -1 = unset
        val prev = runCatching { p.getString(PREV, "") }.getOrElse { p.getInt(PREV, -1).let { if (it == -1) "" else it.toString() } }
        // null puts the key back to unset, so the firmware's config default applies again
        val value = prev?.takeUnless { it.isEmpty() }
        runCatching { Settings.Secure.putString(c.contentResolver, ATTENTIVE, value) }
        p.edit().remove(PREV).apply()
    }

    class Fire : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val p = prefs(c)
            p.edit().remove(KEY).apply()
            if (!canSleep(c)) return
            if (!p.contains(PREV)) p.edit().putString(PREV, Settings.Secure.getString(c.contentResolver, ATTENTIVE) ?: "").apply()
            runCatching { Settings.Secure.putInt(c.contentResolver, ATTENTIVE, FIRE_TIMEOUT) }
            // non-wakeup: if the projector is already in standby this runs on the next wake
            c.getSystemService(AlarmManager::class.java).set(AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + RESTORE_AFTER, pi(c, Restore::class.java))
        }
    }

    class Restore : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = restore(c)
    }
}
