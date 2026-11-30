plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    // fonts stored, not deflated: the system mmaps them instead of inflating into RAM
    androidResources { noCompress += "ttf" }
    namespace = "os.cube.remote"
    compileSdk = 34
    defaultConfig { applicationId = "os.cube.remote"; minSdk = 26; targetSdk = 34; versionCode = 1; versionName = "0.1" }
    buildTypes { release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt")); signingConfig = signingConfigs.getByName("debug") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += listOf("kotlin/**", "kotlin-tooling-metadata.json", "META-INF/*.version", "META-INF/version-control-info.textproto") }
}
dependencies { implementation(project(":design")); implementation(project(":atv")) }
