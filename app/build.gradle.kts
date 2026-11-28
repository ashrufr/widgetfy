plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "com.widgetfy"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.widgetfy"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    // No third-party dependencies. Everything is built on the Android framework.
}
