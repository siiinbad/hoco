# hoco

Offline Android push-to-talk (PTT) voice intercom and encrypted local chat for nearby groups (1 host + up to 8 peers). Works over **Wi-Fi**, **Direct Hotspot** (Wi-Fi Direct), or **Phone Hotspot** with zero internet or mobile data usage.

## Demo Screens

![hoco UI showcase](output/hoco-preview.png)

| Home | Start a Room | Join a Room | Connected · Talk | Encrypted Chat |
| :---: | :---: | :---: | :---: | :---: |
| ![Home](output/preview-home.png) | ![Start a Room](output/preview-host.png) | ![Join a Room](output/preview-join.png) | ![Connected Talk](output/preview-session.png) | ![Encrypted Chat](output/preview-chat.png) |

---

## For End Users

### Download & Install

- Download the signed APK (`hoco-<version>-release.apk`) and `SHA256SUMS.txt` from [GitHub Releases](https://github.com/siiinbad/hoco/releases).
- **Requirements:** Android 8.0+ (API 26). Custom-named **Direct Hotspot** rooms require Android 10+ (API 29).
- **Verify integrity** before installing (optional but recommended):
  ```bash
  sha256sum -c SHA256SUMS.txt
  ```
- Open the APK on your phone and allow **Install unknown apps** when prompted.

### Quick Start

- **Start a Room:** Pick **Wi-Fi**, **Direct Hotspot**, or **Phone Hotspot**, then choose **Public** (nearby phones join in 1 tap) or **Private** (room code is hidden and each joiner waits for host **Approve / Decline**).
- **Join a Room:** Open **Join** and tap a room under **Nearby Rooms** (auto-discovered over mDNS on the same network), or enter the room code / Direct Hotspot details manually. If auto-discovery is blocked by a router, enter the host's IP under **Advanced**.
- **Talk & Chat:** Hold the talk button to speak (or enable opt-in **Vol− PTT**), toggle **Voice filter** vs **Raw audio**, and switch to **Chat** for local-only encrypted messages. Wired earphones are recommended in loud environments.

### Privacy

hoco is offline-only: zero internet calls, no accounts, no ads, no analytics, no voice recording saved to disk, and chat history stays strictly on your phone. Read the full policy in [PRIVACY.md](PRIVACY.md).

### Known Errors & Limitations

| Error Label | Cause | Fix |
| --- | --- | --- |
| `Wi-Fi required` / `Not connected to Wi-Fi` | Phone isn't connected to Wi-Fi (hoco never uses mobile data) | Connect to the router Wi-Fi or host's hotspot and retry |
| `Nearby scan failed` / `Nearby discovery unavailable` | Android `NsdManager` failed to start or isn't available | Enter the room code (and optional Host IP) manually |
| `Invalid room name` / `Invalid hotspot name` / `Invalid password` / `Invalid hotspot details` / `Invalid Host IP` | Input exceeds length/character limits or isn't valid IPv4 | Fix the highlighted field (names ≤ 32 B / 22 B for Direct Hotspot, passwords 8–63 ASCII chars) |
| `Couldn't start Direct Hotspot` | Wi-Fi off, Wi-Fi Direct busy/unsupported, or OS blocked tethering | Retry or switch to **Phone Hotspot** |
| `Couldn't reach host` | Wrong room code, different Wi-Fi, or AP Client Isolation | Confirm same Wi-Fi/hotspot, check the code, or enter **Host IP** under **Advanced** |
| `Request declined` | Host declined your join request (or room is full at 8 remote peers) | Ask the host before tapping **Request again** |
| `Approval timed out` | Host didn't approve or decline within 60 seconds | Ask the host to check their screen and tap **Request again** |
| `Connection lost` | Host closed the room, turned off the hotspot, or dropped out of range | Rejoin once the room is back online |
| `Audio error` | Microphone/speaker unavailable or interrupted by another app | Close other mic apps and rejoin the room |
| `Background service blocked` | OS prevented starting the foreground voice service | Open the app in foreground and retry |

Additional limitations:
- Requires Android 8.0+ (API 26); custom-named Direct Hotspot rooms require Android 10+ (API 29).
- Public Wi-Fi networks with AP Client Isolation enabled block peer-to-peer UDP and mDNS discovery; use **Direct Hotspot** or **Phone Hotspot** on those networks.
- On **Phone Hotspot**, Android's `NsdManager` only advertises the room over mDNS if Mobile Hotspot is turned on *before* starting the room; manual **Room Code** joining always works regardless of order.
- 48 kHz lossless PCM + FEC uses ~1 Mbps per active speaker per recipient; in 6–9 phone rooms on crowded 2.4 GHz Wi-Fi, keep phones reasonably close to the host.

---

## For Developers

### Features & Protocol

- **Room modes:** **Wi-Fi**, **Direct Hotspot** (Wi-Fi Direct / `LocalOnlyHotspot`), and **Phone Hotspot** with **Nearby Rooms** mDNS discovery (`NsdManager`, `_hoco._udp.`).
- **Access control:** **Public** (1-tap join; code advertised locally) and **Private** (code never advertised; `JOIN_PENDING` / `JOIN_DECLINED` host approval flow locking unapproved peers out of audio and chat).
- **48 kHz lossless PCM voice** (`10 ms` frames) with optional built-in voice DSP filter (high-pass, vocal presence shelf, noise gate, soft limiter) or bit-exact raw mode.
- **1-for-4 XOR Forward Error Correction (FEC)** + 80 ms jitter buffer for bit-exact recovery of single dropped UDP audio packets.
- **Encrypted group transport (wire protocol v3):**
  - AES-256-GCM authenticated encryption on every control, audio, FEC, and chat packet.
  - PBKDF2-HMAC-SHA256 key derivation (`100,000` iterations).
  - 10-character unambiguous room codes (`xxxxx-xxxxx`, ~49.5 bits entropy) for Wi-Fi and Phone Hotspot rooms.
  - WPA2 passphrase + SSID key derivation for Direct Hotspot rooms, bound to the `p2p-*` Wi-Fi Direct interface when available.
  - 256-packet sliding anti-replay window per peer and automatic salt rotation on client reconnect.
- **Local-only chat history** stored in app-private storage (`android:allowBackup="false"`), with reliable UDP retransmission and delivery failure indicators.
- **Background screen-off operation** via foreground service (`microphone|connectedDevice`), `PARTIAL_WAKE_LOCK`, and low-latency `WifiLock`.
- **Hardened UI:** `FLAG_SECURE` blocks screenshots/screen recording and `filterTouchesWhenObscured` guards against tapjacking overlays; opt-in hardware `Vol− PTT` defaults to off.

### Architecture

| Package | Responsibility |
| --- | --- |
| `com.hoco.intercom.security` | `HocoCrypto`, `SessionCipher` (AES-256-GCM), `ReplayWindow` (256-packet sliding window) |
| `com.hoco.intercom.protocol` | `HocoPacket` wire codec, `JitterBuffer`, `XorFecEncoder` / `XorFecDecoder` |
| `com.hoco.intercom.net` | `UdpIntercomTransport` (hub-and-spoke multi-peer UDP relay), `LanRoomDiscovery` (mDNS room discovery), `HotspotController` (Wi-Fi Direct / `LocalOnlyHotspot` / `WifiNetworkSpecifier`) |
| `com.hoco.intercom.audio` | `AudioEngine` (48 kHz capture/playback, `AudioFocus`, Bluetooth SCO/BLE/wired routing, preemption recovery), `BasicVoiceFilter` |
| `com.hoco.intercom.service` | `IntercomService` (foreground service + screen-off locks), `IntercomSessionController` (process-local state machine) |
| `com.hoco.intercom.data` | `LocalStore` (escaped line-delimited message store + preferences) |
| `com.hoco.intercom.ui` | Jetpack Compose UI split across `HocoScreen`, `SetupScreens`, `SessionScreen`, and `HocoUiCommon` |

### Permissions

- `RECORD_AUDIO` / `MODIFY_AUDIO_SETTINGS` — microphone capture and voice communication routing.
- `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE` — local UDP sockets, Wi-Fi network binding, and mDNS discovery (zero outbound internet calls; `usesCleartextTraffic="false"`).
- `NEARBY_WIFI_DEVICES` (Android 13+, `neverForLocation`) / `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION` (Android 8–12, `maxSdkVersion="32"`) — creating Wi-Fi Direct / local-only hotspots (fine location required on Android 8–12).
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `WAKE_LOCK`, `POST_NOTIFICATIONS` — keeping active rooms alive with the screen off.

### Building, Testing & Linting

Requirements:
- JDK 17+
- Android SDK (set `ANDROID_HOME` or `sdk.dir` in `local.properties`)

```bash
# Run JVM unit tests
./gradlew test

# Run Android Lint
./gradlew lint

# Build debug APK
./gradlew assembleDebug

# Build minified release APK (unsigned until signed per RELEASE.md)
./gradlew assembleRelease
```

Built APKs are written under `app/build/outputs/apk/` (and packaged locally into gitignored `dist/apks/` when releasing). See [RELEASE.md](RELEASE.md) for keystore signing, real-device QA, and publishing releases.

### Contributing & Security

Keep changes aligned with hoco's core invariants:
- Zero outbound internet calls (`usesCleartextTraffic="false"`), no accounts, no analytics/tracking SDKs.
- Local-only data (`android:allowBackup="false"`, `android:fullBackupContent="false"`), no disk recording of voice audio, and `FLAG_SECURE` enabled on app screens.
- Run `./gradlew test lint` before opening a pull request.
- Report bugs or security issues via [GitHub Issues](https://github.com/siiinbad/hoco/issues).

### License & Privacy

- Licensed under the [MIT License](LICENSE).
- Privacy Policy: [PRIVACY.md](PRIVACY.md).
