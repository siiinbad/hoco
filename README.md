# hoco

Offline Android push-to-talk (PTT) voice intercom and encrypted local chat for nearby groups (1 host + up to 8 peers). Works over shared Wi-Fi, a Wi-Fi Direct private hotspot, or a phone's built-in mobile hotspot with zero internet or mobile data usage.

## Demo Screens

![hoco UI showcase](output/hoco-preview.png)

| Home | Start a Room | Join a Room | Connected · Talk | Encrypted Chat |
| :---: | :---: | :---: | :---: | :---: |
| ![Home](output/preview-home.png) | ![Start a Room](output/preview-host.png) | ![Join a Room](output/preview-join.png) | ![Connected Talk](output/preview-session.png) | ![Encrypted Chat](output/preview-chat.png) |

## Features

- **48 kHz lossless PCM voice** (`10 ms` frames) with optional built-in voice DSP filter (high-pass, vocal presence shelf, noise gate, soft limiter) or bit-exact raw mode.
- **1-for-4 XOR Forward Error Correction (FEC)** + 80 ms jitter buffer for bit-exact recovery of single dropped UDP audio packets.
- **Encrypted group transport (wire protocol v3):**
  - AES-256-GCM authenticated encryption on every control, audio, FEC, and chat packet.
  - PBKDF2-HMAC-SHA256 key derivation (`100,000` iterations).
  - 10-character unambiguous room codes (`xxxxx-xxxxx`, ~49.5 bits entropy) for Shared Wi-Fi and Manual Hotspot rooms.
  - WPA2 passphrase + SSID key derivation for Private Hotspot rooms, bound to the `p2p-*` Wi-Fi Direct interface when available.
  - 256-packet sliding anti-replay window per peer and automatic salt rotation on client reconnect.
- **Local-only chat history** stored in app-private storage (`android:allowBackup="false"`), with reliable UDP retransmission and delivery failure indicators.
- **Background screen-off operation** via foreground service (`microphone|connectedDevice`), `PARTIAL_WAKE_LOCK`, and low-latency `WifiLock`.
- **Opt-in hardware Volume-Down PTT** (off by default so Volume Down still adjusts call volume normally).

## Architecture

| Package | Responsibility |
| --- | --- |
| `com.hoco.intercom.security` | `HocoCrypto`, `SessionCipher` (AES-256-GCM), `ReplayWindow` (256-packet sliding window) |
| `com.hoco.intercom.protocol` | `HocoPacket` wire codec, `JitterBuffer`, `XorFecEncoder` / `XorFecDecoder` |
| `com.hoco.intercom.net` | `UdpIntercomTransport` (hub-and-spoke multi-peer UDP relay + LAN discovery), `HotspotController` (Wi-Fi Direct / LocalOnlyHotspot / `WifiNetworkSpecifier`) |
| `com.hoco.intercom.audio` | `AudioEngine` (48 kHz capture/playback, `AudioFocus`, Bluetooth SCO/BLE/wired routing, preemption recovery), `BasicVoiceFilter` |
| `com.hoco.intercom.service` | `IntercomService` (foreground service + screen-off locks), `IntercomSessionController` (process-local state machine) |
| `com.hoco.intercom.data` | `LocalStore` (escaped line-delimited message store + preferences) |
| `com.hoco.intercom.ui` | Jetpack Compose UI split across `HocoScreen`, `SetupScreens`, `SessionScreen`, and `HocoUiCommon` |

## Permissions

- `RECORD_AUDIO` / `MODIFY_AUDIO_SETTINGS` — microphone capture and voice communication routing.
- `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` — local UDP sockets, Wi-Fi network binding, and LAN discovery (zero outbound internet calls; `usesCleartextTraffic="false"`).
- `NEARBY_WIFI_DEVICES` (Android 13+, `neverForLocation`) / `ACCESS_FINE_LOCATION` (Android 8–12) — creating Wi-Fi Direct / local-only hotspots.
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `WAKE_LOCK`, `POST_NOTIFICATIONS` — keeping active rooms alive with the screen off.

## Building & Testing

Requirements:
- JDK 17+
- Android SDK (set `ANDROID_HOME` or `sdk.dir` in `local.properties`)

```bash
# Run JVM unit tests
./gradlew test

# Build debug APK
./gradlew assembleDebug

# Build minified release APK (configure signing in app/build.gradle.kts before distribution)
./gradlew assembleRelease
```

Built APKs are written under `app/build/outputs/apk/` (and packaged locally into gitignored `dist/apks/` when releasing).

## Known Limitations

- Requires Android 8.0+ (API 26); custom-named Wi-Fi Direct rooms require Android 10+ (API 29).
- Public Wi-Fi networks with AP Client Isolation enabled block peer-to-peer UDP traffic; use **Private Hotspot** or **Use phone's own hotspot** on those networks.
- 48 kHz lossless PCM + FEC uses ~1 Mbps per active speaker per recipient; in 6–9 phone rooms on crowded 2.4 GHz Wi-Fi, keep phones reasonably close to the host.
