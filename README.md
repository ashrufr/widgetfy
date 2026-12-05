# Widgetfy

**Widgetfy** is a minimal Android app, in Kotlin with **no third-party runtime dependencies**, that creates **resizable home-screen widgets showing a chosen portion of a website**.

## About

Widgetfy is a web-clip widget app. Add a widget, load any webpage, drag a rectangle over the exact portion you want, and save. The app renders the page offscreen, captures a screenshot of that region, and displays it in a **resizable** home-screen widget that is asked to take the size of the selection and always shows it filling the widget. The selected portion is re-captured periodically, on reconfigure, and after reboot or an app update.

- **App:** `com.widgetfy`, `minSdk 26`, `targetSdk/compileSdk 37` (Android 17), Kotlin + Android framework only.
- **Toolchain:** AGP 9.5.3 (built-in Kotlin), Gradle 9.6.0, JDK 17+.
- **Widget:** `WebClipWidgetProvider`, `@xml/widget_webclip`, `@layout/widget_webclip`, `android:resizeMode="horizontal|vertical"`, `android:widgetFeatures="reconfigurable"`.
- **Sizing:** `WidgetSizing` asks the host for a frame whose image area matches the selection (`AppWidgetManager.updateAppWidgetOptions`), and `WidgetBitmaps.prepare` stretches the capture over that area. The size the widget is actually drawn at comes from the host's `OPTION_APPWIDGET_SIZES` when it reports one, so an ignored request costs nothing but the stretch.
- **Configuration:** `WebClipConfigureActivity` (`APPWIDGET_CONFIGURE`); `RegionSelectorView` (draw, resize and move the selection); options in `@layout/popup_webclip_options`; per-`appWidgetId` settings. The page can be pinch-zoomed, and the region is saved in the page's own document pixels so a zoomed selection still captures the same content.
- **Capture:** `CaptureJobService` + `CaptureEngine`; offscreen `WebView`; `WebView.enableSlowWholeDocumentDraw()`; software layer; `draw(Canvas)`; PNG saved; `RemoteViews.setImageViewBitmap`.
- **Refresh:** `RefreshScheduler` (`AlarmManager.setInexactRepeating`), per-widget minutes with a **15-minute floor**; `CaptureJobService` is a persisted `JobScheduler` job with a network constraint and backoff; `RECEIVE_BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`.
- **Permissions:** `INTERNET`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED`, `ACCESS_LOCAL_NETWORK`. No accounts, no analytics, no network calls by Widgetfy itself; only the user-chosen webpage is loaded.

## Use

1. Install and open **Widgetfy**.
2. Tap **Add web-clip widget**, or long-press home screen → **Widgets** → **Widgetfy** → **Web clip**.
3. Enter a website URL and tap **Load**. The page is shown in a `WebView`.
4. Scroll and pinch to zoom the page. Tap **Select area**. Drag a rectangle over the
   portion to capture, then drag a corner to resize it or drag inside it to move it.
   Leave nothing selected to capture the visible area.
5. Optional: tap **⋮** for the widget title, refresh interval in minutes (minimum 15),
   **Reverse colours**, **Desktop view**, **Transparent widget frame** and a
   **Page background** choice (keep the page's own, transparent, or a solid colour).
   The options are in a dropdown so the page keeps the rest of the screen.
6. Tap **Save**. The widget appears, sized to the selection where the launcher allows
   it. Resize it on the home screen if it does not. Tap it to refresh, double-tap to
   reconfigure.

Tapping a widget blinks twice, inverted then normal, like a classic Mac menu item — and
says nothing; the widget's own title is left alone. The blink finishes before a new
capture is requested, so the capture cannot land mid-blink; anything that renders the
widget cancels a blink still running.

A small red dot appears in the widget's top-right corner for the whole update — through
the blink and until the fresh capture is published — and is cleared when it is. A
capture that cannot happen (no network, a job deferred, one stopped before publishing)
cannot leave it lit: re-rendering always clears it, and a one-off alarm re-renders the
widget after a minute.

Sizing: the selection is rendered at the size the widget can display — scaled up when
the selection is smaller than the widget, so text stays sharp — and then stretched over
the widget's whole image area, so it is never letterboxed. A widget whose frame the
launcher sized to the selection shows it without distortion; any other size stretches
the selection to fill instead.

Appearance is applied when the widget renders, not when the capture is taken, so
changing it takes effect immediately and the stored capture stays faithful to the
page. Reversing colours inverts RGB and leaves alpha alone. Choosing a page
background replaces the capture's dominant colour — for a rendered page, its
background — with your choice, including fully transparent, so the content can
float straight over the wallpaper.

If widgets stop refreshing in the background, use **Battery optimisation settings** on the main screen and allow Widgetfy to run unrestricted. This matters most on OEM skins that defer background work aggressively.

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

Release (R8 minification and resource shrinking are enabled):

```sh
./gradlew :app:assembleRelease
```

`local.properties`, `build/`, `app/build/`, keystores, and signing secrets are not committed.

## Test

- `./gradlew :app:assembleDebug` verifies Kotlin + resource compilation.
- `./gradlew :app:lintDebug` is clean: no errors or warnings.
- Runtime testing requires a connected Android device/ADB or an Android emulator.
- **Emulator note:** on x86_64 Linux, `x86_64` Android emulator images require **KVM** (`/dev/kvm`, CPU `vmx`/`svm`); `-no-accel`/`-accel off` is not enough for `x86_64`. On a host without KVM, use a physical device or a KVM-enabled machine. `arm64-v8a` images are not supported by QEMU2 on an `x86_64` host.

## Android 17 notes

Behaviour that changed for apps targeting API 37, and how this app handles it:

- **RemoteViews bitmap memory is enforced.** `system_server` rejects an update whose
  image data exceeds `6 * displayWidth * displayHeight` bytes, throwing
  `IllegalArgumentException` instead of only logging. `WidgetBitmaps` computes that
  ceiling from `WindowManager.currentWindowMetrics`, captures at 1.5x the widget's
  largest displayed size, decodes saved PNGs with `inSampleSize`, and
  `WebClipWidgetProvider` falls back to an image-free payload if an update is still
  rejected.
- **Background activity launch restrictions extend to `IntentSender`.** Opening the
  configuration screen from a widget double-tap goes through a `PendingIntent` with
  `MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS` granted on both the creator and
  sender side.
- **`ACCESS_LOCAL_NETWORK` is required** to reach anything on the LAN. It is requested
  at runtime only when the chosen URL points at a local address.
- **Edge-to-edge is enforced**, so both activities pad for the system bars and display
  cutout (`SystemBars.kt`).
- **App memory limits** are tighter, which is why a capture never materialises the
  whole page or the whole selection as one large bitmap.

## Repository

Source is published on GitHub as `widgetfy`. Git remote uses SSH:

```sh
git remote add origin git@github.com:ashrufr/widgetfy.git
git push -u origin main
```

GitHub credentials are never committed. Local `~/.git_credentials` is only used outside the repo for API auth; it is not added to the project.

## Limitations

- A widget's frame belongs to its launcher. There is no public API for a provider to resize a widget, so `WidgetSizing` can only ask: a host that honours `updateAppWidgetOptions` resizes the widget to the selection, and one that does not keeps the size the user gave it. The capture fills the widget either way, so the selection is never letterboxed, but it is stretched when the two shapes differ.
- Offscreen `WebView.draw(Canvas)` rendering is best-effort. Some dynamic/JS-heavy pages may not render perfectly offscreen.
- The region is stored in the page's document pixels, read from `visualViewport` at save time, and the capture scales it into its own pixels with `WebView.getScale()`. That method has been deprecated since API 17 and is still the only way to read the scale a WebView actually applied, including a desktop page's overview scaling. If the page cannot report a viewport, the save falls back to the unzoomed mapping.
- No arbitrary-website sandboxing beyond Android `WebView`; `INTERNET` is required. Cleartext HTTP is permitted via `network_security_config.xml` because the user chooses the URL.
- `AlarmManager.setInexactRepeating` is inexact, and Android does not honour intervals under 15 minutes, so the stored interval is clamped to 15.
- Alarms are deferred while the device is in Doze.
