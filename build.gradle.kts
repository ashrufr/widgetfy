plugins {
    // AGP 9.5 supports API 37 (Android 17). AGP 9 ships built-in Kotlin, so the
    // org.jetbrains.kotlin.android plugin is intentionally not applied anywhere.
    id("com.android.application") version "9.5.3" apply false
}
