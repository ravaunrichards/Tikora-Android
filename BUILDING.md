# Building TIKORA Android

## Requirements

- JDK 17
- Android SDK Platform 36
- Android Build Tools 36.0.0
- The checked-in Gradle 8.13 wrapper

## Local configuration

The native client reads only the public Supabase project URL and public anon/publishable key from Gradle properties or environment variables:

```properties
TIKORA_SUPABASE_URL=https://YOUR_PROJECT.supabase.co
TIKORA_SUPABASE_ANON_KEY=YOUR_PUBLIC_PUBLISHABLE_OR_ANON_KEY
```

Store local values in `~/.gradle/gradle.properties` or the local shell environment. Never commit populated `.env` files, local.properties, service-role keys, database passwords, LiveKit API secrets, payment secrets or signing material.

The application can compile without backend values. Authentication, feeds, media, messaging and LIVE cannot be runtime-verified until the owner configures the correct existing TIKORA Supabase project and required server-side services.

## Build and test

Run from the repository root:

```bash
./gradlew --version
./gradlew --no-daemon :app:assembleDebug
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:lintDebug
```

Combined CI-equivalent verification:

```bash
./gradlew --no-daemon --stacktrace :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Debug APK output:

`app/build/outputs/apk/debug/app-debug.apk`

## Release

A production release requires owner-controlled signing material stored only in protected CI secrets or a secure local signing configuration. Never commit keystores or passwords. Configure Play App Signing in the owner's Play Console, verify application identity and signing lineage, then build and test a signed Android App Bundle.

Before Play Store submission, complete the applicable privacy, terms, support, Data Safety, user-generated-content moderation, account deletion, age/safety, billing and Jamaica compliance reviews. A successful debug build is not a production release.
