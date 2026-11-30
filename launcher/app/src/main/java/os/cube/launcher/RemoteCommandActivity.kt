package os.cube.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Commands from the StonedTV Remote phone app, delivered by the TV's own remote service as
 * app links (it opens them with ACTION_VIEW). No UI: the activity applies the command and
 * finishes at once, so whatever is playing keeps playing.
 *
 *   stonedtv://sleep?m=30      sleep timer, minutes (0 = off)
 *   stonedtv://theme?m=0|1|2   auto / light / dark
 *   stonedtv://open?pkg=…      launch an installed app (TV launch intent)
 *   stonedtv://home            the StonedTV_OS home screen
 *   stonedtv://link?state=up   the phone just connected (sent only while home is in front):
 *                              home flashes the red Readout plate ТЕЛЕФОН ▸ СВЯЗЬ for 1.2 s
 */
class RemoteCommandActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { handle(intent) }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    private fun handle(i: Intent) {
        val u = i.data ?: return
        if (u.scheme != "stonedtv") return
        when (u.host) {
            "sleep" -> {
                val m = u.getQueryParameter("m")?.toIntOrNull() ?: return
                if (m in SleepTimer.steps) SleepTimer.set(this, m)   // the sheet's steps only: no 1-minute timer from a foreign caller
            }
            "theme" -> {
                val m = u.getQueryParameter("m")?.toIntOrNull() ?: return
                if (m in 0..2) { Theme.load(this); Theme.set(this, m) }
            }
            "open" -> {
                val pkg = u.getQueryParameter("pkg") ?: return
                val li = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg) ?: return
                startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); Recents.note(this, pkg)
            }
            "link" -> if (u.getQueryParameter("state") == "up") LinkSignal.up()
            "home" -> startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** Phone link events, handed from RemoteCommandActivity to the home screen (same process). */
object LinkSignal {
    @Volatile var at = 0L; private set
    var listener: (() -> Unit)? = null

    fun up() { at = android.os.SystemClock.elapsedRealtime(); listener?.invoke() }

    /** True once for a link that came up in the last few seconds (home resumes after this activity). */
    fun consume(): Boolean {
        val fresh = at != 0L && android.os.SystemClock.elapsedRealtime() - at < 4000
        at = 0L
        return fresh
    }
}
