# Native Android implementation status

**Current branch:** `native-android-foundation`  
**Repository:** `ravaunrichards/Tikora-Android`  
**Status:** Active implementation; not production-ready, not merged, and not closed.

## Verified implementation in source

### Native foundation
- Kotlin application with Jetpack Compose UI.
- Native Android application shell and bottom navigation: Home, Discover, Create, Inbox and Profile.
- Package identity `com.tikora.app`, minimum API 26, target API 36.
- Native Android resources and adaptive launcher icon.
- Gradle build, JDK 17 / Gradle 8.13 CI workflow and Android SDK API 36 provisioning.
- Repository uses Git SHA-256 object format; CI initializes the correct object format and generates/pins the Gradle wrapper.

### Identity and backend
- Supabase email/password sign-in and sign-up.
- Session refresh and sign-out against the existing TIKORA Supabase project.
- AES/GCM-encrypted local session persistence using Android Keystore.
- Shared TIKORA profile read and edit operations.
- Creator search and avatar display.
- Follow / unfollow operations and the server-side private-account follow-request RPC.
- Existing private bucket `tikora-media` used for signed media retrieval and authenticated uploads.
- No service-role key, database password, LiveKit server secret or payment secret is embedded in the app.
- No new Supabase project, migration or duplicate database has been introduced.

### Native social video experience
- For You, Following and Friends tabs using `get_tikora_discovery_feed`.
- Full-screen vertical Compose pager.
- Media3 video playback; Coil image rendering.
- Playback is paused when a feed page is not current.
- Existing viewer-like, bookmark and repost state is hydrated from TIKORA tables.
- Likes, bookmarks and reposts persist through the existing RLS-protected tables.
- Native share-sheet handoff.
- Persisted comments list and comment submission using existing `comments` and `profiles`.
- Post search and trending hashtag discovery through the existing `search_tikora_posts` and `get_tikora_trending_hashtags` RPCs.
- User reporting from Discover through the existing server-enforced `submit_tikora_user_report` RPC.
- View/watch-time reporting through existing `record_tikora_post_view` RPC.

### Native publishing
- Front/rear camera switching and pause/resume recording controls.
- Bounded 300 MB Media3 LRU video cache for native feed playback.
- Native profile gallery backed by the signed-in user's published TIKORA posts.
- Direct-message image/video/audio attachments up to 25 MB, streamed to a temporary file with a hard size cap, uploaded under the existing authenticated `messages/{userId}/...` storage path, then cleaned up if message insertion fails.
- CameraX preview and video recording.
- Camera and microphone runtime permission requests.
- Photo-library selection and single-photo publishing to the existing private `tikora-media` bucket and `posts` table, with temporary-file cleanup and uploaded-object rollback on failure.
- Video upload to existing private `tikora-media` bucket and post creation in existing `posts`.
- Text post publishing.
- Upload validation enforces the existing 250 MB maximum and current caption length contract.

### Native LIVE foundation
- TIKORA LIVE host-room creation/rejoin using existing `live_rooms` and the host-membership trigger.
- LiveKit token requested from the existing authenticated `livekit-token` Edge Function.
- LiveKit Android client connection; no client-side token signing.
- Camera and microphone publish controls.
- Local camera preview through a LiveKit `TextureViewRenderer`.
- Audio-only mode and audience choice.
- Room activation and end operations through existing TIKORA room records.

## Current CI state

- The SHA-256 repository checkout succeeds.
- JDK 17 setup succeeds.
- Gradle 8.13 setup succeeds.
- Android API 36 / build-tools 36.0.0 installation succeeds.
- Gradle wrapper generation and verification have succeeded in earlier CI attempts.
- The latest build must pass `testDebugUnitTest`, `lintDebug` and `assembleDebug` before the native code can be described as compiled.
- A debug APK must be uploaded as a workflow artifact before reporting an APK artifact as delivered.
- CI compilation is not backend integration verification: GitHub Actions requires the owner to configure the public-client variables `TIKORA_SUPABASE_URL` and `TIKORA_SUPABASE_ANON_KEY` before any live backend smoke test can run.

Check the [native Android workflow](https://github.com/ravaunrichards/Tikora-Android/actions/workflows/android-native.yml) for current build evidence.

## Outstanding requirements — not complete / not yet verified

### Feed, discovery and creator tools
- Feed preloading/cache, robust network recovery, pagination and ranking quality verification.
- Full post detail and threaded replies, comment reactions/pinning, report-review/moderation controls and shareable deep links. User-submitted reports are implemented, but moderation operations remain outstanding.
- Friends relationship semantics and full social graph UI.
- Creator profile gallery/grid, profile tabs, follower/following lists, privacy controls, account verification display and full profile-photo upload/change.
- Full search coverage for sounds, LIVE and topics; current post search and trending hashtags are implemented.
- Creator Stories currently has a data model only; story capture, viewer, expiry lifecycle, interactions and moderation are not complete.

### Camera and editor
- Multi-clip capture, pause/resume, timer, camera switch and advanced recording settings.
- Native camera photo capture and multi-photo carousel publishing; photo-library selection and single-photo publishing are implemented.
- Video trimming, split/reorder, transitions, filters, effects, stickers, text overlays, sound mixing, voice-over, captions and rendered export.
- Resumable/background uploads, upload retries, draft management and scheduled publishing.
- Full media compatibility and interrupted-network testing.

### Inbox and notifications
- Inbox conversation list from the signed-in user's messages, recent participant grouping and unread/read state.
- Realtime message updates, attachments, voice notes, typing/presence and message requests.
- Push notification provider integration, device registration, notification channels and deep links.
- Native incoming-call notifications and Android Telecom integration.

### LIVE, calling and real-time services
- Viewer room join/browse, viewer list, chat, reactions, gifts and creator monetization.
- Native Multi-Guest, Co-Host, battle, room moderation, host controls, LIVE recordings/Egress, replay and reconnect.
- Audio route selection (earpiece/speaker/wired/Bluetooth) and background LIVE lifecycle/foreground-service design.
- One-to-one and group calls, incoming-call UI, screen share and call history.
- Multi-device host/viewer/guest acceptance testing with deployed provider credentials.

### Monetization, modules and administration
- Native wallet, gift tray, gift animation playback, gifter progression and rankings.
- Google Play Billing for eligible in-app digital purchases and policy-compliant routing; existing web payment methods must remain unchanged.
- Native entry points and feature integrations for GameWave, MeetWave, Academy, MixWave, Nightstream, Tikora Network and all other supported modules.
- Native administration surfaces and server-enforced admin permissions.
- Age, safety, restricted-module and parental/eligibility rules verified end-to-end.

### Production release and quality
- Physical-device and emulator acceptance testing across low, mid and high-end devices.
- Accessibility, screen reader, large-font and reduced-motion checks.
- Startup, memory, thermal, battery, data usage, ANR and crash testing.
- Secure production signing keystore, GitHub Actions signing configuration and Play App Signing verification.
- Signed release AAB/APK, Play Console Data Safety, UGC, child-safety, account-deletion, billing and Jamaica compliance review.
- Complete privacy, terms, support and policy URLs and legal owner approvals.
- Production provider credentials and webhooks verified, not assumed.

## Safety and preservation boundary

- This repository is a native client only.
- The production web app in `ravaunrichards/Tikora` remains intact and is not replaced.
- Existing Supabase schema, migrations, RLS, Edge Functions, LiveKit project, payment providers, Render services and standalone module repositories remain owned by the existing platform.
- Do not apply migrations from this Android repository to production.
- Do not merge the native branch or claim full TikTok-level parity until the outstanding features above are implemented and verified.
