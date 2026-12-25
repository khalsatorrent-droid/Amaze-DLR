<p align="center">
  <img src="docs/banner.svg" alt="Amaze DLR — parallel multi-lane Android downloader" width="100%"/>
</p>

<h1 align="center">Amaze DLR</h1>

<p align="center">
  A polished, Material 3 Android downloader that splits one file across <strong>8–16 parallel lanes</strong>:<br/>
  lane 1 direct from your device, the rest through free Proxifly and IPLocate proxies that must prove <strong>≥ 1 Mbps</strong> against the real file.
</p>

<p align="center">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white"/>
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4CC9F0"/>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026–37)-5EF2C2"/>
  <img alt="License MIT" src="https://img.shields.io/badge/License-MIT-FFC36B"/>
</p>

> **Design north star:** the speed and pause/resume/background-download ergonomics of [Tachibana's Material downloader](https://f-droid.org/packages/com.tachibana.downloader/), rebuilt from scratch with a midnight-aurora identity, a live per-lane engine and an honest proxy speed gate.

---

## Why Amaze DLR is different

Most "turbo downloader" apps quietly mix slow proxies into every connection, hide their real throughput, or download parts to temporary files and merge them at the end. Amaze DLR does none of that.

| Principle | What you get |
|---|---|
| **8–16 real parallel lanes** | Lane 1 is always a direct connection. The remaining lanes are filled with speed-tested free proxies from [proxifly/free-proxy-list](https://github.com/proxifly/free-proxy-list) and [iplocate/free-proxy-list](https://github.com/iplocate/free-proxy-list). |
| **A strict ≥ 1 Mbps proxy gate by default** | A proxy only earns a lane after a 256 KiB `Range` speed test against the **actual file URL** returns HTTP `206`, the correct byte range, all bytes, and at least **1.0 Mbps**. The gate is configurable from **500 Kbps (0.5 Mbps) to 10.0 Mbps** in 0.5 Mbps steps; the 500 Kbps floor is an explicit opt-in if 1 Mbps yields too few free proxies. |
| **No fake speed** | Proxies below the gate are rejected immediately. Fallback lanes are direct connections and are always shown in amber as **Direct fallback** — never disguised as proxies. |
| **Written straight into the final file** | Every part is written at its final byte offset with positional file writes. No `.part` copies, no merge step. On Android 10+ the file lands in `Downloads/AmazeDLR` via MediaStore while pending. |
| **Resumable by design** | Completed chunks are persisted. Pause, app restart or a dead proxy picks up from what is already on disk. |
| **A real, custom interface** | Midnight-aurora Compose UI with a custom mark, empty-state art, proxy radar, live speed graph, per-lane strip and lane-by-lane breakdown — in dark, light or system theme. |

---

## The lane model

```text
┌──────────────────────────────────────────────────────────────────────────┐
│  AMAZE DLR · 8–16 LANES                                                  │
│                                                                          │
│  Lane 01   DIRECT          origin server, always direct                  │
│  Lane 02   SOCKS5 / HTTP   Proxifly / IPLocate, measured ≥ gate on URL   │
│  Lane 03   SOCKS5 / HTTP   Proxifly / IPLocate, measured ≥ gate on URL   │
│  …         …                                                             │
│  Lane N    DIRECT FALLBACK (only if direct fallback is enabled)          │
│            clearly labelled amber — used when free lists come up short   │
└──────────────────────────────────────────────────────────────────────────┘
```

1. **Probe once, directly.** A one-byte `Range: bytes=0-0` request finds the final URL, file name, MIME type, total size and whether the server supports ranges. Redirects are followed.
2. **Multipart only when it is safe.** The file must be at least 1 MiB, have a known size and answer `206 Partial Content`. Small files, unknown-size streams and servers without range support use a resumable single stream.
3. **Scan the free proxy lists in parallel.** Live HTTP, SOCKS5 and SOCKS4 feeds are fetched from [Proxifly](https://github.com/proxifly/free-proxy-list) (JSON with anonymity ratings and geo) and [IPLocate](https://github.com/iplocate/free-proxy-list) (plain-text `host:port` lists refreshed every 30 minutes), each from GitHub raw with a jsDelivr fallback. Candidates are de-duplicated by `host:port` and ordered by likely usefulness: SOCKS5 → HTTP elite → HTTP other → SOCKS4 for HTTPS targets, and HTTP elite → HTTP other → SOCKS5 → SOCKS4 for plain HTTP targets. TLS-to-proxy (`https://`) entries, including IPLocate's `https.txt`, are skipped because OkHttp cannot tunnel through them.
4. **Speed-test candidates in batches of 48.** Each candidate must return HTTP `206` with the right `Content-Range` start, deliver every byte of a 256 KiB range from your file, and sustain the configured gate (default **1.0 Mbps**; 500 Kbps is an explicit opt-in floor). The scan stops as soon as enough proxies qualify.
5. **Spread lanes across subnets.** Selection prefers the fastest proxies while avoiding multiple lanes on the same `/16` (or hostname), so one bad network cannot take several lanes down together.
6. **Schedule small chunks, not fixed lane slices.** Each worker pulls the next unclaimed chunk from a shared queue. Fast lanes naturally do more work; a slow proxy never bottlenecks a fixed quarter of the file.

### Chunking and resume

| Property | Behaviour |
|---|---|
| Chunk size | Adaptive, 64 KiB–8 MiB aligned to 64 KiB; targets roughly `fileSize / (lanes × 8)` chunks |
| Scheduling | Shared `ConcurrentLinkedQueue` of missing chunk indices, drained by all lane workers |
| Chunk writes | Positional writes directly at `chunkIndex × chunkSize` in the destination file |
| Retries | Failed parts return to the queue; a part fails the download after 6 failed attempts |
| Dead proxy | Two failed attempts on a proxy lane switch it to a labelled direct fallback (if enabled) or retires the lane |
| Pause | In-flight calls are cancelled through a `TransferGuard`; completed parts stay on disk; state is persisted |
| Resume | Reuses persisted lanes and proxies for that download, trusts only persisted chunks, and skips every completed chunk; new scans re-test warm-pool proxies first |
| Cancel | Deletes the pending destination file and partial record |

### An honest note about free proxies

Free proxies are volatile, often overloaded and frequently dead. A live spot check during 1.0.1 development ran 240 shuffled candidates from both lists through the same 256 KiB Range test against a 100 MB file: only **2 returned a clean `206`** — one sustained about **1.0 Mbps** (clears the default gate) and one about **0.8 Mbps** (clears the opt-in 500 Kbps floor). That is exactly why the gate is enforced rather than fudged:

- Proxies slower than the gate (or without clean `206` range support) are **never** used as proxy lanes.
- The default gate is **1.0 Mbps**. If that yields too few proxies on the live lists, you can explicitly lower it to the **500 Kbps** floor in Settings; the app never lowers the gate on its own.
- With **Direct fallback lanes** enabled (the default), unused lanes become amber direct-fallback lanes so the download still has 8–16 parallel connections and finishes.
- With Direct fallback disabled, the download runs on lane 1 plus only the proxies that actually passed. If none pass, it runs on lane 1 alone.
- Warm results are cached for a 20-minute fast path, always re-tested before use, and stale pool entries are pruned after 24 hours.

If you need guaranteed proxy throughput, free public proxies are the wrong tool — bring a paid proxy/VPN on the device or leave direct fallback on. Amaze DLR will not pretend otherwise.

---

## Features

### Downloading
- **Adaptive multi-lane engine** with 8–16 concurrent connections and dynamic chunk scheduling.
- **Direct origin lane** plus Proxifly/IPLocate-backed proxy lanes and clearly labelled direct fallback lanes.
- **Speed gate** configurable from 500 Kbps (0.5 Mbps) to 10.0 Mbps in 0.5 Mbps steps (default **1.0 Mbps**). The 500 Kbps floor is an explicit opt-in, and settings saved by v1.0.0 migrate their old 2.0 Mbps default to 1.0 Mbps.
- **In-place writes** into the final file; no temporary copies or merge step.
- **Pause / resume / retry / cancel**, including single-stream resume when the server supports ranges and a clean restart when it does not.
- **Process-restart recovery**: active items load as paused and resume from persisted chunks.
- **Foreground service** with `dataSync` type and a partial wake lock, so downloads keep running with the app in the background.
- **Progress notifications** with per-download Pause/Resume/Cancel actions and completion/failure alerts.
- **Wi-Fi-only mode**: new downloads, resumes and restarts wait on metered networks and show a *Waiting* pill.
- **Open and share** completed files through the system chooser (FileProvider on Android 8–9).
- **Share/open with Amaze DLR** from browsers and other apps (`ACTION_SEND` text links, `ACTION_VIEW` http/https links).

### Proxy pool
- **Live Proxifly + IPLocate feeds** for HTTP, SOCKS5 and SOCKS4; no proxies bundled or hard-coded.
- **256 KiB real-file Range test** requiring HTTP 206, correct range start, every byte and the configured speed gate (1.0 Mbps default, 500 Kbps opt-in floor).
- **Parallel scanning in batches of 48** with live tested/found progress.
- **Warm-pool re-testing** and subnet-diverse selection.
- **Persistent warm pool** (up to 80 entries, stale after 24 hours) in internal app storage.
- **Dedicated Proxy Pool screen**: radar visual, progress, scan stats, validated proxy cards with protocol, source, country, anonymity, measured speed, latency and score, plus a step-by-step explanation of the gate.

### Interface
- **Midnight aurora theme**: deep navy glass cards, mint (`#5EF2C2`), cyan (`#4CC9F0`), violet (`#9385FF`) and amber (`#FFC857`) accents; light and system themes included.
- **Downloads screen**: brand header, combined live speed hero card with animated graph, status filters, custom empty-state artwork, download cards with progress, ETA, lane strip, expandable lane breakdown and chunk details.
- **New download sheet**: URL field with clipboard paste, quick test links (10 MB / 100 MB / 1 GB), and a clear preview of the lane count, proxy gate, fallback and Wi-Fi-only behaviour that will apply.
- **Proxy Pool screen** and **Settings screen** with live lane preview, sliders, toggles, theme picker and reset.
- **Custom bottom navigation** with active-download count and proxy-ready indicator; back returns to Downloads.
- **All graphics are original**: adaptive launcher icon, in-app brand mark, empty-state illustration, proxy radar, speed graph, lane strips, and the banner above (`docs/banner.svg`).

---

## A quick tour

| Tab / surface | What you can do |
|---|---|
| **Downloads** | Watch combined speed and history, filter by status, pause/resume all, open the new-download sheet, expand any card to inspect every lane and chunk count. |
| **New download** | Paste or type a direct URL, pick a test link, confirm how many lanes and which gate will apply, then start. |
| **Proxies** | Run a fresh scan against Proxifly and IPLocate, watch live tested/found counters, inspect validated proxies and open either source list. |
| **Settings** | Choose 8–16 lanes, 0.5–10 Mbps gate (1.0 Mbps default, 500 Kbps opt-in floor), 100–1500 candidates per scan, direct fallback, Wi-Fi-only, and Dark/Light/System theme. |

A typical test drive:

1. Open Amaze DLR — a notification permission prompt may appear on Android 13+ (needed for completion alerts only).
2. Tap **New download** → **Test · 100 MB** (or paste any direct `http(s)` link).
3. Start it. The card moves from **Probing** → **Scanning** (if multipart) → **Downloading**, with a live lane strip.
4. Expand the card to see each lane's protocol, country, state, throughput and parts written.
5. Pause, resume, or rotate/restart the app — completed parts are preserved.

> Use test links only where you have the right to download. Amaze DLR does not bypass logins, DRM, paywalls, or streaming manifests; it expects direct HTTP(S) file links that support normal downloads (and Range requests for multipart).

---

## Architecture & boundaries

The codebase is deliberately split by responsibility. Network transport, scheduling, destination storage and UI never share a class, and dependencies only point inward through small contracts.

```text
┌───────────────────────────────────────────────────────────────────────────────┐
│ ui/ + MainActivity                     Jetpack Compose, ViewModel, intents   │
│   Compose screens, components, theme   No OkHttp, no files, no stores        │
└───────────────────────────────┬───────────────────────────────────────────────┘
                                │ StateFlow + command methods
┌───────────────────────────────▼───────────────────────────────────────────────┐
│ download/                              Scheduling & app orchestration         │
│   DownloadManager  DownloadEngine      queues, retries, lanes, pause/resume,  │
│   LanePlanner  DownloadControl         progress throttling, foreground Svc    │
│   DownloadService  DownloadNotifier                                           │
└───────────────┬──────────────────────────────────┬────────────────────────────┘
                │ TransferGuard + byte streams     │ positional writes/handles
┌───────────────▼───────────────────────┐  ┌───────▼──────────────────────────────┐
│ network/                              │  │ storage/                             │
│   HttpRangeReader / RangeSession      │  │   StorageManager / StorageHandle     │
│   DirectProbe                         │  │   DownloadStore                      │
│   ProxyListClient  ProxyScanner       │  │   SettingsStore  ProxyPoolStore      │
│   NetworkClients  NetworkMonitor      │  │                                      │
│   No files, no queues, no UI          │  │   No network, no scheduling, no UI   │
└───────────────┬───────────────────────┘  └───────▲──────────────────────────────┘
                │ core models / Format / ProxyGate / TransferGuard │
                └──────────────────────────────────────────────────┘
┌───────────────────────────────────────────────────────────────────────────────┐
│ platform/  DownloadIntents (open/share completed files via Android intents)  │
│ core/      Models, Format, Links, ProxyGate, TransferGuard — shared contracts │
└───────────────────────────────────────────────────────────────────────────────┘
```

### Boundary rules enforced in code

- **`DownloadEngine` knows no HTTP and no `FileChannel`.** It schedules chunks, retries and lane fallbacks, pulling bytes from `RangeSession.read(...)` and handing them to `StorageHandle.writeAt(...)`. It imports neither OkHttp nor `java.nio.channels`.
- **`HttpRangeReader` validates protocol, never touches storage.** It builds requests, enforces HTTP `206`, checks `Content-Range` start offsets, enforces identity encoding, and exposes a plain `InputStream`. Cancellation is attached via the `TransferGuard` interface in `core/`.
- **`DirectProbe` is network-only.** It accepts a `TransferGuard`, not a scheduler control object, and returns a `ProbeResult` data class.
- **`StorageManager` owns every raw file operation.** `FileChannel`, `FileOutputStream`, `RandomAccessFile`, MediaStore pending flags, legacy file naming and FileProvider URI resolution live only in `storage/`. The scheduler sees `open`, `writeAt`, `truncate`, `finalizeFile`, `deleteFile`.
- **`DownloadStore`, `SettingsStore`, `ProxyPoolStore` are persistence-only.** JSON files and SharedPreferences never leak into the engine or UI.
- **`LanePlanner` is pure.** Lane allocation and persisted-lane-to-proxy reconstruction are deterministic, side-effect free and unit-tested.
- **The UI layer only observes `StateFlow`s and calls `AmazeViewModel`.** `AmazeViewModel` wraps `DownloadManager` and delegates open/share intents to `platform/DownloadIntents`. No Compose file imports `network/`, `storage/`, or `download/` internals beyond model types and `DownloadManager` through the ViewModel.
- **`AmazeDlrApplication`** wires notifications and the foreground service; **`DownloadService`** only keeps the process alive and forwards notification actions to `DownloadManager`.

For a deeper walkthrough of data flow, state transitions and file layouts, see [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

### Project layout

```text
Amaze-DLR/
├─ app/
│  ├─ build.gradle.kts
│  ├─ proguard-rules.pro
│  └─ src/
│     ├─ main/
│     │  ├─ AndroidManifest.xml
│     │  ├─ java/com/khalsatorrent/amazedlr/
│     │  │  ├─ AmazeDlrApplication.kt   MainActivity.kt
│     │  │  ├─ core/        Models.kt  Format.kt  Links.kt  ProxyGate.kt  TransferGuard.kt
│     │  │  ├─ network/     NetworkClients.kt  NetworkMonitor.kt  DirectProbe.kt
│     │  │  │                HttpRangeReader.kt  ProxyListClient.kt  ProxyScanner.kt
│     │  │  ├─ storage/     StorageManager.kt  DownloadStore.kt  SettingsStore.kt
│     │  │  │                ProxyPoolStore.kt
│     │  │  ├─ download/    DownloadManager.kt  DownloadEngine.kt  LanePlanner.kt
│     │  │  │                DownloadControl.kt  DownloadService.kt  DownloadNotifier.kt
│     │  │  ├─ platform/    DownloadIntents.kt
│     │  │  └─ ui/          AmazeApp.kt  AmazeViewModel.kt  NewDownloadSheet.kt
│     │  │                   components/  screens/  theme/
│     │  └─ res/            drawable/  mipmap-anydpi-v26/  values/  xml/
│     └─ test/java/com/khalsatorrent/amazedlr/
│        ├─ core/FormatTest.kt
│        ├─ core/ProxyGateTest.kt
│        ├─ network/ProxySelectionTest.kt
│        └─ download/LanePlannerTest.kt
├─ docs/
│  ├─ ARCHITECTURE.md
│  └─ banner.svg
├─ gradle/libs.versions.toml + wrapper/
├─ build.gradle.kts  settings.gradle.kts  gradle.properties
├─ LICENSE  README.md  .gitignore
```

---

## Build, test and install

### Requirements

- **JDK 17** (Android Gradle Plugin 9.1.1 / Gradle 9.4.1)
- **Android SDK Platform 37** with `minorApiLevel = 0` and **Build-Tools 37.0.0**
- Android Studio with SDK 37 support, or the command-line tools with `ANDROID_HOME` set

```bash
# 1. Point Gradle at your SDK (local.properties is git-ignored)
#    Windows: sdk.dir=C:/Users/<you>/AppData/Local/Android/Sdk
#    macOS/Linux: sdk.dir=/Users/<you>/Library/Android/sdk
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties

# 2. Run unit tests
./gradlew :app:testDebugUnitTest

# 3. Build the debug APK
./gradlew :app:assembleDebug
```

On Windows use `gradlew.bat`. The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install it on a connected device or emulator:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The repository does not ship a signing key or a pre-built release artifact. For a release build, configure your own signing keystore and run `./gradlew :app:assembleRelease`. Minification is disabled by default; see `app/proguard-rules.pro` for the keep rules if you enable it.

### Tech stack

| Piece | Choice |
|---|---|
| Language | Kotlin 2.4.0 (AGP 9 built-in Kotlin), JVM target 17 |
| UI | Jetpack Compose 1.12.0, Material 3 1.5.0-alpha22, Material Icons Extended |
| State | ViewModel + Kotlin `StateFlow`, Lifecycle Compose |
| Networking | OkHttp 4.12.0, Kotlin coroutines 1.11.0 |
| Persistence | Kotlinx Serialization 1.11.0 (JSON files + SharedPreferences) |
| Build | AGP 9.1.1, Gradle 9.4.1, version catalog |
| SDK | `minSdk 26`, `compileSdk 37` (minor 0), `targetSdk 37` |
| Tests | JUnit 4 — URL/file-name parsing, Range parsing, chunk math, proxy-gate defaults/sanitisation/migration, Proxifly + IPLocate feed parsing and candidate ordering, subnet-diverse selection, lane planning |

---

## Permissions & privacy

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Download files, fetch free proxy feeds, detect Wi-Fi/Ethernet for Wi-Fi-only mode |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Keep active downloads running in a visible foreground notification |
| `POST_NOTIFICATIONS` | Completion, failure and progress notifications on Android 13+ |
| `WAKE_LOCK` | Keep the CPU alive briefly (up to 6 hours) while downloads run in the background |

- **No accounts, analytics, ads or tracking.**
- App data stays on-device: download records, settings and the warm proxy pool are stored in internal app storage. Backups are disabled.
- Files are saved publicly to `Downloads/AmazeDLR` on Android 10+; on Android 8–9 they go to the app-specific external `Android/data/com.khalsatorrent.amazedlr/files/Download/AmazeDLR` folder.
- **Proxy caution:** a proxy lane carries your HTTP request (and for plain `http://` URLs, the response bytes) through a third-party server from Proxifly's or IPLocate's public list. Only use it for content you are comfortable fetching that way. Lane 1 is always direct, and proxies only join after passing the gate; there is no separate "proxies off" switch in v1.0.x, so raise the gate and disable direct fallback to minimize proxy use. Prefer HTTPS links. No proxy binary or private proxy service is bundled.
- **Clear-text traffic** is enabled in the manifest because many legitimate direct links are plain `http://`; HTTPS is used automatically whenever the link supports it.

---

## Known limits

- **Direct links only.** No HLS/DASH manifest stitching, YouTube/social extractors, BitTorrent, login/cookie jars, or DRM.
- **No proxy authentication.** The Proxifly and IPLocate free feeds are unauthenticated; authenticated proxies are not supported.
- **No TLS-to-proxy (`https://` proxies).** OkHttp supports HTTP `CONNECT`, SOCKS5 and SOCKS4 only, so IPLocate's `https.txt` is skipped.
- **Free-proxy throughput is not guaranteed.** The default 1.0 Mbps gate may legitimately yield zero qualifying proxies; the 500 Kbps floor is available as an explicit opt-in, and direct fallback is the transparent alternative.
- **Android 8–9 files are app-specific** and removed when the app is uninstalled. Android 10+ public Downloads copies survive uninstall.
- **Single-stream files without range support cannot resume mid-file**; pausing keeps the partial file, but resuming restarts from byte 0 (the UI says so).
- **Proxy quality is point-in-time.** A proxy that passes at scan time can die seconds later; the engine detects failures and retries or falls back.
- **No predictive "resume after reboot" worker.** The foreground service runs while downloads are active; after process death, items appear paused and resume from persisted chunks on tap or **Resume all**.

---

## License

MIT © 2026 khalsatorrent-droid. See [LICENSE](LICENSE).

Amaze DLR is an independent project. The Proxifly and IPLocate lists are third-party public resources fetched live at runtime; this repository does not redistribute proxy entries. Inspiration credit: [Tachibana's downloader](https://f-droid.org/packages/com.tachibana.downloader/) for its Material download-manager UX.
