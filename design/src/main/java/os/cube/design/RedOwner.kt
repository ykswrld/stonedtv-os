package os.cube.design

/**
 * At most one red element per screen (§2). Owners claim red; the highest-priority live claim
 * wins, and views ask [current] (or listen) to know whether they may draw red.
 */
object RedOwner {
    /** Higher ordinal wins. TV uses ERROR/SLEEP/LINK/BOOT; the phone LIVE_* and LINK_LOST. */
    enum class Owner { NONE, BOOT, SLEEP, LIVE_PAIR, LIVE_KBD, LIVE_MIC, LINK, LINK_LOST, ERROR }

    private val claims = sortedSetOf<Owner>()
    private val listeners = ArrayList<(Owner) -> Unit>()
    val current: Owner get() = claims.lastOrNull() ?: Owner.NONE

    fun claim(o: Owner) { val before = current; claims += o; notifyIf(before) }
    fun release(o: Owner) { val before = current; claims -= o; notifyIf(before) }
    fun owns(o: Owner) = current == o

    fun listen(l: (Owner) -> Unit) { listeners += l }
    fun unlisten(l: (Owner) -> Unit) { listeners -= l }
    private fun notifyIf(before: Owner) { val now = current; if (now != before) listeners.toList().forEach { it(now) } }
}
