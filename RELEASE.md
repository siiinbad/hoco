# hoco Release Guide & Checklist

Step-by-step runbook to test, sign, package, and publish the next release of **hoco**.

Current repo baseline: `versionCode = 2`, `versionName = "0.2.0"` in `app/build.gradle.kts` (`minSdk = 26`, `targetSdk = 35`).

---

## 1. Version Bump & Build / Lint Verification

- [ ] **Bump version** (if `0.1.0` was already shared) in `app/build.gradle.kts`:
  ```kotlin
  versionCode = 2
  versionName = "0.2.0"
  ```
- [ ] **Run full tests, minified release build, and Android Lint:**
  ```bash
  ./gradlew test assembleRelease lint --console=plain
  ```
- [ ] **Verify results:**
  - All JVM unit tests pass (currently **54/54** across 10 suites).
  - Inspect `app/build/reports/lint-results-debug.html` and fix any **Error**-level findings (especially permission, exported component, or foreground-service warnings).
  - Confirm `app/build/outputs/apk/release/app-release-unsigned.apk` is generated cleanly with no R8 errors.
- [ ] **If R8 strips anything at runtime** (watch for `rememberSaveable` on `RoomNetworkMode` / `RoomAccess` enums or `NsdManager` callbacks), add targeted `-keep` rules to `app/proguard-rules.pro` and rebuild.

---

## 2. Release Keystore & Signing

Android refuses to install unsigned APKs. **Never commit `.jks`/`.keystore` files or passwords to git.**

- [ ] **Generate a release keystore once** (store **outside** the repo and back it up safely — losing it prevents future in-place app updates):
  ```bash
  keytool -genkeypair -v \
    -keystore ~/.android/hoco-release.jks \
    -alias hoco \
    -keyalg RSA -keysize 4096 \
    -validity 10000
  ```

### Option A — Sign after building with `apksigner` (simplest)
- [ ] Sign the unsigned APK and verify the certificate:
  ```bash
  APKSIGNER="$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -n 1)"

  "$APKSIGNER" sign \
    --ks ~/.android/hoco-release.jks \
    --ks-key-alias hoco \
    --out dist/apks/hoco-0.2.0-release.apk \
    app/build/outputs/apk/release/app-release-unsigned.apk

  "$APKSIGNER" verify --print-certs dist/apks/hoco-0.2.0-release.apk
  ```

### Option B — Configure local signing in Gradle
- [ ] Add untracked credentials to `local.properties` (already gitignored):
  ```properties
  RELEASE_STORE_FILE=/home/<user>/.android/hoco-release.jks
  RELEASE_STORE_PASSWORD=...
  RELEASE_KEY_ALIAS=hoco
  RELEASE_KEY_PASSWORD=...
  ```
- [ ] Reference them conditionally in `app/build.gradle.kts` (`signingConfigs.create("release")`) using `providers` / `Properties`, run `./gradlew assembleRelease`, and still verify with `apksigner verify --print-certs`.

---

## 3. Real-Device QA (2+ Physical Android Phones)

Always test the **signed, R8-minified release APK** — not just debug.

- [ ] **Install on each test phone:**
  ```bash
  adb install -r dist/apks/hoco-0.2.0-release.apk
  ```
  *(If upgrading from a debug build signed with a different key, uninstall the debug app first: `adb uninstall com.hoco.intercom`.)*

### A. Wi-Fi Room (Public & Private)
- [ ] **Public room:** Host starts **Wi-Fi → Public** → joiner opens **Join → Room Code**, sees the room under **Nearby Rooms** with a `Public` badge, taps it, and joins in 1 tap.
- [ ] **Private room:** Host starts **Wi-Fi → Private** → joiner sees it under **Nearby Rooms** (`Private` badge, **no code shown**), taps it (`Host IP` auto-fills), enters the room code:
  - Joiner sees **`Waiting for host approval`**.
  - Unapproved joiner cannot speak, trigger PTT, or send chat.
  - Host sees **`JOIN REQUEST`** card on both **Talk** and **Chat** tabs (scrolls cleanly with 3+ simultaneous requests).
  - Test **Decline** → joiner sees **`Request declined`** + **`Request again`** button.
  - Test **Approve** → both connect, audio & chat work immediately.
  - Test **Host leaves while joiner is waiting** → joiner exits waiting immediately (no 60s hang).
