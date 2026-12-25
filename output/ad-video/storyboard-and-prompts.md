# hoco — 30-Second 4:3 Van Ad Storyboard & Prompt Sheet

Every AI video prompt starts with the exact consistency prefix below. If your AI video tool doesn't support `4:3`, generate in `16:9`, keep both people centered, and crop to `1440×1080`. To keep faces/clothes consistent, generate `00-reference-pair.png` first and pass it as the starting frame / character reference for Shots 1–4.

**Shared Prefix**
> `Realistic, 4:3, inside a moving passenger van, daylight. A woman in a yellow shirt and a man in a navy shirt, both in their 20s, seated side by side in the back. No on-screen text or logos.`

---

## Shot Breakdown

| Shot | Time | AI Video Prompt | Editor Overlay / Graphics | Sound |
|---|---|---|---|---|
| **0 (Ref)** | — | *(Prefix)* + `"Natural candid documentary photography, warm daylight through van windows showing motion-blurred road outside. Both facing slightly toward camera with neutral relaxed expressions. No on-screen text or logos."` | Reference frame only | — |
| **1** | **0–6 s** | *(Prefix)* + `"The van shakes from the engine. She shouts into his ear and he frowns, unable to hear."` | `overlay-caption-shot1.png` (`"Too loud to talk?"`) | Loud engine + cabin rumble (`engine-loop.wav`) |
| **2** | **6–12 s** | *(Prefix)* + `"Close-up as each plugs wired earphones into their phone and puts them on."` | *(clean)* | Engine continues |
| **3** | **12–18 s** | *(Prefix)* + `"Close-up of two hands holding phones, screens turned away from the camera."` | `overlay-step1-host.png` (`12.5–14.2 s`) → `overlay-step2-wifi.png` (`14.2–16.0 s`) → `overlay-step3-join.png` (`16.0–18.0 s`) | Engine continues |
| **4** | **18–25 s** | *(Prefix)* + `"She holds her phone and speaks calmly. He hears her, smiles and nods."` | `overlay-shot4-dramatization.png` (`"Dramatization"` badge throughout) + `overlay-shot4-line1.png` (`18.8–21.8 s`, `"Snack at the next stop?"`) + `overlay-shot4-line2.png` (`22.0–24.8 s`, `"Yes, please!"`) | Engine smoothly ducked (`-16 dB`); AI voice dialogue (`dialogue-voice.wav`) |
| **5** | **25–30 s** | *(Use rendered PNG directly)* `05-shot5-endcard.png` | `"hoco. Made for loud rides. Free on Android. No mobile data."` + official logo | Engine fades out smoothly |

---

## Ready-to-Use Audio Stems in This Folder
- `engine-loop.wav` — 30 s original procedural diesel van engine + road rumble (free to use, zero copyright), pre-ducked at `17.5–18.6 s` and faded at `25–29.5 s`.
- `dialogue-voice.wav` — 30 s AI voice stem (`"Snack at the next stop?"` at `19.0 s`, `"Yes, please!"` at `22.1 s`, generated locally via `flite`). Swap with ElevenLabs / PlayHT / natural voices anytime in your editor.
- `audio-mix.wav` — pre-mixed 48 kHz stereo soundtrack ready to drop under any video cut.

## Honesty Checklist
- Keeps **`"Dramatization"`** visibly on screen throughout Shot 4 (`18–25 s`).
- Avoids unverified claims like *"crystal clear"* or *"noise-free"* until real in-vehicle testing is done.
