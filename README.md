# Widgetfy

**Widgetfy** is a minimal Android app, in Kotlin with **no third-party runtime dependencies**, that creates **resizable home-screen widgets showing a chosen portion of a website**.

## About

Widgetfy is a web-clip widget app. Add a widget, load any webpage, drag a rectangle over the exact portion you want, and save. The app renders the page offscreen, captures a screenshot of that region, and displays it in a **resizable** home-screen widget. The selected portion is re-captured periodically, on resize/re-render, on reconfigure, and after reboot.

- **App:** `com.widgetfy`, `minSdk 26`, `targetSdk/compileSdk 34`, Kotlin + Android framework only.
- **Widget:** `WebClipWidgetProvider`, `@xml/widget_webclip`, `@layout/widget_webclip`, `android:resizeMode="horizontal|vertical"`.
- **Configuration:** `WebClipConfigureActivity` (`APPWIDGET_CONFIGURE`); `RegionSelectorView`; per-`appWidgetId` settings.
- **Capture:** `CaptureService` + `CaptureEngine`; offscreen `WebView`; `WebView.enableSlowWholeDocumentDraw()`; software layer; `capturePicture()` / `draw(Canvas)`; crop; PNG saved; `RemoteViews.setImageViewBitmap`.
- **Refresh:** `RefreshScheduler` (`AlarmManager.setInexactRepeating`), per-widget minutes; `APPWIDGET_RECONFIGURE`; `RECEIVE_BOOT_COMPLETED`.
- **Permissions:** `INTERNET`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED`. No accounts, no analytics, no network calls by Widgetfy itself; only the user-chosen webpage is loaded.

## Use

1. Install and open **Widgetfy**.
2. Tap **Add web-clip widget**, or long-press home screen → **Widgets** → **Widgetfy** → **Web clip**.
3. Enter a website URL and tap **Load**. The page is shown in a `WebView`.
4. Scroll the page. Tap **Select area**. Drag a rectangle over the portion to capture. Leave nothing selected to capture the visible area.
5. Optional: set a widget title and refresh interval in minutes.
6. Tap **Save**. The widget appears. Resize it on the home screen. Tap it to reconfigure.

## Build

Requires JDK 17+, Android SDK, Gradle. The repo includes the Gradle wrapper.

```sh
cd widgetfy
# Point at your Android SDK, or set ANDROID_HOME / ANDROID_SDK_ROOT
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # local.properties is gitignored

./gradlew :app:assembleDebug
# app/build/outputs/apk/debug/app-debug.apk

adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release:

```sh
./gradlew :app:assembleRelease
```

`local.properties`, `build/`, `app/build/`, keystores, and signing secrets are not committed.

## Test

- `./gradlew :app:assembleDebug` verifies Kotlin + resource compilation.
- Runtime testing requires a connected Android device/ADB or an Android emulator.
- **Emulator note:** on x86_64 Linux, `x86_64` Android emulator images require **KVM** (`/dev/kvm`, CPU `vmx`/`svm`); `-no-accel`/`-accel off` is not enough for `x86_64`. On a host without KVM, use a physical device or a KVM-enabled machine. `arm64-v8a` images are not supported by QEMU2 on an `x86_64` host.

## Repository

Source is published on GitHub as `widgetfy`. Git remote uses SSH:

```sh
git remote add origin git@github.com:ashrufr/widgetfy.git
git push -u origin main
```

GitHub credentials are never committed. Local `~/.git_credentials` is only used outside the repo for API auth; it is not added to the project.

## Limitations

- Offscreen `WebView.draw(Canvas)` / `capturePicture()` rendering is best-effort. Some dynamic/JS-heavy pages may not render perfectly offscreen.
- `WebView.getScale` is used for region mapping; `WebView.getScale` and drawing-cache APIs are deprecated but still used.
- No arbitrary-website sandboxing beyond Android `WebView`; `INTERNET` is required.
- `AlarmManager.setInexactRepeating` is inexact; exact schedules are not guaranteed.
