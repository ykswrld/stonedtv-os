package os.cube.launcher

import android.content.Context

/** What the user opens from the launcher: the last app gets focus, the most used show in «Ещё». */
object Recents {
    private fun prefs(c: Context) = c.getSharedPreferences("cube", Context.MODE_PRIVATE)

    fun note(c: Context, pkg: String) {
        val p = prefs(c)
        p.edit().putString("last_pkg", pkg).putLong("last_at", System.currentTimeMillis())
            .putInt("count_$pkg", p.getInt("count_$pkg", 0) + 1).apply()
    }

    fun last(c: Context): String? = prefs(c).getString("last_pkg", null)

    fun top(c: Context, n: Int): List<String> = prefs(c).all.entries
        .filter { it.key.startsWith("count_") && it.value is Int }
        .sortedByDescending { it.value as Int }
        .map { it.key.removePrefix("count_") }
        .take(n)
}
