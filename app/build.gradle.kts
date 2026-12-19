plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.instinct.bubble"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.instinct.bubble.demo"
        // 30 = Android 11. Lets the overlay code use WindowMetrics/WindowInsets.Type without compat shims.
        minSdk = 30
        // 34 on purpose: keeps activity behaviour simple for a demo. Instinct's team will already target higher.
        targetSdk = 34
        versionCode = 3
        versionName = "0.2.1-demo"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