- [ ] **Deselect Private room:** Tapping a selected Private room (or **Clear**) clears the `Host IP` override.
- [ ] **Wi-Fi Settings round-trip:** From **Join → Room Code**, switch to Android Wi-Fi Settings and back → **Nearby Rooms** automatically resumes scanning.

### B. Direct Hotspot & Phone Hotspot
- [ ] **Direct Hotspot:** Start with **Hotspot → Direct Hotspot** (Private & Public) → join via **Join → Direct Hotspot**; also test joining the SSID manually in Wi-Fi Settings and tapping **Connect directly**.
- [ ] **Phone Hotspot:** Turn on Android Mobile Hotspot **first** → start **Hotspot → Phone Hotspot** → join via **Join → Room Code** (test both auto-find and **Advanced · Manual host IP**).

### C. Audio, Controls & Screen-Off Survival
- [ ] Test **wired earphones**, **Bluetooth**, and **phone speaker**.
- [ ] Toggle **Voice filter** vs **Raw audio** and confirm clarity/no clipping.
- [ ] Test opt-in **`Vol− PTT`**: Volume Down adjusts call volume normally when OFF, transmits when ON.
- [ ] Lock both screens for **5+ minutes** during an active room → verify audio still wakes/plays and foreground notification stays visible.
- [ ] Walk out of range / toggle Wi-Fi briefly and return → verify disconnect beep + auto-reconnect.

### D. UI, Persistence & Security
- [ ] Open keyboard on **Start a Room**, **Join a Room**, and **Chat** on a smaller phone screen → no clipped buttons or overlapping fields.
- [ ] Check **Saved Messages** persists across app restart and **Clear** deletes only that room.
- [ ] Confirm screenshots/screen recording are blocked on sensitive room screens (`FLAG_SECURE`).
- [ ] Deny then grant **Microphone** and **Nearby Wi-Fi** permissions → verify clear permission hints and clean recovery.

---

## 4. Packaging & Checksums

- [ ] Copy the final signed APK (and optional debug APK) into `dist/apks/` (gitignored, uploaded only to GitHub Releases) and generate checksums:
  ```bash
  mkdir -p dist/apks
  cd dist/apks
  sha256sum hoco-0.2.0-release.apk > SHA256SUMS.txt
  cat SHA256SUMS.txt
  ```
- [ ] Remove stale `0.1.0` unsigned APKs from `dist/apks/` so only the signed release is shipped.

---

## 5. Git Commit, Tag & GitHub Release

- [ ] Review all changed and untracked files:
  ```bash
  git status
  git diff --stat
  ```
- [ ] Stage, commit, tag on `prod`, and fast-forward `main` so the public default branch shows v0.2.0:
  ```bash
  git add README.md RELEASE.md LICENSE PRIVACY.md app/ assets/ output/
  git commit -m "Release v0.2.0: UI redesign, LAN discovery, Private/Public approval"
  git tag -a v0.2.0 -m "Release v0.2.0"

  git checkout main
  git merge --ff-only prod
  git push origin main prod --follow-tags
  git checkout prod
  ```
- [ ] Publish the release **only on GitHub Releases** (via CLI or web UI), attaching the signed APK and `SHA256SUMS.txt`:
  ```bash
  gh release create v0.2.0 \
    dist/apks/hoco-0.2.0-release.apk \
    dist/apks/SHA256SUMS.txt \
    --title "hoco v0.2.0" \
    --notes-file dist/apks/RELEASE_NOTES.md
  ```
  *(If `gh` CLI is not installed, open `https://github.com/siiinbad/hoco/releases/new`, choose tag `v0.2.0`, paste `dist/apks/RELEASE_NOTES.md`, and attach `dist/apks/hoco-0.2.0-release.apk` and `dist/apks/SHA256SUMS.txt`.)*
- [ ] Include in release notes:
  - Highlights: cleaner geometric UI, **Wi-Fi / Direct Hotspot / Phone Hotspot** categorization, **Nearby Rooms** mDNS discovery, **Private / Public** room access with host join approval, and explicit error labels.
  - Requirements & known limitations (copy from **Known Errors & Limitations** in `README.md`): Android 8.0+ (Direct Hotspot custom naming requires Android 10+), AP Client Isolation on public Wi-Fi, Phone Hotspot mDNS timing, and APK SHA-256 verification.
