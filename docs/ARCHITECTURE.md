# TIKORA Native Android Architecture

## Client layers

- `app`: application entry point, Compose navigation and screen composition.
- `data`: typed domain models, encrypted session storage and TIKORA Supabase adapter.
- Future isolated feature packages should own feed, creator publishing, camera/editor, messaging, LIVE, profile, wallet and module integrations.

## Backend contracts currently used

The native client connects to the production Supabase project:
- Supabase Auth: `auth/v1/token`, `auth/v1/signup`, `auth/v1/logout`.
- Profiles: `public.profiles`.
- For You/Following/Friends: `public.get_tikora_discovery_feed(p_feed, p_limit, p_offset)`.
- Engagement: `public.post_likes`, `public.post_bookmarks`, `public.comments`.
- Creator search: `public.search_tikora_creators(p_query, p_limit)`.
- Direct messages: `public.dm_messages`.
- Private uploads/playback: `storage` bucket `tikora-media`.

The discovery RPC and all RLS policies remain the authorization boundary. The client must never bypass RLS by using a service-role key.

## Session security

Session payloads are encrypted with AES/GCM using a non-exportable Android Keystore key. Only ciphertext is persisted in the app's private SharedPreferences. The user must reauthenticate if the session cannot be decrypted or refreshed.

## Media

CameraX owns native camera preview and video recording. The existing private TIKORA media bucket receives uploads with the signed-in user's access token. Media3 owns native video playback and should be extended with lifecycle-aware preloading, adaptive streams, cache and memory limits.

## LiveKit

The existing LiveKit room-token Edge Function is the sole token issuer. LiveKit API keys and secrets stay on the server. Native LIVE/call code must request a short-lived token only after the existing TIKORA backend has authorized the user and room membership. Never mint participant grants in the Android application.

## Release principles

- Keep website and native Android clients as separate user interfaces over the same backend.
- Do not copy or replay Supabase migrations from this repository.
- Avoid local demo accounts, mock wallets, fabricated viewers or fake transactions.
- Keep release signing material out of Git.
- Keep all server and payment secrets out of the APK.
