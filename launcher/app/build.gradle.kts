plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    // fonts stored, not deflated: the system mmaps them instead of inflating into RAM
    androidResources { noCompress += "ttf" }
    namespace = "os.cube.launcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "os.cube.launcher"
        minSdk = 28
        targetSdk = 34
        versionCode = 2
        versionName = "0.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Signed with the debug key so it installs without extra setup.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    // Kotlin metadata is only for reflection, which the launcher never uses (~1/4 of the APK)
    packaging { resources.excludes += listOf("kotlin/**", "kotlin-tooling-metadata.json", "META-INF/*.version", "META-INF/version-control-info.textproto") }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}
// No androidx, no Compose, no Google libraries: the launcher is plain Android views.

dependencies { implementation(project(":design")) }
