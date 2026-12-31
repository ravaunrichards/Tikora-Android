# TIKORA Native Android

A dedicated native Android client for the existing TIKORA platform.

**Application:** TIKORA  
**Repository:** `ravaunrichards/Tikora-Android`  
**Package ID:** `com.tikora.app`  
**Language/UI:** Kotlin + Jetpack Compose  
**Minimum Android:** API 26  
**Target Android:** API 36 (compiled against API 36)

## Product direction

This is a native Android application, not a WebView wrapper. TikTok Android is the functional benchmark for familiar social-video workflows; TIKORA retains its own branding, assets, data and product rules. Existing TIKORA web, backend, standalone modules and repositories remain separate and must not be replaced by this repository.

## Shared backend

The client connects to the existing TIKORA Supabase project through its public Auth, PostgREST and Storage endpoints. It uses the existing discovery RPC, profile rows, posts, post likes, bookmarks, comments, direct messages and private `tikora-media` storage bucket.

Do not create another Supabase project or copy production records into this app. Database schemas and migrations remain owned by the production `Tikora` repository. No migrations are added here.

Only the Supabase URL and public anon/publishable key are included in the client build. A service-role key, database password, LiveKit API secret, payment secret or other privileged credential must never be put in Gradle properties committed to Git, Android resources, BuildConfig, or an APK.

## Build

Requirements:
- JDK 17
- Android SDK Platform 36 and Build Tools 36
- Gradle 8.13 (the CI workflow installs it)
- Android Studio with a compatible Android Gradle Plugin 8.13.2 installation

Set local Gradle properties outside version control, for example in `~/.gradle/gradle.properties`:

```properties
TIKORA_SUPABASE_URL=https://YOUR_PROJECT.supabase.co
TIKORA_SUPABASE_ANON_KEY=YOUR_PUBLIC_PUBLISHABLE_OR_ANON_KEY
```

Or set those two variables in the shell environment.

Build and test:

```bash
./gradlew --version
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Debug APK output:

`app/build/outputs/apk/debug/app-debug.apk`

The Gradle wrapper scripts and JAR are checked into this repository, and the distribution is pinned in `gradle/wrapper/gradle-wrapper.properties`. Use `./gradlew` for repeatable local and CI builds.

## Reference sources

Use the separate TIKORA reference repositories as design/behaviour source material. Start with:
- https://github.com/ravaunrichards/Tikora-References
- https://github.com/ravaunrichards/Tikora-UI-UX-References
- https://github.com/ravaunrichards/Tikora-Live-Streaming-References
- https://github.com/ravaunrichards/Tikora-Messaging-References
- https://github.com/ravaunrichards/Tikora-Authentication-References

The references are not duplicated wholesale into this repo. Reference screenshots guide feature behaviour and layout; TIKORA must use its own original identity and properly licensed assets.

## Current implementation checkpoint

The initial native client foundation includes:
- Native Compose shell and bottom navigation.
- Secure encrypted session persistence using Android Keystore.
- Existing Supabase email/password authentication and session refresh.
- Existing TIKORA discovery feed RPC.
- Native Media3 video playback for signed private media URLs.
- Existing post likes, bookmarks and comments.
- Existing creator and post search RPCs, plus trending-hashtag discovery.
- User reporting through the existing server-enforced TIKORA report RPC.
- Existing direct-message read/send endpoints and supported media attachments.
- Native CameraX video capture, photo-library selection, and photo/video upload and post creation.
- Native LIVE host setup and LiveKit publishing foundation.
- A pinned Gradle wrapper and SHA-256-aware CI workflow.

This is an implementation checkpoint, not a declaration of full TikTok-level feature parity or production closure. LIVE, notifications, full creator editing, complete profile management, social graph, all TIKORA modules, Play Billing, signing, end-to-end device validation and remaining referenced workflows require their own implementation and evidence. See `docs/IMPLEMENTATION_STATUS.md`.

## Existing integration boundaries

- TIKORA Supabase database schema and migrations remain in the production repository.
- LiveKit server credentials and room authorization remain server-side.
- Payment processing must follow the current Google Play policy for in-app digital goods and preserve the existing web checkout.
- Admin access and all age/restricted-module rules must be enforced by existing backend policies, not client-side visibility alone.

## Operational documentation

- [Build and release procedures](BUILDING.md)
- [Security policy](SECURITY.md)
- [Implementation status and outstanding acceptance criteria](docs/IMPLEMENTATION_STATUS.md)
- [Architecture and backend contracts](docs/ARCHITECTURE.md)
