# Privacy Policy — hoco

**Last updated:** December 2026 (v0.2.0)

**hoco** is an offline-only Android push-to-talk (PTT) intercom and local chat app. It makes **zero internet calls**, connects to **no remote servers**, requires **no account**, and includes **no analytics, crash reporting, tracking SDKs, or ads**. Cleartext network traffic is disabled at the manifest level (`usesCleartextTraffic="false"`).

## 1. Data Stored Locally on Your Device

All persisted app data stays strictly in Android's app-private storage (`filesDir` and `SharedPreferences`), with backups disabled (`android:allowBackup="false"`, `android:fullBackupContent="false"`):

- **Display name** — optional name shown to others in your room (defaults to your device model name if you don't set one).
- **Volume-Down PTT setting** — your preference for the opt-in hardware `Vol− PTT` toggle (off by default).
- **Saved chat messages** — text messages exchanged in rooms you join or host, stored locally in a capped line-delimited file.
- **Voice audio is never recorded or saved to disk** — audio is only captured and streamed live in memory while you transmit.

## 2. Data Sent Over Your Local Network (Wi-Fi / Hotspot)

hoco communicates only with nearby devices on the same Wi-Fi network, Direct Hotspot, or Phone Hotspot:

- **Nearby Rooms discovery (mDNS / `_hoco._udp.`):** While hosting, hoco advertises the room name, host display name, local IP/port, and `Public`/`Private` status on your local network so nearby phones can find the room.
  - **Public rooms** include the room code in the local advertisement to enable 1-tap joining.
  - **Private rooms never** broadcast their room code.
- **Encrypted room traffic:** Voice frames, chat messages, display names, and join requests travel only between devices in the room (relayed by the host). Every packet is encrypted with **AES-256-GCM** using keys derived via **PBKDF2-HMAC-SHA256** (`100,000` iterations) from the room code or Direct Hotspot credentials. In Private rooms, joiners must be approved by the host before they can transmit audio or chat.

No data ever leaves your local network to external servers or third parties.

## 3. Permissions Explained

- **`RECORD_AUDIO` / `MODIFY_AUDIO_SETTINGS`** — live push-to-talk voice capture and audio routing (wired earphones, Bluetooth, or phone speaker).
- **`NEARBY_WIFI_DEVICES` (`neverForLocation`, Android 13+)** and **`ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION` (`maxSdkVersion="32"`, Android 8–12)** — required by Android solely to create or join local Wi-Fi Direct / local-only hotspots (`startLocalOnlyHotspot` / Wi-Fi Direct). **hoco never accesses, stores, or shares your GPS or geographic location.**
- **`INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`** — local LAN/hotspot UDP sockets and mDNS room discovery only.
- **`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`** — keeps active rooms alive when your screen is off and displays the ongoing active-room notification.
- **Screen protection (`FLAG_SECURE`)** — blocks screenshots and screen recording on app screens to protect room codes, passwords, and chats.

## 4. Your Controls & Data Deletion

- **Clear a room's chat:** Open **Saved Messages** and tap **Clear** for that room.
- **Clear all app data:** Use Android Settings → Apps → **hoco** → Storage → **Clear storage**, or uninstall the app.

Because hoco has no servers or accounts, nothing is retained externally once deleted from your device.

## 5. Contact & Issues

If you have privacy or security questions, or want to report a vulnerability, open an issue at:
https://github.com/siiinbad/hoco/issues
