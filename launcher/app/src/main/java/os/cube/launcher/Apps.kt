package os.cube.launcher

import android.content.Intent
import android.provider.Settings

/**
 * One app tile on the home screen. The first installed package in [packages] wins.
 * [onPlay]: the first package is on Google Play, so a missing app opens its Play page.
 */
data class AppTile(val title: String, val packages: List<String>, val glyph: String, val sub: String, val onPlay: Boolean = false)

/** One system plate in the bar (§5.2): icon only, its name goes to the Readout. */
data class QuickTile(val title: String, val glyph: String, val action: QuickAction)

sealed interface QuickAction {
    data class Open(val intents: List<Intent>) : QuickAction
    object SleepTimer : QuickAction
    object AllApps : QuickAction
    /** Opens the НАСТРОЙКИ sheet (Проектор, Wi-Fi, Звук · вывод, DNS, Тема, Система, О системе). */
    object Settings : QuickAction
}

object Apps {
    /** The home row (7 blocks), in the user's order: YouTube, Spotify, Кино, Аниме, Игры, Браузер, AirPlay. */
    val home = listOf(
        AppTile("YouTube", listOf("org.smarttube.stable", "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta"), "youtube", "SMARTTUBE"),
        AppTile("Spotify", listOf("com.spotify.tv.android", "com.spotify.music"), "spotify", "SPOTIFY"),
        AppTile("Кино", listOf("de.benzac.msx"), "cinema", "LIFT · MSX", onPlay = true),   // Lift via Media Station X
        AppTile("Аниме", listOf("ru.radiationx.anilibria.app.tv"), "anime", "ANILIBERTY"),   // AniLiberty TV
        AppTile("Игры", listOf("com.limelight", "com.valvesoftware.steamlink"), "games", "MOONLIGHT", onPlay = true),
        AppTile("Браузер", listOf("com.phlox.tvwebbrowser"), "browser", "TV BRO"),
        // the projector is an HDMI source with no HDMI input, so this receives from iPhone/Mac instead
        AppTile("AirPlay", listOf("io.github.jqssun.airplay", "com.softmedia.receiver"), "airplay", "ПРИЁМНИК"),
    )

    private fun tv(cls: String) = Intent().setClassName("com.android.tv.settings", "com.android.tv.settings.$cls")

    /**
     * Picture + sound. On this Skyworth (TvSettings 14) the combined Display & Sound screen
     * is the only picture screen; DISPLAY_SETTINGS does not resolve. Explicit components,
     * so the "Open with" chooser can never appear.
     */
    val projectorSettings = listOf(
        tv("device.displaysound.DisplaySoundActivity"),
        Intent(Settings.ACTION_SOUND_SETTINGS).setPackage("com.android.tv.settings"),
        Intent(Settings.ACTION_SETTINGS),
    )

    /**
     * Bluetooth speaker / headphones. This firmware has no BLUETOOTH_SETTINGS screen; the accessory
     * screen (CONNECT_INPUT) lists paired devices and pairs new ones.
     */
    val soundSettings = listOf(
        Intent("com.google.android.intent.action.CONNECT_INPUT").setPackage("com.android.tv.settings"),
        tv("accessories.AddAccessoryActivity"),
        Intent().setClassName("com.droidlogic.tv.settings", "com.droidlogic.tv.settings.SoundActivity"),
        Intent(Settings.ACTION_SOUND_SETTINGS).setPackage("com.android.tv.settings"),
    )

    /** Sound output settings (format, volume behaviour): vendor screen, then the system one. */
    val soundOutput = listOf(
        Intent().setClassName("com.droidlogic.tv.settings", "com.droidlogic.tv.settings.SoundActivity"),
        Intent(Settings.ACTION_SOUND_SETTINGS).setPackage("com.android.tv.settings"),
    )

    val wifiSettings = listOf(Intent(Settings.ACTION_WIFI_SETTINGS))

    val systemSettings = listOf(Intent(Settings.ACTION_SETTINGS).setPackage("com.android.tv.settings"), Intent(Settings.ACTION_SETTINGS))

    /** The four system plates: ЕЩЁ · ЗВУК · СОН · НАСТРОЙКИ. */
    val quick = listOf(
        QuickTile("Ещё", "more", QuickAction.AllApps),
        QuickTile("Звук", "sound", QuickAction.Open(soundSettings)),
        QuickTile("Сон", "sleep", QuickAction.SleepTimer),
        QuickTile("Настройки", "settings", QuickAction.Settings),
    )
}
