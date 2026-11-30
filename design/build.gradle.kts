// Shared by the launcher (TV) and the remote (phone): tokens, type, motion, red ownership,
// the dot font, plates, the background field, icons and fonts. One system, two devices.
plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "os.cube.design"
    compileSdk = 34
    defaultConfig { minSdk = 26 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
