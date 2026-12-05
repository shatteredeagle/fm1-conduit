plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "fm1.conduit"
    compileSdk = 36
    defaultConfig { applicationId = "fm1.conduit"; minSdk = 29; targetSdk = 36; versionCode = 16; versionName = "0.5.6" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
    // Release signing comes from the environment (CI secrets, or ~/.config/fm1-conduit/signing.env locally). Without it a
    // release build is simply left unsigned; debug builds are unaffected.
    val ksPath = System.getenv("CONDUIT_KEYSTORE")
    signingConfigs {
        if (ksPath != null) create("release") {
            storeFile = file(ksPath)
            storePassword = System.getenv("CONDUIT_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("CONDUIT_KEY_ALIAS")
            keyPassword = System.getenv("CONDUIT_KEY_PASSWORD")
        }
    }
    buildTypes {
        // Test builds install next to the real app instead of replacing it (different signature).
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = false
            if (ksPath != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    buildFeatures { compose = true }
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation("androidx.webkit:webkit:1.12.1")   // document-start script for the editors' Web MIDI bridge
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
}
