plugins {
    // Built-in Kotlin (AGP 9): no org.jetbrains.kotlin.android plugin.
    id("com.android.application")
}

android {
    namespace = "com.widgetfy"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.widgetfy"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
        // Deprecated platform APIs that still have no replacement are reported
        // as warnings so a real regression stays visible.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "ObsoleteSdkInt")
    }
}

dependencies {
    // No third-party dependencies. Everything is built on the Android framework.
}
