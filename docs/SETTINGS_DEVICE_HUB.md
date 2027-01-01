# Native Android Settings and Device Hub

The native Jetpack Compose app now has a Settings destination in its bottom navigation. It reuses the existing TIKORA profile identity and uses Android system activities for controls that ordinary apps cannot own.

## Available in this native client

- TIKORA app lock: optional foreground lock using AndroidX BiometricPrompt with strong biometrics and, on Android 11/API 30 or later, the secure device credential fallback. The app locks again when it leaves the foreground. It does not modify the operating-system passcode or biometric enrollment.

- Personal information: opens the existing TIKORA profile editor.
- Search: opens the existing Discover tab.
- Composition: opens the existing native Create tab.
- Accessibility: local font scaling, high-contrast text presentation and larger primary action targets.
- Battery snapshot: reads Android BatteryManager / battery-change values for remaining charge, power state, Android-reported condition, temperature, voltage and instantaneous current where exposed.
- Battery history, detailed usage graphs and manufacturer charging diagnostics: opens Android Settings; the user selects Battery. The Android public API does not expose one universal third-party battery-usage-history screen.

## Android system handoffs

The Settings screen opens supported Android settings activities for:
- Mobile data and data usage.
- Mobile data roaming.
- Network/operator selection.
- SIM and device number information.
- Wi-Fi Calling and carrier provider settings.
- Mobile data network/APN.
- SIM security/PIN screen.
- eSIM profile management.
- Wi-Fi, Bluetooth and tethering.
- Display, sound/headphone and Android accessibility settings.
- Captions/hearing, connected accessories, Android Security, Safety Center/Emergency, Do Not Disturb, location and installed-app management.

These destinations are owned by Android, the manufacturer or the carrier. Some activities may not exist, may open a generic settings screen, or may hide options according to SIM, carrier, device and Android release. Ordinary apps cannot bypass carrier privileges or system permissions. TIKORA does not read/store a SIM PIN, activate mobile roaming, edit protected APNs, provision an eSIM, change the system lock-screen credential or place an emergency call.

## Clearly unavailable in this native app

- Apple iCloud / CloudKit (Apple-only service).
- Native TIKORA Family management is not implemented in this standalone Compose client; the web Settings & Device Hub has the invitation-based Family group workflow.
- Native TIKORA remote locate, ring or lost-device mode is not implemented; the web app offers an opt-in registry and one-time location record, not remote device control.
- Native Legacy Contact management.
- Native Wallet/payment-method and marketplace shipping screens.
- Native file browser.
- Native TIKORA video calling / FaceTime equivalent.

The Settings screen identifies these as unavailable or points users to the existing product workflow. It does not show fake switches.

## Persistence and privacy

Accessibility preferences are kept in Android app-private SharedPreferences on this device. They are not synchronized to the web application or other devices in this release. No new permission is added for these settings. Battery status is read locally and is not uploaded to TIKORA.

## Verification

Pull requests targeting either \`main\` or \`native-android-foundation\` run the existing native Android workflow:
- \` :app:testDebugUnitTest\`
- \` :app:lintDebug\`
- \` :app:assembleDebug\`

CI compile/lint/test is not equivalent to physical-device verification. Test carrier menus, roaming, Wi-Fi Calling, eSIM, SIM PIN, Safety Center and vendor battery properties on representative physical devices and carrier configurations before release.
