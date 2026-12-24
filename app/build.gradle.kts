plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dk.buzzklima.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dk.buzzklima.app"
        minSdk = 30          // Android 11+
        targetSdk = 35
        // Every GitHub build gets a higher number, so Android accepts it as an update.
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = 100 + run
        versionName = "1.0.$run"
    }

    // Permanent release key. In GitHub Actions it comes from the repo secrets
    // BUZZ_KEYSTORE_BASE64 + BUZZ_KEYSTORE_PASSWORD (see .github/workflows/build-apk.yml).
    // The key file itself is NEVER committed.
    val ksFile = System.getenv("BUZZ_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (ksFile != null) {
            create("release") {
                storeFile = ksFile
                storePassword = System.getenv("BUZZ_KEYSTORE_PASSWORD")?.trim()
                keyAlias = "buzzklima"
                keyPassword = System.getenv("BUZZ_KEYSTORE_PASSWORD")?.trim()
            }
        }
    }

    // "full" presses the buttons in the VW app and needs Android's accessibility access.
    // Google Play Protect blocks such apps when they are installed from a downloaded file,
    // so "lite" is the same app without climate control and without that access.
    flavorDimensions += "access"
    productFlavors {
        create("full") {
            dimension = "access"
            buildConfigField("boolean", "CLIMATE", "true")
        }
        create("lite") {
            dimension = "access"
            applicationIdSuffix = ".lite"
            versionNameSuffix = "-lite"
            buildConfigField("boolean", "CLIMATE", "false")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without the release key (e.g. a local build) fall back to the debug key.
            signingConfig = if (ksFile != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
