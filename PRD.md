# StikSound for Android — Product Requirements & Technical Design Document (PRD)

- **Document Version:** `1.0`
- **Target App Version:** `2.0.0` (Feature-parity with [StikSound v2.0.0](file:///home/snowz/Projects/StikSound/README.en.md))
- **Target Output Folder:** `/home/snowz/Projects/stikSound apk`
- **Package / Application ID:** `app.stiksound.android` *(aligned with desktop `app.stiksound.desktop`)*
- **Supported Android Range:** `minSdk = 26` (Android 8.0) · `targetSdk = 35` (Android 15) · `compileSdk = 35`
- **License:** Dual-licensed `MIT OR Apache-2.0`
- **Author Perspective:** Senior Android Engineer & Product Designer

---

## 1. Executive Summary & Product Vision

**StikSound for Android** brings the complete, 100% local **StikSound v2.0.0** sticker-and-sound studio to Android phones and tablets as a fast, dark-first native APK. It empowers users to pair square images, transparent PNGs, animated GIFs, short video clips, or live camera captures with trimmed 5s or 10s audio (local files, microphone takes, or MyInstants clips) and export WhatsApp-ready artifacts—**without user accounts, cloud uploads, or tracking**.

### Why a Native Android App Matters Beyond the Web PWA
While StikSound's Web PWA runs in mobile Chrome, Android unlocks critical native capabilities that the Web and Desktop versions cannot achieve alone:
1. **Direct Native WhatsApp Sticker Pack Installation (`ContentProvider` API):** On Android, WhatsApp and WhatsApp Business expose an official local `ContentProvider` + `ENABLE_STICKER_PACK` intent that lets StikSound install **static WebP (`<= 100 KiB`)** and **silent animated WebP (`<= 500 KiB`)** sticker packs directly into the user's WhatsApp sticker tray—something impossible on Web, Desktop, or iOS.
2. **Seamless WhatsApp Beta MP4 Sound-Sticker Workflow:** Writing `512×512` H.264/AAC MP4 exports directly to `MediaStore.Video` (`Movies/StikSound/`) plus invoking Android's `ACTION_SEND` share sheet streamlines the Android WhatsApp Beta *Stickers → Create → pick MP4 from gallery* flow.
3. **System Share Target (`ACTION_SEND`):** Users can share images, GIFs, videos, audio files, or MyInstants/social URLs straight from Gallery, Chrome, Files, Instagram, or TikTok into StikSound.
4. **Hardware-Accelerated Media & Native Mic/Camera:** Replacing browser `MediaRecorder`/`AudioContext` real-time constraints with **Jetpack Media3 (`Transformer` + `ExoPlayer`)**, **CameraX**, **`AudioRecord` (48 kHz mono PCM)**, and **Rust (`image-engine` / `audio-engine` / `project-store` via UniFFI)** delivers faster exports, lower battery drain, zero CORS limits on MyInstants, and full offline reliability.

---

## 2. Target Users & Jobs-to-be-Done

| Persona | Primary Goal | Key StikSound Flow |
| --- | --- | --- |
| **Chat & Meme Creator** | Turn a reaction photo/GIF + a viral sound effect into a funny 5s/10s clip for WhatsApp/Telegram chats. | Pick PNG/GIF → paste MyInstants URL or search sound → auto-trim `5s` or `10s` → Share / Save MP4. |
| **WhatsApp Sticker Pack Collector** | Assemble themed packs of cropped static or animated WebP stickers from clips, GIFs, and photos. | Crop/zoom clips or GIFs (`1:1`, `512×512`) → export Static/Animated WebP → bundle 3–30 stickers → Tap **Add to WhatsApp**. |
| **Voice-Memo / Camera Creator** | Record a quick face reaction or voice punchline on the spot. | Tap Camera (`Photo` or `Video`) → optionally replace/offset audio with Mic (`30s` take trimmed to `5s`/`10s`) → Export. |
| **Cross-Device StikSound User** | Open and continue editing `.stiksound.zip` projects created on StikSound Desktop, Web, or CLI. | Open `.stiksound.zip` from Files/Share → tweak crop, trim, or matte → Re-export or save `.stiksound.zip`. |

---

## 3. Platform Capabilities & Parity Matrix

| Capability | StikSound Web PWA | StikSound Desktop 2.0 | **StikSound Android APK (This PRD)** |
| --- | --- | --- | --- |
| Local processing (no media server) | Yes | Yes | **Yes (100% on-device)** |
| PNG (alpha), JPG, WebP still, GIF | Yes | Yes | **Yes** (via Rust `image-engine` / `ImageDecoder`) |
| Local video (`mp4`, `mov`, `m4v`, `webm`) | Classic web engine only | FFmpeg ephemeral job | **Yes** (`Media3 ExoPlayer + Transformer` ephemeral job) |
| Camera photo & video | Browser `getUserMedia` | WebView `getUserMedia` | **Yes** (Native `CameraX` + front/back flip + mic toggle) |
| Microphone recording (`<= 30 s` → trim `5s\|10s`) | Browser `MediaRecorder` | WebView `MediaRecorder` | **Yes** (Native `AudioRecord` 48 kHz mono WAV + live RMS) |
| MyInstants URL paste & keyword search | No (CORS blocked) | URL paste | **Yes** (URL paste + in-app search via DNS-pinned HTTP) |
| Public Instagram / TikTok links | No | Opt-in `yt-dlp` + IG photo | **Flavor-split / Share-first** *(see Section 4.8 & ADR)* |
| `1:1` crop pan + `1.0×–4.0×` zoom + frame step | Crop pan only (Classic) | Full 2.0 Video Editor | **Yes** (Touch pan + pinch/slider zoom + `-1f`/`+1f` step) |
| Audio modes (`Original`, `Replace` + offset, `Mute`) | No | Yes | **Yes** |
| MP4 (`video-mp4`) + solid matte | Yes | Yes | **Yes** (`Media3` H.264/AAC hardware-accelerated) |
| Transparent WebM (`video-webm-alpha`) | No | Yes | **Conditional** (VP9 alpha when device/software codec supports) |
| Static WebP (`512×512`, `<= 100 KiB`) | Yes | Yes | **Yes** (Rust `image-engine`) |
| Animated WebP (`512×512`, `<= 500 KiB`, silent) | No | Yes | **Yes** (Rust `image-engine` + `libwebp` adaptive ladder) |
| **Native WhatsApp Sticker Pack install** | No | No | **Yes (Android-exclusive `ContentProvider` API)** |
| `.stiksound.zip` (`1.0`/`2.0`) & `sound-bundle` | Yes | Yes | **Yes** (Rust `project-store` + Ogg/Opus 48 kHz mono) |
| Opt-in Local Library + Collections | IndexedDB | On-disk `library/` | **Yes** (Room SQLite + `filesDir/library/`, SHA-256 dedup) |
| 9 UI Languages (`ES, EN, PT, FR, DE, IT, RU, ZH, AR`) | Yes | Yes | **Yes** (+ full Android RTL support for `AR`) |
| System Share (`ACTION_SEND` send & receive) | Send only (Web Share) | Clipboard + Downloads | **Yes** (Both incoming Share Target & outgoing Share Sheet) |

---

## 4. Functional Requirements

### FR-01: Visual Sticker & Video Import
- **Accepted Inputs:**
  - **Images:** `PNG` (preserving alpha), `JPEG`, `WebP` (static or animated), `GIF` (animated or static).
  - **Videos:** `MP4`, `MOV`, `M4V`, `WebM`.
  - **Projects:** `.stiksound.zip` (`schema_version` `"1.0"` or `"2.0"`).
- **Android Entry Paths:**
  1. Tap empty stage → launches **Android Photo Picker** (`PickVisualMedia` for images/GIFs/videos, avoiding broad `READ_MEDIA_*` permissions) with fallback option to browse `ACTION_OPEN_DOCUMENT` (for `.stiksound.zip` and audio files).
  2. Receive Android `Intent.ACTION_SEND` (single image, video, audio, zip, or `text/plain` URL).
  3. Pick an existing asset from the **Local Library**.
- **Magic-Byte Validation (Never Trust File Extensions):**
  - Sniff container signatures (`PNG`, `JPEG`, `WebP`, `GIF87a/89a`, `MP4/MOV` `ftyp` excluding `M4A /M4B /M4P `, `WebM` EBML `1A 45 DF A3`) before decoding.
  - Pre-check PNG `IHDR` / GIF logical screen / JPEG `SOF` bounds before full RGBA allocation to block decompression bombs (`<= 20 MB` image, `<= 8000 px`, `<= 40 MP`, `<= 300` GIF frames, `<= 256 MiB` decoded GIF budget; `<= 100 MB`, `<= 180,000 ms`, `<= 4096 px` long edge for video).
  - Normalize display rotation (`90°`/`180°`/`270°` EXIF / MP4 matrix) into `displayWidth × displayHeight`.

### FR-02: `1:1` Interactive Framing, Zoom & Matte Compositing
- **Square Crop Geometry:** Mirror `computeSquareCrop(srcW, srcH, cropX, cropY, cropZoom, forceExact512)` from `@stiksound/core`:
  - Normalized `cropX`, `cropY` in `[0.0, 1.0]` (`0.5, 0.5` centered by default).
  - `cropZoom` in `[1.0, 4.0]` (even-aligned `cropSide`; output capped at `512 px` with even dimensions, or exact `512×512` for WebP stickers and 2.0 video exports).
- **Touch Controls:**
  - Single-finger drag inside the `1:1` stage pans `cropX`/`cropY` (with rule-of-thirds overlay grid visible during drag).
  - Two-finger pinch gestures update `cropZoom` smoothly between `1.0×` and `4.0×` (also controllable via zoom slider + quick `Center` and `Reset` chips).
  - Tap on stage toggles audio/video preview playback.
- **Transparency & Matte Selector (Classic Mode & MP4 Export):**
  - Chips: **Transparent** (checkerboard stage; active for `video-webm-alpha`, `standard-webp`, `animated-webp`, `sound-bundle`), **White** (`#FFFFFF`), **Black** (`#000000`), and **Custom Color** (`#RRGGBB` hex picker dialog).
  - Switching a matte color when outputting MP4 updates the live stage backdrop behind transparent PNG/GIF/WebP stickers.

### FR-03: Audio Import, MyInstants Integration & Microphone Capture
- **Local Audio Files (`<= 25 MB`, `100 ms – 180,000 ms`):**
  - Formats: `MP3`, `WAV`, `OGG`, `M4A`, `AAC` (sniffed accurately—checking ADTS AAC *before* MP3 sync mask!).
  - Decoded to mono `f32` via Rust `symphonia` (`audio-engine`) + `MediaExtractor` fallback, generating **1024-bucket min/max waveform peaks**.
- **MyInstants Search & Direct URL Paste:**
  - Users can paste a `https://myinstants.com/...` / `https://www.myinstants.com/...` instant or direct `/media/sounds/` URL, or tap a search icon inside the audio dock to search MyInstants keywords directly in-app (`limit 1..20`, using the active app locale).
  - All outbound requests enforce HTTPS, port `443`, no userinfo, `<= 2` manual redirects, `20 s` timeout, streaming `2 MiB` HTML / `25 MiB` audio caps, and DNS-pinned private IP rejection.
- **Microphone Recording:**
  - Uses native Android `AudioRecord` (48 kHz, mono, PCM16) written directly to WAV in app cache, requesting `RECORD_AUDIO` runtime permission just-in-time with clear rationale UI.
  - Displays live elapsed timer + live RMS amplitude meter; **auto-stops at `30,000 ms`** (`LIMITS.MAX_RECORDING_MS`) and opens immediately into the `5s | 10s` trim bar.

### FR-04: Audio & Video Timeline Trimming
- **Export Window Toggle:** Segmented toggle **`5s | 10s`** (default `10s`).
- **Classic Audio Trim Bar:**
  - Downsampled 48-bar waveform visualization with highlighted draggable selection window + precision range scrubber.
  - Minimum trim `100 ms`, except **animated GIFs**, whose shortest allowed window equals **one full GIF loop** (clamped to `[100 ms, activeMaxMs]`).
  - Tap `▶ / ■` for instant looped preview synchronized with animated GIF/sticker visual.
- **Video Editor Mode (when source is video or camera clip):**
  - **Audio Mode Selector:**
    - `Original`: uses clip's original audio track (disabled with badge *"Video has no original sound"* if `hasOriginalAudio == false`; **never** fabricates silent audio).
    - `Replace`: attach local audio, mic take, or MyInstants clip, plus an **Audio Offset** slider (`0 ms .. maxWindowMs`, 50 ms step) shifting where replaced audio enters relative to video start.
    - `Mute` (`none`): exports silent video or silent Animated WebP.
  - **Video Trim Timeline:**
    - Scrub `startMs` / `endMs` within up to `180 s` source duration while clamping exported span to `[100 ms, 5s | 10s]`.
    - **`-1f` / `+1f` Frame Step** buttons stepping `max(16, round(1000 / effectiveFps)) ms` with `ExoPlayer` seek-exact preview (`SEEK_CLOSEST`).

### FR-05: Integrated Camera Capture
- Full-screen modal sheet powered by **Jetpack CameraX** (`Preview`, `ImageCapture`, `VideoCapture`):
  - **Photo (`📸`):** Captures `512×512` `1:1` PNG (horizontally mirrored automatically when using front camera so text/faces match preview).
  - **Video (`● Record` / `■ Stop`):** Records MP4 (`H.264` + `AAC`) up to `maxDurationMs` (`5s` / `10s`, or `30s` with trim), live countdown indicator, camera lens flip (`user`/`environment`), and mic on/off toggle.
  - Hands captured clip straight into the `2.0` Video Editor (or photo into Classic stage) and cleans temporary capture files on cancel/reset.

### FR-06: Export Engine, Sharing & Native WhatsApp Integration
All exports must verify output duration within **`±50 ms`** tolerance (`LIMITS.DURATION_TOLERANCE_MS`) and atomic write before surfacing success.

1. **Export Profiles:**
   - **`video-mp4` (Default):** `1:1` (`<= 512×512`, even dims), H.264 + AAC (48 kHz mono), solid matte background (`#FFFFFF` default), `-movflags +faststart` (`moov` atom at front for instant WhatsApp/Android MediaStore preview).
   - **`video-webm-alpha`:** `1:1` VP9 (`yuva420p`) + Opus (`64 kbps`). Available when device/software VP9-alpha pipeline is supported; clearly warns user if unsupported.
   - **`animated-webp`:** `512×512` silent animated WebP (`<= 512,000 bytes`, `>= 8 ms` per frame, `<= 10,050 ms` total) generated via Rust `image-engine` adaptive `(fps, quality)` ladder from video frames or GIFs (honoring `cropX`, `cropY`, `cropZoom`, `startMs`, `endMs`!).
   - **`standard-webp`:** `512×512` static WebP (`<= 102,400 bytes`, silent, preserves alpha).
   - **`sound-bundle`:** `.stiksound.zip` containing `sticker.webp` (`<= 100 KiB` static or `<= 500 KiB` animated), `sound.ogg` (Ogg/Opus, 48 kHz, mono, 64 kbps), and `manifest.json` (`bundle.whatsapp_native = false`).
   - **Editable Project (`.stiksound.zip`):** Schema `1.0` / `2.0` archive (`manifest.json` + `assets/*`) excluding ephemeral social source videos, fully interoperable with StikSound Desktop, Web, and CLI.
2. **Delivery Actions (`➔` Ready Card & `⬇` Menu):**
   - **Save to Device:** Writes MP4 to `MediaStore.Video` (`Movies/StikSound/`), WebP/PNG to `MediaStore.Images` (`Pictures/StikSound/`), or `.stiksound.zip` via `MediaStore.Downloads` (`Download/StikSound/`) / SAF `ACTION_CREATE_DOCUMENT`.
   - **System Share (`ACTION_SEND`):** Shares exported file via `FileProvider` URI with `FLAG_GRANT_READ_URI_PERMISSION`.
   - **Add to WhatsApp Sticker Pack (Android-Native Feature):**
     - Users can add any exported `standard-webp` (`<= 100 KiB`) or `animated-webp` (`<= 500 KiB`) into a **WhatsApp Pack** inside StikSound (3 to 30 stickers; static packs and animated packs separated per WhatsApp's `animated_sticker_pack` rule; auto-generates a `96×96 <= 50 KiB` PNG/WebP tray icon from sticker #1 or user pick).
     - Serves packs via Android `StickerContentProvider` and fires `com.whatsapp.intent.action.ENABLE_STICKER_PACK` (targeting `com.whatsapp` and/or `com.whatsapp.w4b`).
   - **Clear WhatsApp Compatibility Notice:** Whenever exporting `video-mp4` or `sound-bundle`, retain StikSound's honest guidance explaining that MP4 sound stickers depend on WhatsApp Beta (*Stickers → Create → gallery*), whereas silent WebP packs install directly.

### FR-07: Opt-In Local Asset Library & Collections
- **Consent-First:** Opening **Library** for the first time presents a modal explaining local on-device storage (`Nothing is uploaded`). Choosing **Not now** records `declined` in DataStore and creates zero library files/database rows; **Create** keeps working normally.
- **Auto-Save Toggle:** Once accepted, `autoSave` defaults to `true` and can be paused/resumed in Library without deleting saved entries.
- **Organization:**
  - Segmented tabs: **Media** (sub-filters: `All`, `Images`, `GIFs`, `Videos`) and **Audio**.
  - Sort/filters: `Recent`, `Favorites (★)`, `Collections` filter bar (`All collections`, `+ New collection`, rename, delete collection keeping files).
  - Live search by `sourceName`, inline rename, multi-collection assignment, delete with confirmation, and `SHA-256` content deduplication.
  - **Resilience:** If an underlying asset file in `filesDir/library/` is missing or corrupted, surface the entry with a clear damaged/missing badge (`missing` / `invalid`) and a one-tap cleanup action instead of silently failing or crashing.
  - **Zero-Copy Video Re-open:** Opening a saved library video spins up an ephemeral job pointing cleanly without copying into memory buffers unnecessarily.

### FR-08: Social Media Import & Store Compliance Strategy
- **Supported Input:** Public Instagram (`instagram.com`, `www.instagram.com`, `m.instagram.com`, including `/reel/`, `/reels/`, `/p/`, `/tv/`, `/share/...`, and **`instagr.am` normalized consistently**) and TikTok (`tiktok.com`, `www.tiktok.com`, `m.tiktok.com`, `vm.tiktok.com`, `vt.tiktok.com`, `/t/`, `/@user/video/`). Private/story/live/audio-only/cookie-gated links are explicitly rejected (`unsupported-social-resource` / `social-auth-required` / `url-rejected`).
- **Critical Android Platform Constraint (ADR):**
  - On Desktop, StikSound optionally downloads standalone `yt-dlp` binaries. **On Android (`targetSdk >= 29`), executing downloaded binaries from writable app storage is blocked by SELinux (`W^X` `EACCES`), and downloading dynamic executable code/video downloaders violates Google Play policies.**
  - Therefore, the Android project defines **two clean product flavors** sharing 95%+ of the codebase:
    1. **`play` Flavor (Google Play Compliant Default):**
       - Supports **Android `ACTION_SEND` handoff** from any media app/gallery/Files, **local video files (`<= 100 MB`, `<= 180 s`)**, and **public Instagram photo posts** (`retrieve_instagram_public_photo` zero-cookie `og:image` fetch over DNS-pinned TLS—no video scraper binary!).
       - When a user pastes a Reel/TikTok video URL in the `play` flavor, display a clean guided card explaining that third-party video link extraction is unavailable in the Play build and offering one-tap **Import local video** / **Share clip from device**.
    2. **`sideload` (GitHub Release APK) Flavor (Optional Extension Module):**
       - Never downloads unverified runtime executables (`W^X`-safe). Any optional public-video extractor in the `sideload` APK must either be packaged cleanly in `jniLibs/` (ABI-verified at APK install time via Android PackageManager signature) or disabled by default with clear GPLv3 / zero-cookie (`--no-cookies-from-browser`) disclosures. *Recommendation: Ship M1–M3 with `play`-aligned local + `ACTION_SEND` + public IG photo import first, and isolate `sideload` video URL extraction behind a `SocialExtractorPlugin` interface.*

### FR-09: Localization & Error Handling
- **9 Built-in Languages:** `es`, `en`, `pt`, `fr`, `de`, `it`, `ru`, `zh`, `ar` (auto-detected from `LocaleListCompat` on first run, overridable via `⋯ → Language` using `AppCompatDelegate.setApplicationLocales` / per-app language preferences on Android 13+!).
- **RTL Support:** Full `supportsRtl="true"` layout mirroring (`paddingStart`/`paddingEnd`, flipped timeline directionality where appropriate) for Arabic (`ar`).
- **Complete 22-Code Error Catalog:** Expose human-readable localized `{ title, action }` banners/snackbars for every `StikSoundErrorCode` (`unsupported-image`, `animated-webp-unsupported`, `unsupported-video`, `unsupported-audio`, `unsupported-codec`, `encode-failed`, `file-too-large` **[corrected to `180 s / 3 min` video across all 9 locales!]**, `url-rejected`, `unsupported-social-resource`, `social-auth-required`, `import-cancelled`, `extractor-unavailable`, `ffmpeg-unavailable`, `remote-unavailable`, `trim-out-of-range`, `sticker-too-large`, `package-invalid`, `export-unsupported`, `microphone-denied`, `microphone-unavailable`, `camera-denied`, `camera-unavailable`).

### FR-10: Update Checker (`sideload` Flavor Only)
- Disabled at compile time in the `play` flavor (Google Play handles updates via `AppUpdateManager`).
- In the `sideload` (GitHub APK) flavor: opt-in toggle in *About & Settings* (default off or clearly disclosed in Privacy Notice) querying `https://api.github.com/repos/SilverFeit/StikSound/releases/latest` with 15-minute cache, strict semver comparison, and strict URL origin validation (`host == "github.com"`, path prefix `"/SilverFeit/StikSound/releases/"`).

---

## 5. UX & Visual Design Specification

### 5.1 Design Tokens (Direct Parity with [styles.css](file:///home/snowz/Projects/StikSound/packages/ui/src/styles.css))
- **Color System (Dark-First):**
  - `Background`: `#111318`
  - `Surface`: `#1B1F27`
  - `SurfaceElevated`: `#1F2633`
  - `Border`: `#2C3340`
  - `TextPrimary`: `#F3F5F8`
  - `TextMuted`: `#98A2B3`
  - `Accent` (WhatsApp Green): `#25D366` (pressed/gradient `#128C7E`; `OnAccent`: `#08180E`)
  - `Danger`: `#EF4444`
  - `Checkerboard`: alternating `#1C2028` and `#242934` (`10dp` squares)
- **Typography & Sizing:**
  - System `Roboto` (Material 3 scale tuned for compact single-screen studio: Title `16sp SemiBold`, Body `14sp Medium`, Micro Badges/Pills `11sp SemiBold` tabular numerals for timestamps `0.0s / 10.0s`).
  - **Minimum Touch Target:** `48dp × 48dp` for all circular corner buttons, play/step buttons, and filter chips (exceeding `mobile.css` `44px` minimum).
  - **Edge-to-Edge:** `enableEdgeToEdge()`, translucent system bars tinted `#111318`, `WindowInsets.safeDrawing` padding.

### 5.2 Screen Topology & User Flows

#### Screen 1: Main Studio (`Create`) — Classic & Video 2.0 Modes
```text
┌─────────────────────────────────────────────┐
│ [✕]  [🔗 URL] [📷] [💾]        [➔] [⬇] [⋯] │  ← Top Action Bar (48dp pills/circles)
├─────────────────────────────────────────────┤
│                                             │
│   ┌─────────────────────────────────────┐   │
│   │  ░░▒▒░░▒▒░░▒▒░░▒▒░░▒▒░░▒▒░░▒▒░░▒▒   │   │
│   │  ▒▒      + Paste or pick         ▒▒   │   │  ← Checkerboard 1:1 Stage
│   │  ░░        sticker / clip        ░░   │   │    (Tap = pick; Drag = pan crop;
│   │  ▒▒ [1:1 · 512×512 · 1.0×]   [🔊]▒▒   │   │     Pinch = zoom 1.0×–4.0×)
│   └─────────────────────────────────────┘   │
│                                             │
│   (Transparent) (White) (Black) (● Color)   │  ← Matte / Zoom + Center/Reset Bar
├─────────────────────────────────────────────┤
│ [Original | Replace | Mute]  [Offset +0.0s] │  ← Video 2.0 Mode only
│ [▶] [◀1f][1f▶] ▐▌▌█▌█▐▌▌█  3.2s/5s [5s|10s] │  ← Waveform + Trim Window + Duration
│   ──OR (Classic empty audio)──              │
│ [Paste MyInstants URL... 🔍] [Audio] [🎙Rec]│
└─────────────────────────────────────────────┘
```

#### Screen 2: Ready Preview Card (`➔` Exported Output)
- Replaces the edit stage cleanly in-place with an auto-looping square preview (`240dp × 240dp`), file size & duration badge (`512×512 · 5.0s · 1.4 MB`), and thumb-reachable action pills:
  - Primary green CTA: **Share** (`ACTION_SEND` → WhatsApp / Telegram / System)
  - Secondary pill: **Save to Gallery** / **Add to WhatsApp Pack** *(when WebP)*
  - Tertiary pill: **Back to Edit**

#### Screen 3: Local Library (`💾` Sheet / Destination)
- Top bar: `← Back`, Title (`Library`), `Auto-save` switch, Search bar (`Search by name…`).
- Filter row: `[Media | Audio]` primary tabs → `[All | Images | GIFs | Videos]` + `[Recent | ★ Favorites]` + Horizontal scrollable **Collections** chips (`All`, `+ New`, user collections with long-press rename/delete).
- 3-column square thumbnail grid (`1:1` cards with `ANIM` / `VIDEO` / `duration` / `★` / `missing` badges; Audio list rows with inline `▶` preview and `⋯` menu: Rename, Add to Collections, Delete).

#### Screen 4: WhatsApp Sticker Pack Manager (Android-Exclusive)
- Accessible via `⋯ → WhatsApp Packs` or directly from **Add to WhatsApp Pack** on any exported static/animated WebP.
- Shows pack list (separate **Static** and **Animated** badges per WhatsApp specification), `3–30` sticker slots grid, Pack Title + Author inputs (validated non-empty, `<= 128` chars), auto-generated `96×96 <= 50 KiB` tray icon preview (tappable to customize), and green **Add to WhatsApp** button (`ENABLE_STICKER_PACK`).

#### Micro-Interactions & Haptics
- Subtle `HapticFeedbackType.TextHandleMove` when `5s`/`10s` toggle snaps, crop centers (`0.5, 0.5`), or `-1f`/`+1f` frame steps.
- Rule-of-thirds white translucent hairline grid (`1px`, 35% alpha) appears smoothly on `SquareCropStage` while panning/zooming and fades out 200 ms after finger lift.
- Persistent subtle banner if microphone is actively recording (showing live `00:14 / 00:30` pulsing red indicator).

---

## 6. Technical Architecture & Module Structure

### 6.1 Recommended Stack (2026 Android Best Practices)
- **Language & UI:** Kotlin 2.x, Jetpack Compose (BOM + Material 3), Navigation Compose, Coil 3 (with `AnimatedImageDecoder` for GIF/WebP preview).
- **DI & Concurrency:** Hilt + Kotlin Coroutines / `StateFlow`.
- **Persistence:** Room SQLite (Library entries & Collections) + Jetpack DataStore (`Preferences` for consent, auto-save, active locale, update cache).
- **Media (Video/Camera/Audio Capture):**
  - `androidx.media3:media3-exoplayer` + `media3-transformer` + `media3-effect` (hardware H.264/AAC MP4 transcode with OpenGL `Crop`, `ScaleAndRotateTransformation`, custom matte background `GlEffect`, audio trim/gain/fade/offset).
  - `androidx.camera:camera-core` / `camera2` / `lifecycle` / `video` / `view` (CameraX).
  - `android.media.AudioRecord` for 48 kHz mono WAV microphone capture.
- **Shared Core via Rust + Mozilla UniFFI (`rust-core`):**
  - Cross-compile `crates/image-engine`, `crates/audio-engine`, and `crates/project-store` (plus Ogg/Opus muxing and URL policy/DNS-pinned HTTP helpers from `crates/social-import`) using `cargo-ndk` for `arm64-v8a` and `armeabi-v7a` (plus `x86_64` for emulators).
  - **Why Media3 + Rust UniFFI instead of bundling FFmpeg / FFmpegKit:**
    1. `arthenica/ffmpeg-kit` is archived/unmaintained; bundling full LGPL FFmpeg shared `.so` files bloats the APK by 40–65 MB.
    2. `Media3 Transformer` leverages Android hardware `MediaCodec` H.264/AAC encoders (3–5× faster and cooler than software encoding on mobile) while Rust `image-engine` + `libwebp` (`webp-animation`) and `audio-engine` (`symphonia`) provide byte-exact cross-platform parity with StikSound Desktop for WebP stickers, GIF disposal decoding, waveform peaks, and `.stiksound.zip`.
    3. For **GIF → MP4** and **VP9 Alpha WebM (`video-webm-alpha`)**: Rust `image-engine` decodes GIF frames safely (`<= 256 MiB`) and feeds RGBA frames directly into a `MediaCodec` input `Surface` (for hardware MP4) or optional lightweight `libvpx` NDK wrapper (for VP9 `yuva420p` WebM when OEM `MediaCodec` lacks alpha).

### 6.2 Gradle Multi-Module Layout
```text
stikSound apk/
  app/                      # Application class, DI graph, MainActivity, Intent router, Manifest
  core/
    domain/                 # Kotlin mirror of @stiksound/core (Limits, CropMath, TrimMath, Manifest v1/v2, ErrorCatalog)
    rust-bridge/            # Cargo NDK + UniFFI generated Kotlin bindings (image, audio, zip, net-policy)
    media/                  # Media3 Transformer exporter, ExoPlayer previewer, AudioRecord mic, Ogg/Opus
    data/                   # Room DB (Library, Collections, WhatsApp Packs), DataStore, EphemeralJobManager
    network/                # MyInstants search/resolver + public IG photo fetcher (DNS-pinned OkHttp/Rust)
    ui/                     # StikSoundTheme, Design Tokens, Shared Canvas Waveform, SquareCropStage
  feature/
    editor/                 # Classic & Video 2.0 Studio Screen + Export Flow
    camera/                 # CameraX Photo & Video Capture Sheet
    library/                # Consent-first Library & Collections Screen
    whatsapp/               # StickerPackBuilder UI + WhatsApp StickerContentProvider
```

### 6.3 Architecture & Export Pipeline Flow
```mermaid
flowchart TD
    IN["Inputs: Photo Picker / ACTION_SEND / CameraX / Mic / MyInstants"] --> SNIFF["Rust UniFFI Sniffer + MediaExtractor"]
    SNIFF -->|"Image / GIF / WebP"| CLASSIC["Classic Workspace State"]
    SNIFF -->|"Video Clip <= 180s"| JOB["Ephemeral Job Workspace (cacheDir/ephemeral-jobs)"]
    JOB --> PREVIEW["ExoPlayer + SquareCropStage (1:1, 1.0x-4.0x Zoom)"]
    CLASSIC --> STAGE["Checkerboard Stage + Matte + TimelineTrimBar"]
    PREVIEW --> EXP{"Target Profile"}
    STAGE --> EXP
    EXP -->|"video-mp4"| M3["Media3 Transformer (H.264 + AAC + Matte GlEffect)"]
    EXP -->|"animated-webp / standard-webp"| WEBP["Rust image-engine + libwebp (<= 500 KiB / <= 100 KiB)"]
    EXP -->|"sound-bundle / .stiksound.zip"| ZIP["Rust project-store + Ogg/Opus 48kHz Mono"]
    M3 --> OUT["MediaStore / FileProvider Share Sheet"]
    WEBP --> WA["WhatsApp StickerContentProvider (3-30 stickers)"]
    WEBP --> OUT
    ZIP --> OUT
```

### 6.4 Ephemeral Job & Local Library Storage Design
- **Ephemeral Video Jobs (`cacheDir/ephemeral-jobs/job_<uuid>/`):**
  - Mirrors `TemporaryWorkspaceManager` (`<= 500 MiB` cache budget; stale jobs `> 2 hours` purged on `Application.onCreate` via `WorkManager` / background coroutine and immediately on Reset/Cancel/`onCleared()`).
  - Never saved inside `.stiksound.zip` unless committed as processed `<= 500 KiB` Animated WebP + trimmed WAV (`schema_version = "2.0"`).
- **Local Library (`filesDir/library/` + Room DB):**
  - Replaces Desktop's flat `catalog.json` + global mutex with **Room SQLite** (`entries`, `collections`, `entry_collections`) storing metadata (`id`, `kind`, `format`, `sourceName`, `byteLength`, `width`, `height`, `durationMs`, `animated`, `favorite`, `contentHash` indexed `UNIQUE`, `createdAt`, `lastUsedAt`, `fileName`, `thumbFileName`).
  - Media files live in `filesDir/library/assets/` and lightweight JPEG/WebP thumbnails in `filesDir/library/thumbs/` (zero IPC JSON byte-array serialization!).
  - Missing-file detection runs asynchronously on Library load without blocking UI scroll.

### 6.5 WhatsApp Sticker Pack `ContentProvider` Contract
To support **Add to WhatsApp** natively on Android:
- Declare `<provider android:name=".whatsapp.StickerContentProvider" android:authorities="${applicationId}.stickercontentprovider" android:enabled="true" android:exported="true" android:readPermission="com.whatsapp.sticker.READ" />` (and check queries for `com.whatsapp` and `com.whatsapp.w4b` in `<queries>`).
- Enforce WhatsApp's strict validation rules before enabling the install CTA:
  - `3 <= stickers.size <= 30` per pack.
  - All stickers in a pack must match type (`animated_sticker_pack = true` or `false`—no mixing static and animated in one pack).
  - Every sticker `512×512` WebP (`<= 100 KiB` static; `<= 500 KiB` animated with total duration `<= 10,000 ms` and frame duration `>= 8 ms` via `validate_whatsapp_webp`).
  - Tray icon `96×96` PNG/WebP (`<= 50 KiB`).

---

## 7. Non-Functional Requirements, Limits & Security Boundaries

### 7.1 Hard Domain Limits (1:1 Parity with [limits.ts](file:///home/snowz/Projects/StikSound/packages/core/src/domain/limits.ts))

| Rule | Limit | Enforcement Point |
| --- | --- | --- |
| Image file / edge / pixels | `20 MB` / `8000 px` / `40 MP` | Header pre-check (`image-engine`) before decode |
| GIF limits | `300` frames / `64 MiB` canvas / `256 MiB` decoded | `image-engine` GIF inspector & decoder |
| Video source | `100 MB` / `180,000 ms` (3 min) / `4096 px` | `MediaMetadataRetriever` / `MediaExtractor` pre-check |
| Audio source | `25 MB` / `100 ms – 180,000 ms` | Streaming read + `audio-engine` probe |
| Export window / min trim | `5,000 ms` or `10,000 ms` (`100 ms` min; 1 GIF loop) | `Domain` validator + `±50 ms` post-mux check |
| Microphone recording | Auto-stop at `30,000 ms` | `AudioRecord` sample counter |
| Crop zoom / Output px | `1.0× – 4.0×` / `512 × 512 px` (even dims) | `SquareCropStage` + `Media3` / `image-engine` |
| Static / Animated WebP | `<= 102,400 B` (100 KiB) / `<= 512,000 B` (500 KiB, `>= 8 ms`/frame) | `image-engine` + `validate_whatsapp_webp` |
| `.stiksound.zip` | `<= 100 MB` uncompressed / `<= 32` entries / strict path check | `project-store` (`assertSafeZipEntryPath`) |
| Network timeouts / redirects | `20 s` timeout / `<= 2` redirects (MyInstants), `<= 4` (Social) | DNS-pinned OkHttp / `reqwest` |

### 7.2 Security & Android Privacy Guardrails
- **Minimal Permissions:**
  - `INTERNET` (solely for user-initiated MyInstants/public IG photo fetches, plus opt-in update check in `sideload` flavor).
  - `CAMERA` & `RECORD_AUDIO` requested **only** when user opens Camera or taps `🎙 Record`.
  - **Zero `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`, or `WRITE_EXTERNAL_STORAGE` on API 33+:** Use Android Photo Picker, SAF (`ACTION_OPEN_DOCUMENT`), and `MediaStore` insert APIs (`RELATIVE_PATH`).
- **Network Security:** `android:usesCleartextTraffic="false"`; custom `Dns` resolver in `OkHttp` (or Rust `PublicIpResolver`) blocking loopback, RFC1918, link-local (`169.254/16`), CGNAT (`100.64/10`), ULA, and IPv4-mapped IPv6 before socket connect; `followRedirects(false)` with per-hop host allowlist revalidation; **streaming byte caps** (aborting `ResponseBody` stream immediately on overflow rather than buffering full bytes!).
- **Data Isolation:** `android:allowBackup="false"` (and explicit `data_extraction_rules.xml` excluding `library/` and `ephemeral-jobs/` from cloud backup unless user explicitly exports `.stiksound.zip`).
- **Low-Memory Safety:** On 3–4 GB RAM Android devices, downscale visual stage previews via Coil / `SurfaceView` while keeping full-res encoding off the main thread in a `WorkManager` / foreground `Media3` coroutine with strict `CancellationSignal` support.

---

## 8. Lessons Learned: Known StikSound v2.0.0 Issues Prevented by Design

The Android codebase must explicitly avoid the following defects identified in the `StikSound v2.0.0` repository audit:
1. **Fix ADTS AAC Sniffing Order:** Check `(b[1] & 0xF6) == 0xF0` (`AAC`) **before** `(b[1] & 0xE0) == 0xE0` (`MP3`) in both Kotlin and patched `crates/audio-engine/src/lib.rs` so raw AAC files are never misclassified as MP3.
2. **Fix Stale `60 s` Error Copy:** Update all 9 translations of `file-too-large` from `"60 s video"` to `"180 s / 3 min video"` matching `LIMITS.MAX_SOURCE_VIDEO_DURATION_MS`.
3. **Preserve Crop, Zoom & Trim on GIF → Animated WebP:** Ensure animated WebP export applies `cropX`, `cropY`, `cropZoom`, `startMs`, and `endMs` consistently for **both** video clips and GIFs (fixing Desktop's `cmd_encode_animated_webp_gif` omission).
4. **Clamp Audio Duration & Handle `NaN` Volume:** Clamp extracted original audio `endMs` to `min(probe.duration_ms, targetDurationMs)` when `volume != 1.0`, and guard non-finite `volume` values (`!volume.isFinite() -> 1.0f`) before resampling.
5. **Streaming HTTP Byte Caps & Safe ZIP Paths:** Stream network downloads chunk-by-chunk with early cancellation on overflow (never `resp.bytes()` before checking size), disallow `"."` in ZIP `assets/` paths in both Rust and Kotlin, and always emit `"replaced"` (never `"replace"`) for `AudioMode`.
6. **Consistent Social Host Policy:** Support or reject `instagr.am` identically in both UI detection hints and backend URL validation.
7. **State Isolation on `.stiksound.zip` Open:** Always clear any active video/ephemeral job workspace before hydrating an opened `.stiksound.zip` project.

---

## 9. Phased Delivery Roadmap & QA Strategy

### Milestones
- **M1 — Core Foundation & Rust UniFFI Bridge (Weeks 1–2):** Gradle multi-module setup, `cargo-ndk` UniFFI bindings (`image-engine`, `audio-engine`, `project-store` with AAC & `NaN` fixes), Compose Dark Theme + 9 locales + RTL layout, Classic Image/GIF + Audio (`MP3/WAV/OGG/M4A/AAC`) import, `1:1` crop pan/zoom, `TimelineTrimBar`.
- **M2 — Media3 Video Studio, CameraX & Mic (Weeks 3–4):** `AudioRecord` 48 kHz mic capture (`30s` cap), `CameraX` photo/video sheet, `ExoPlayer` `VideoTrimTimeline` (`-1f`/`+1f` step), `AudioModeSelector` (`Original`/`Replace`+offset/`Mute`), `Media3 Transformer` MP4 export + matte `GlEffect`, `ACTION_SEND` receive & share sheet.
- **M3 — Animated WebP & Native WhatsApp Sticker Packs (Week 5):** Rust `libwebp` animated WebP export honoring crop/zoom/trim, WhatsApp `StickerContentProvider` + tray icon generator + Pack Builder UI (`3–30` stickers), `.stiksound.zip` v1.0/v2.0 save/open & `sound-bundle`.
- **M4 — Library, MyInstants & Polish (Week 6):** Consent-first Room + `filesDir/library/` store with `SHA-256` dedup, Favorites, Collections CRUD, missing/corrupt entry repair, MyInstants DNS-pinned search & URL paste, public Instagram photo import, `sideload` opt-in update banner.
- **M5 — Hardening & Release Packaging (Week 7):** Memory stress tests (40 MP PNG, 300-frame GIF, 180 s 4K video), ProGuard/R8 shrinking + ABI split APKs / AAB signing, Play Store Data Safety & Store assets.

### QA & Verification Matrix
- **Unit & Cross-Platform Parity:** JUnit5 + `cargo test` golden vectors verifying identical `computeSquareCrop`, `validateAudioTrim`, `validateProjectManifest`, and `.stiksound.zip` round-trips between Android Kotlin/Rust and `@stiksound/core`.
- **Media & Codec Matrix (Physical Devices):** Verify on low/mid/high-tier OEMs (Pixel, Samsung One UI, Xiaomi MIUI/HyperOS, Motorola) across Android 8.0 (API 26), Android 11, Android 13 (Photo Picker), and Android 15 (API 35, 16 KB page-size ELF alignment check for `.so` Rust binaries!).
- **WhatsApp E2E Validation:**
  1. Install a 3+ Static WebP pack into WhatsApp & WhatsApp Business (`<= 100 KiB`).
  2. Install a 3+ Animated WebP pack into WhatsApp (`512×512`, `<= 500 KiB`, `>= 8 ms` frames).
  3. Export a `5s` & `10s` `512×512` H.264/AAC MP4 to `Movies/StikSound/` and verify WhatsApp Beta *Stickers → Create → gallery* compatibility.
