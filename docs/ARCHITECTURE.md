# TIKORA Android Architecture

## Product boundary
This repository contains the native Android client. The existing TIKORA web client, backend services, Supabase project, LiveKit project, payment services, and standalone modules remain authoritative and are not recreated here.

## Target architecture
- Presentation: Jetpack Compose screens and navigation.
- Domain: use cases and platform-independent business rules.
- Data: repositories, API clients, local cache, and secure session handling.
- Platform: CameraX, Media3, Android notifications, permissions, and lifecycle integrations.
- Integrations: existing TIKORA APIs, Supabase identity/data services, and LiveKit using server-issued credentials.

## Feature domains
Home/feed, discovery, create, video playback, profiles, social interactions, inbox/messaging, notifications, LIVE, gifts/coins, settings, and integrated TIKORA modules.

## Security boundaries
Android is a public client. Never embed Supabase service-role keys, payment secrets, LiveKit API secrets, signing credentials, or privileged backend secrets. Obtain short-lived user-scoped tokens from authorized backend endpoints.

## Implementation status
The initial commit establishes a minimal Compose application shell and build configuration only. It does not claim native feature parity or production readiness. Features must be implemented against existing API contracts and verified before being marked complete.
