plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.classic.whatsapp"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.classic.whatsapp"
        minSdk = 31
        targetSdk = 35
        versionCode = 50
        versionName = "0.39.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    // One fixed key for every CI build, so updates install over the old version.
    signingConfigs {
        create("fixed") {
            storeFile = rootProject.file("signing/classic.p12")
            storeType = "pkcs12"
            storePassword = "classicpass"
            keyAlias = "classic"
            keyPassword = "classicpass"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("fixed") }
        release {
            // R8 + resource shrinking: a much smaller, faster APK than the debug build (which also runs Compose unoptimised).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    // In-app video playback (media viewer)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    // Required by UniFFI-generated Kotlin bindings
    implementation("net.java.dev.jna:jna:5.15.0@aar")
}
