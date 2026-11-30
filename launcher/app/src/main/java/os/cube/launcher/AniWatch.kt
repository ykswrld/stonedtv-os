package os.cube.launcher

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * «Продолжить» for AniLiberty, which publishes no media session, notification or Watch Next row.
 * An accessibility service restricted (res/xml/aniwatch.xml) to ru.radiationx.anilibria.app.tv
 * only: when the player's controls are on screen it reads the visible lines
 *
 *     Триган
 *     Серия 2 • Правда и ошибки
 *     23:18 / 24:34
 *
 * and stores title, episode and position in [WatchHistory]. It sees no other app, sends nothing
 * anywhere, and never acts on the UI. Enabled by install.sh (settings secure
 * enabled_accessibility_services), switched off by restore.sh.
 */
class AniWatch : AccessibilityService() {
    companion object {
        const val PKG = "ru.radiationx.anilibria.app.tv"
        private val TIME = Regex("""^\s*(\d{1,2}:\d{2}(?::\d{2})?)\s*/\s*(\d{1,2}:\d{2}(?::\d{2})?)\s*$""")
        private val ONE_TIME = Regex("""^\s*\d{1,2}:\d{2}(?::\d{2})?\s*$""")
        private val EPISODE = Regex("""^\s*(Серия|Эпизод|Episode|Фильм|OVA|ONA|Спешл)\b.*""", RegexOption.IGNORE_CASE)

        fun ms(t: String): Long = t.trim().split(':').fold(0L) { a, p -> a * 60 + (p.toLongOrNull() ?: 0) } * 1000
    }

    private var lastTry = 0L
    private var lastKey = ""

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.packageName?.toString() != PKG) return
        // throttle every try, not only the successful ones: browsing the catalogue fails each parse
        val now = SystemClock.elapsedRealtime()
        if (now - lastTry < 1500) return
        lastTry = now
        val root = rootInActiveWindow ?: return
        // packageNames filters events only: a late event may arrive while another window is active
        if (root.packageName?.toString() != PKG) return
        val r = byIds(root) ?: run {
            val texts = ArrayList<String>(64)
            collect(root, texts, 0)
            parse(texts.filter { it != "/" })
        } ?: return
        val key = "${r.title}|${r.sub}|${r.pos / 5000}"
        if (key == lastKey) return
        lastKey = key
        Log.d("AniWatch", "seen ${r.title} / ${r.sub} ${r.pos}/${r.dur}")
        WatchHistory.put(this, WatchHistory.Entry(PKG, r.title, r.sub, r.pos, r.dur, System.currentTimeMillis(), false, ""))
    }

    private fun collect(n: AccessibilityNodeInfo, out: ArrayList<String>, depth: Int) {
        if (depth > 40 || out.size > 200) return
        if (!n.isVisibleToUser) return
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length < 160 }?.let(out::add)
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out, depth + 1) }
    }

    private fun AccessibilityNodeInfo.textOf(id: String): String? =
        findAccessibilityNodeInfosByViewId("$PKG:id/$id")?.firstOrNull { it.isVisibleToUser }?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    /** AniLiberty's Leanback player: lb_details_description_title / _subtitle, current_time, total_time. */
    private fun byIds(root: AccessibilityNodeInfo): Seen? {
        val cur = root.textOf("current_time") ?: return null
        val tot = root.textOf("total_time") ?: return null
        val title = root.textOf("lb_details_description_title") ?: return null
        val sub = root.textOf("lb_details_description_subtitle").orEmpty().replace('•', '·')
        val dur = ms(tot)
        if (dur <= 0 || !ONE_TIME.matches(cur)) return null
        return Seen(title, sub, ms(cur).coerceAtMost(dur), dur)
    }

    private class Seen(val title: String, val sub: String, val pos: Long, val dur: Long)

    /** Player screen = a "pos / dur" line (or two adjacent time lines) plus an episode line. */
    private fun parse(t: List<String>): Seen? {
        var pos = -1L; var dur = -1L; var timeAt = -1
        for (i in t.indices) {
            val m = TIME.find(t[i])
            if (m != null) { pos = ms(m.groupValues[1]); dur = ms(m.groupValues[2]); timeAt = i; break }
            if (ONE_TIME.matches(t[i]) && i + 1 < t.size && ONE_TIME.matches(t[i + 1])) {
                pos = ms(t[i]); dur = ms(t[i + 1]); timeAt = i; break
            }
        }
        if (timeAt < 0 || dur <= 0) return null
        val ep = t.indexOfFirst { EPISODE.matches(it) }
        val title: String; val sub: String
        if (ep > 0) { title = t[ep - 1]; sub = t[ep].replace('•', '·') }
        else {
            // no episode line (a film): the first ordinary text before the time
            title = t.take(timeAt).lastOrNull { !ONE_TIME.matches(it) && it.length > 1 } ?: return null
            sub = ""
        }
        if (title.length > 120 || ONE_TIME.matches(title)) return null
        return Seen(title, sub, pos, dur)
    }

    override fun onInterrupt() = Unit
}
