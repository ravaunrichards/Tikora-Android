# Building TIKORA Android

## Requirements
- JDK 17
- Android SDK
- Android SDK Platform 36

## Build
A Gradle wrapper must be generated and checked in with the pinned Gradle distribution before local wrapper builds can run:
```bash
gradle wrapper --gradle-version 8.13
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
```

Do not commit local.properties or signing material.

## Release
Release signing must be supplied through protected CI secrets or a secure local signing configuration. Never commit keystores or passwords. Build an Android App Bundle only after signing, policy configuration, and release tests are verified.
