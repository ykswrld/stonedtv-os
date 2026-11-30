package os.cube.design

/**
 * BLOCK / SIGNAL colour tokens. Graphite chassis, flat panels, one colour per app, and one
 * system SIGNAL (acid lime) that marks the screen's main action and *your choice* (focus,
 * press). Call [load] once per screen build with the resolved theme.
 *
 * Day theme: lime washes out on a light chassis, so there the signal turns into a black block
 * with lime content — same weight, same role.
 */
object Tokens {
    var dark = true; private set
    fun load(dark: Boolean) { this.dark = dark }

    private fun t(light: Long, dark: Long) = (if (this.dark) dark else light).toInt()

    /** The chassis colour of either theme (e.g. the colour a theme flip fades to). */
    fun bg(dark: Boolean) = (if (dark) 0xFF111214 else 0xFFE3E3DE).toInt()
    val BG get() = bg(this.dark)                     // chassis
    val PLATE get() = t(0xFFF2F2EE, 0xFF1C1D20)     // blocks and plates at rest
    val PLATE_2 get() = t(0xFFD3D3CD, 0xFF27282C)   // chips, unlit lane cells, raised plates
    val RULE get() = t(0xFFC9C9C3, 0xFF36373C)      // 1–2 px rules
    val INK get() = t(0xFF0E0F10, 0xFFF1F1EC)       // text, icons
    val INK_2 get() = t(0xFF5F6063, 0xFF9C9DA1)     // secondary text, micro labels
    val INK_3 get() = t(0xFF8A8B8E, 0xFF6A6B6F)     // marks and disabled only, never body text
    val ON_INK get() = t(0xFFF2F2EE, 0xFF0C0D0E)    // content on an INK fill
    /** A light-grey tag (Marathon's label plate): always dark text. */
    val CHIP get() = t(0xFF0E0F10, 0xFFCBCCC7)
    val ON_CHIP get() = t(0xFFE3E3DE, 0xFF0C0D0E)

    const val LIME = 0xFFD6F53F.toInt()
    const val BLACK = 0xFF0C0D0E.toInt()
    /** The signal: lime fill + black content at night, black fill + lime content by day. */
    val ACCENT get() = if (dark) LIME else BLACK
    val ON_ACCENT get() = if (dark) BLACK else LIME
    /** LIVE / errors: a red that is not any app's colour. */
    const val RED = 0xFFFF3B30.toInt()
    const val ON_RED = 0xFF0C0D0E.toInt()
    val SCRIM get() = (BG and 0x00FFFFFF) or (0xC8 shl 24)   // BG at 78 %
    val AMBIENT get() = 0xFF8A8C8C.toInt()
    const val AMBIENT_NIGHT = 0xFF4A4B4B.toInt()

    /** Background field marks (registration crosses). */
    val GHOST get() = t(0xFFB9B9B3, 0xFF3A3B40)
    val DITHER get() = t(0xFFD6D6D0, 0xFF16171A)

    /**
     * One colour per app, the same on the TV and on the phone. Content on any of them is [BLACK].
     * Keys are the app glyph names (Apps.kt / remote).
     */
    fun app(glyph: String): Int = when (glyph) {
        "youtube" -> 0xFFFF4B2B
        "spotify" -> 0xFF22E3A0
        "cinema" -> 0xFF8C6BFF
        "anime" -> 0xFFFF5DA8
        "games" -> 0xFF3E7CFF
        "browser" -> 0xFFFF9F1C
        "airplay" -> 0xFF4CD6FF
        else -> 0xFFCBCCC7
    }.toInt()

    /** App colour by package (for the «Продолжить» history, which knows packages, not glyphs). */
    fun appOfPackage(pkg: String): Int = app(when {
        pkg.contains("smarttube") || pkg.contains("youtube") || pkg.contains("videomanager") -> "youtube"
        pkg.contains("spotify") -> "spotify"
        pkg.contains("msx") || pkg.contains("lift") -> "cinema"
        pkg.contains("anilibria") || pkg.contains("aniliberty") -> "anime"
        pkg.contains("limelight") || pkg.contains("steamlink") -> "games"
        pkg.contains("tvwebbrowser") -> "browser"
        pkg.contains("airplay") || pkg.contains("softmedia") -> "airplay"
        pkg.contains("vlc") -> "browser"
        else -> ""
    })
}
