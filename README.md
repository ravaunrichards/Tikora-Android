# TIKORA Android

Native Android application for TIKORA, built with Kotlin and Jetpack Compose.

> TikTok Android is the functional and interaction benchmark. TIKORA uses its own identity, original assets, services, and product rules.

## Status

This repository is the native Android application target. The initial project foundation is being established; this README does not claim feature or production completion.

## Current development

The fuller native implementation is maintained on [`native-android-foundation`](https://github.com/ravaunrichards/Tikora-Android/tree/native-android-foundation) and reviewed in [Draft PR #1](https://github.com/ravaunrichards/Tikora-Android/pull/1). The default branch contains only the initial project shell; do not mistake it for the complete native application.

## Technology

- Kotlin
- Jetpack Compose / Material 3
- AndroidX lifecycle and navigation
- CameraX (planned integration)
- AndroidX Media3 (planned integration)
- Existing TIKORA Supabase and LiveKit services, integrated through secure client/server boundaries

## Build

Requires JDK 17 and Android SDK platform/build tools compatible with the configured Android Gradle Plugin.

```bash
./gradlew :app:assembleDebug
```

On Windows:

```powershell
.\gradlew.bat :app:assembleDebug
```

## Repository rules

- Never commit signing keys, service-role keys, access tokens, or production secrets.
- Keep the existing TIKORA web application and backend repositories intact.
- Do not create a second identity/database system for Android.
- Reference repositories are read-only design and behavior sources; do not bulk-copy third-party copyrighted assets.
- Do not describe a feature as native until its actual Android implementation is present and tested.

See [ARCHITECTURE.md](docs/ARCHITECTURE.md), [BUILDING.md](docs/BUILDING.md), and [SECURITY.md](SECURITY.md).
