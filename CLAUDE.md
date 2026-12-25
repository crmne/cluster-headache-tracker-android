# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Overview

Hotwire Native Android shell for the Cluster Headache Tracker web app (https://clusterheadachetracker.com). The web app renders every screen; the shell adds native tabs, modals, bridge components, a home-screen widget, app shortcuts and file handling.

## Toolchain

- JDK: use Android Studio's bundled JBR (`export JAVA_HOME=/opt/android-studio/jbr`). AGP doesn't run on newer system JDKs.
- Android SDK at `~/Android/Sdk` (`local.properties`), compile/target SDK 37, build-tools 37.
- Gradle 9.8 wrapper, AGP 9.4 (built-in Kotlin), Kotlin 2.4, Hotwire Native 1.3.1, Joe Masilotti's bridge-components v0.14.0 (JitPack), Sentry Android SDK 8.69 (`sentry-android-core` and `-ndk`, without its Gradle plugin: release builds aren't minified, so there's no mapping to upload).
- minSdk 28 (Android 9).
- The app is `com.clusterheadachetracker.app` (`applicationId`), the code `me.paolino.clusterheadachetracker` (`namespace`): name activities in full in `adb shell am start -n`.

## Commands

```bash
./gradlew assembleDebug                         # Debug APK against production
./gradlew installDebug -PbaseUrl=http://localhost:3078   # Point a build at a local Rails server
./gradlew installDebug -PsentryDsn=https://...   # Let a debug build report crashes, to a test project
./gradlew testDebugUnitTest                     # JVM unit tests
./gradlew connectedDebugAndroidTest             # Espresso + UI Automator tests on a device/emulator
./gradlew lintDebug detekt spotlessCheck        # Static checks (CI runs these)
./gradlew spotlessApply                         # Format
```

Local server on the emulator: run Rails on a free port, then `adb reverse tcp:3078 tcp:3078` and build with `-PbaseUrl=http://localhost:3078` (debug builds allow cleartext). The WebView can be inspected/driven over CDP: `adb forward tcp:9333 localabstract:webview_devtools_remote_<pid>`.

## Architecture

- `ClusterHeadacheTrackerApplication`: Hotwire config (logger, user agent prefix from `AppUserAgent`: `ClusterHeadacheTracker; platform=android; version=…; build=…;`, plus `store=play;` when Google Play installed the app, so the web app never offers Play installs the GitHub APK), path configuration (bundled `assets/json/path-configuration.json`, remote `/configurations/android_v2.json`), fragment destinations, route decision handlers, bridge components, dynamic color.
- `MainActivity`: splash screen, edge-to-edge, `HotwireBottomNavigationController` with lazy tabs (Logs, Charts, New action tab, Medications, Account), auth reset, shortcut/widget deep links (`DeepLinks`, action `OPEN_PATH` + `path` extra, resolved by `AppRoutes.urlForPath`).
- Fragments: `WebFragment` (`hotwire://fragment/web`) shows every screen; the modal context alone makes one a modal, full-screen so library bridge components find a `HotwireFragment` toolbar. `WebModalFragment` (`hotwire://fragment/web/modal`) does the same and stays registered only for installs with a cached older path configuration. Both handle 401 → sign-in and attach the download listener.
- Bridge components: Joe's core set (alert, form, haptic, menu, review-prompt, search, share, theme, toast), our `button` (`AppButtonComponent`: native print, sign-out and sponsor, decided by `nativeAction`, falling back to `androidImage` and the English title for older servers), `download` (PDF reports), `widget-status` (`connect` stores the payload for the widget/shortcuts; `clear`, sent by signed-out pages, forgets it).
- Downloads (`downloads/`): same-host `.pdf`/`.csv` and WebView downloads are fetched with the WebView cookies into `cacheDir/downloads` and opened via FileProvider with a Share option.
- Widget and shortcuts (`widget/`): Glance `AttackWidget` (live timer while ongoing, days attack-free otherwise), static shortcuts in `res/xml/shortcuts.xml`, dynamic "End attack" shortcut while ongoing. Data only comes from the `widget-status` bridge payload in SharedPreferences (`widget_status`, excluded from backups); widgets never call the server.
- File uploads (camera + gallery) are handled by Hotwire Native's built-in file chooser.
- Crash reports (`CrashReports`): release builds send uncaught exceptions, ANRs, native crashes, a lost web view renderer and bridge messages that can't be decoded to our Bugsink (errors.plenty.is); debug builds and tests send nothing without `-PsentryDsn`. This is health data, so reports hold where the code failed and the device, never what was on screen or who used it: no user, installation ID, request, extras or URLs, only the SDK's lifecycle breadcrumbs, and exception messages only for types whose messages describe code (`typesWithSafeMessages`). Turn a Sentry integration off rather than scrub what it sends, never add what a person typed or a bridge payload to a report, and change the README's privacy section, `fastlane/README.md` and the web app's privacy policy with it. `CrashReportsTest` checks all of this.

## Path configuration

Rules merge in order, later rules win, and patterns match path plus query string. Keep `.*` first. The bundled copy mirrors the server's `public/configurations/android_v2.json`; `PathConfigurationTest` checks the important outcomes. Released versions read the same file, so don't ask for `hotwire://fragment/web/modal` in it: in v2.1.1 that's a bottom sheet, where bridge components crash.

## Strings

User-facing strings live in `res/values{,-de,-it,-es}/strings.xml`; add all four languages.

## Development tips
- Hotwire Native Android source: https://github.com/hotwired/hotwire-native-android
- Rails app: ../cluster-headache-tracker
- Don't overcomplicate things.
