<p align="center">
  <img src="docs/banner.svg" alt="Amaze DLR — parallel multi-lane Android downloader" width="100%"/>
</p>

<h1 align="center">Amaze DLR</h1>

<p align="center">
  A polished, Material 3 Android downloader that opens <strong>up to 32 connections while each one adds speed</strong>:<br/>
  direct from your device, and through free proxies where they are faster, or without proxies if you like.
</p>

<p align="center">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white"/>
  <img alt="Jetpack Compose" src="https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4CC9F0"/>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026–37)-5EF2C2"/>
  <img alt="License GPL-3.0" src="https://img.shields.io/badge/License-GPL--3.0-FFC36B"/>
</p>

> **Design north star:** the speed and pause/resume/background-download ergonomics of [Tachibana's Material downloader](https://f-droid.org/packages/com.tachibana.downloader/), rebuilt from scratch with a flat, quiet interface inspired by [Maglev](https://github.com/Kaos599/Maglev), a live per-lane engine and an honest proxy speed gate.

---

## Why Amaze DLR is different

Most "turbo downloader" apps quietly mix slow proxies into every connection, hide their real throughput, or download parts to temporary files and merge them at the end. Amaze DLR does none of that.

| Principle | What you get |
|---|---|
| **As many lanes as help** | A download starts with 8–16 direct lanes and opens more, up to 32, while each one really adds speed. Lanes switch to speed-tested free proxies from [seven live lists](#proxy-pool) where those are faster. Proxies can be switched off for all downloads or for one. |
| **A strict ≥ 1 Mbps proxy gate by default** | A proxy only earns a lane after a `Range` speed test against the **actual file URL** returns HTTP `206`, the correct byte range, all bytes, and a speed of at least **1.0 Mbps** for a download part. The gate is configurable from **500 Kbps (0.5 Mbps) to 10.0 Mbps** in 0.5 Mbps steps; the 500 Kbps floor is an explicit opt-in if 1 Mbps yields too few free proxies. |
| **No fake speed** | Proxies below the gate are rejected immediately. Fallback lanes are direct connections and are always shown in amber as **Direct fallback** — never disguised as proxies. |
| **Written straight into the final file** | Every part is written at its final byte offset with positional file writes. No `.part` copies, no merge step. On Android 10+ the file lands in `Downloads/AmazeDLR` via MediaStore while pending. |
| **Resumable by design** | Completed chunks are persisted. Pause, app restart or a dead proxy picks up from what is already on disk. |
| **A real, custom interface** | Flat Compose UI with hairline borders, a custom mark, empty-state art, live speed graph, per-lane strip and lane-by-lane breakdown — in dark, light or system theme. |

---

## The lane model

```text
┌──────────────────────────────────────────────────────────────────────────┐
│  AMAZE DLR · 8–16 LANES                                                  │
│                                                                          │
│  Lane 01   DIRECT          origin server, always direct                  │
│  Lane 02   SOCKS5 / HTTP   from the free lists, measured ≥ gate on URL   │
│  Lane 03   SOCKS5 / HTTP   from the free lists, measured ≥ gate on URL   │
│  …         …                                                             │
│  Lane N    DIRECT FALLBACK (only if direct fallback is enabled)          │
│            clearly labelled amber — used when free lists come up short   │
└──────────────────────────────────────────────────────────────────────────┘
```

1. **Probe once, directly.** A one-byte `Range: bytes=0-0` request finds the final URL, file name, MIME type, total size and whether the server supports ranges. Redirects are followed.
2. **Multipart only when it is safe.** The file must be at least 1 MiB, have a known size and answer `206 Partial Content`. Small files, unknown-size streams and servers without range support use a resumable single stream.
3. **Read the free proxy lists.** Live HTTP, HTTPS, SOCKS5 and SOCKS4 lists come from [seven projects](#proxy-pool), nearly all from GitHub with a jsDelivr fallback. Private addresses in the lists are ignored. Proxies that worked in the last day go first, those that last before those that are merely fast. Then come the ones that several lists name: in a test of 7,300 addresses, 0.5% of those on one list were good, and 8 to 11% of those on four. HTTPS proxies from Proxifly do best of all and go first. Every kind of proxy gets a share of the tests, and the share shifts towards what works best and is remembered for the next search.
4. **Knock, check, measure.** The app knocks at 100 addresses at a time without sending anything. Those that answer get up to 7 seconds to fetch one byte of your file, because busy proxies start slowly and are often fine afterwards. Then they fetch a real missing part of the file, so the test moves the download forward, and must reach the gate (default **1.0 Mbps**; 500 Kbps is an explicit opt-in floor).
5. **Start at once.** The download does not wait for the search. All lanes download directly, and proxies take lanes over as they are found.
6. **Open as many direct lanes as help.** Many servers limit each connection. The app doubles the number of lanes, measures, and goes on up to 32 while each new one adds speed; otherwise it closes them again and tries later. A proxy must beat the direct lane it replaces, so a server without limits is not slowed down by proxies, and a server that limits each address gets as many as possible.
7. **Replace what fails.** When a proxy breaks, goes silent for 3 seconds, or falls far below its own best or the required speed, its lane takes the next one, preferably from another network. One that had been useful rests for a while and comes back. Three good proxies for every proxy lane are kept at hand and asked again every 45 seconds, so a lane does not get one that has died meanwhile. They are remembered for the next download. While lanes run below 4 Mbps, the app also looks for faster proxies and lets them take the slowest places.
8. **Respect the server.** When a server refuses more connections or asks to wait, the app remembers how many it accepted, stays at that number and waits as asked, up to two minutes, before it tries more.
9. **Lose nothing.** Lanes start far apart in the file and run on from part to part over the same connection. If a connection breaks, only the missing bytes of that part are fetched again. Near the end, idle lanes take over part of the slowest remaining work.

### Chunking and resume

| Property | Behaviour |
|---|---|
| Chunk size | Adaptive, 64 KiB–8 MiB aligned to 64 KiB; targets roughly `fileSize / (lanes × 64)`, usually at least 256 KiB |
| Scheduling | Shared board of missing byte ranges (`PartBoard`), drained by all lanes |
| Chunk writes | Positional writes directly at `chunkIndex × chunkSize` in the destination file |
| Retries | The missing bytes of a broken part return to the queue. Trouble with proxies never fails a download; it fails when no lane received anything for 25 seconds, or for 6 seconds when the server refuses |
| Dead proxy | Replaced by the next one; meanwhile the lane downloads directly, labelled as fallback (if enabled) |
| Pause | In-flight calls are cancelled through a `TransferGuard`; completed parts stay on disk; state is persisted |
| Resume | Trusts only persisted chunks and skips every completed one; proxies are searched again, starting with those that worked before |
| Cancel | Deletes the pending destination file and partial record |

### An honest note about free proxies

Free proxies are volatile, often overloaded and mostly dead. A live spot check during 1.0.1 development found only 2 working proxies among 240 candidates. That is why the gate is enforced rather than fudged, and why most of a scan is spent discarding dead entries quickly.

The scanner is tuned with a simulator that runs the app's real scanning code against modelled proxies (`app/src/test/.../sim`). Looking for 7 proxies at 1 Mbps:

| Simulated situation | 1.0.1 | Now |
|---|---|---|
| Typical | 0.9 found in 72 s | 7.0 found in 7 s |
| Few working proxies | 0.2 found in 71 s | 6.8 found in 13 s |
| Almost nothing works | 0.0 found in 71 s | 3.6 found in 28 s |
| Typical, with proxies saved from earlier | 0.9 found in 72 s | 7.0 found in 4 s |

Whole downloads are simulated too, with proxies that pass the test and then break, hang, slow down or disappear. A 150 MB file:

| Simulated situation | 1.1.0 | Now |
|---|---|---|
| Bad proxies, server limits each address to 4 Mbps | 239 s | 89 s |
| Bad proxies, 1 Mbps per connection | 170 s | 46 s |
| Better proxies, server limits each address to 4 Mbps | 103 s | 63 s |
| Bad proxies, server without limits | 81 s | 43 s |

These are simulations, not field measurements. List sizes and overlap match the live lists; how many proxies work is an assumption. Expect the improvement, not the exact numbers.

One thing was measured with 60 real proxies on 25 December 2026: whether they need a new connection every few seconds. They do not. Of 19 proxies that were fast at first, 16 still ran at 70% of that speed or more after 30 seconds on one connection, and none fell below 35%. A new connection costs about 0.8 seconds, and after roughly eight of them in a short time the test server stopped answering. So the app keeps connections and changes them only when they slow down.

- Proxies slower than the gate (or without clean `206` range support) are **never** used as proxy lanes.
- The default gate is **1.0 Mbps**. If that yields too few proxies on the live lists, you can explicitly lower it to the **500 Kbps** floor in Settings; the app never lowers the gate on its own.
- With **Direct fallback lanes** enabled (the default), lanes without a proxy download directly, and more direct lanes open while they add speed.
- With Direct fallback disabled, the download runs on lane 1 plus only the proxies that actually passed. If none pass, it runs on lane 1 alone.
- Proxies are remembered for 24 hours with the speed they really delivered. Dead and slow ones rest for 15 to 30 minutes; one that a server turned away is only avoided for that server.
- If a link only works from your own address, the app notices, says so, and stops looking for proxies.

If you need guaranteed proxy throughput, free public proxies are the wrong tool — bring a paid proxy/VPN on the device or leave direct fallback on. Amaze DLR will not pretend otherwise.

---

## Features

### Downloading
- **Adaptive multi-lane engine** that starts with 8–16 connections and opens up to 32 while each adds speed.
- **Direct origin lane** plus proxy lanes and clearly labelled direct fallback lanes.
- **Speed gate** configurable from 500 Kbps (0.5 Mbps) to 10.0 Mbps in 0.5 Mbps steps (default **1.0 Mbps**). The 500 Kbps floor is an explicit opt-in, and settings saved by v1.0.0 migrate their old 2.0 Mbps default to 1.0 Mbps.
- **In-place writes** into the final file; no temporary copies or merge step.
- **Queue**: 1–10 downloads at a time, the rest wait in line. **Start later** at a chosen time, also after a restart of the phone.
- **Automatic new attempts** after errors (four, over about 15 minutes) and when the network or Wi-Fi is back. A refusal such as "not found" is final.
- **Speed limit** for all downloads together.
- **Boost** (off by default): uses Wi-Fi and mobile data at the same time, with a limit per day or per month that you set, or **Unlimited** for no cap. Only for files, and never while roaming, on a VPN, or with Data Saver on. It also pauses with battery saver on, unless you allow it there.
- **Only while charging** and **download hours**, for example 11 pm to 6 am. Downloads wait by themselves and go on when the time has come; "Start now" in a waiting one ignores the rule.
- **Checks before it starts**: enough free space, and before a paused download goes on, whether the file behind the link is still the same.
- **Many links at once**, one per line or shared from another app, with number ranges such as `photo[01-20].jpg`.
- **New link for an expired one**: the download continues when the file is the same size.
- **Any folder**, also on the SD card, chosen with Android's folder picker.
- **Copied links** are offered when you open the app. **Text files** with links can be read. **ZIP files** can be unpacked.
- **Hidden downloads** move into the app's private storage and are only listed after the phone's screen lock. They are deleted with the app.
- **Backup** of settings, bookmarks, history and the download list in one file.
- **Rename, checksums (MD5, SHA-1, SHA-256), delete, and sorting into folders** by kind of file.
- **Pause / resume / retry / cancel**, including single-stream resume when the server supports ranges and a clean restart when it does not.
- **Process-restart recovery**: active items load as paused and resume from persisted chunks. The list is replaced in one step, so it survives being interrupted.
- **Starts again when it has to**: if the unfinished file of a paused download was deleted, nothing of it is taken for finished.
- **Foreground service** with `dataSync` type and a partial wake lock, so downloads keep running with the app in the background.
- **Progress notifications** with per-download Pause/Resume/Cancel actions and completion/failure alerts.
- **Wi-Fi-only mode**: new downloads, resumes and restarts wait on metered networks and show a *Waiting* pill.
- **Open and share** completed files through the system chooser (FileProvider on Android 8–9).
- **Share/open with Amaze DLR** from browsers and other apps (`ACTION_SEND` text links, `ACTION_VIEW` http/https links).

### Videos
- **Streams**: HLS (also AES-128 encrypted) and DASH are saved in the chosen quality. The parts come over the same lanes as files, with proxies where they are faster; an interrupted stream continues where it stopped.
- **Separate picture and sound** are joined into one MP4 or WebM file by Android, without encoding anything again, so nothing is lost and it takes seconds.
- **YouTube** videos, shorts and playlists, up to the best quality the phone can join, only the sound, or the subtitles. Read with the [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor).
- **Instagram, TikTok, X, Facebook, Reddit, Vimeo, Dailymotion, Twitch, Pinterest, LinkedIn, Bluesky** and more: share the link of a post with the app, paste it, or tap the green button in the browser. The page is read on your phone by [yt-dlp](https://github.com/yt-dlp/yt-dlp), which gets its own newest version from GitHub once a day while you use it. The app's lanes do the downloading.
- **Any other page**: "Look for the video with yt-dlp" in the browser menu.
- **Posts for logged-in people** use the login of the app's own browser, only when the site asks for one, and only for that site.
- When the usual way to read YouTube fails, yt-dlp is asked as well.
- Live broadcasts and copy-protected (DRM) videos cannot be saved.

### Cloud storage
Paste, share or open a link and choose files. The site is asked again at every start, so downloads continue after an address has expired.
- **MEGA** files and folders, decrypted on the phone while they arrive. Direct lanes only: MEGA counts free downloads per address, and the app does not get around that.
- **Google Drive** files and folders shared with everyone who has the link. Documents, tables and slides come as DOCX, XLSX and PPTX.
- **TeraBox** with your own login, made once in the app's browser.

### Torrents
- **Magnet links and .torrent files** from the browser, another app or the clipboard. Choose the files you want.
- Read with [libtorrent4j](https://github.com/aldenml/libtorrent4j). Files are collected in the app's folder and then moved to your downloads.
- While a torrent downloads, others get parts of it from you, at most 200 KB/s. This ends as soon as it is complete. Torrents do not use the proxies.

### Browser
- **Takes over downloads** from any page, with the browser's login, browser type and referring page, and asks for name and size first.
- **Finds media**: a small script watches what the page and the players embedded in it load, so videos are found even when their address says nothing. Each is listed with quality, length and size.
- **All files on a page** in one list, sorted by kind, with search, a mark on those you already have, and one name with numbers for all of them. Files that a page makes itself can be saved, too.
- **Blocks ads and trackers** with the lists of [uBlock Origin](https://github.com/uBlockOrigin/uAssets) and [EasyList](https://easylist.to), refreshed every three days: requests, leftover boxes, video ads that the lists cover, and windows that turn out to be ads. Can be switched off, also for one site.
- **Pages are not told.** A blocked request gets a harmless answer instead of an error, and hidden boxes report the size they would have had. None of the 35 tricks on the [test page](scripts/ad-test.html) notices the blocker. A site can still find new ways.
- **Hide anything yourself:** tap a part of a page and it stays away. **Cookie banners** can be hidden, too.
- **Clean links:** tracking marks such as `utm_source` are left out when you copy or share a link.
- **Swipe left for bookmarks, right for the overview** of the page's pictures, videos and files, running downloads and all tabs. Both sides can be changed or switched off. The page comes first: carousels, sliders, maps and zoomed pages keep their own swipes. A swipe on the address bar goes to the next tab.
- **Suggestions while typing** from open tabs, bookmarks, history and the link you copied.
- **Tabs with previews and Undo, private tabs, bookmarks in folders, history**, search engines, find in page, desktop version, save as PDF, full screen video.
- **Private tabs** have their own cookies and storage, which are deleted with the last private tab. This needs a current Android System WebView.
- **Logins stay safe**: cookies are sent only to the site they belong to, and a download with a login on an `http://` link does not use proxies at all.
- Pages cannot use camera, microphone or location, and pages with an invalid certificate are not opened.

### Proxy pool
- **Seven live lists** for HTTP, SOCKS5 and SOCKS4: [Proxifly](https://github.com/proxifly/free-proxy-list), [IPLocate](https://github.com/iplocate/free-proxy-list), [Monosans](https://github.com/monosans/proxy-list), [ProxyScrape](https://proxyscrape.com/free-proxy-list), [Databay](https://github.com/databay-labs/free-proxy-list), [hideip.me](https://github.com/zloi-user/hideip.me) and [OpenProxyList](https://github.com/roosterkid/openproxylist). No proxies are bundled or hard-coded.
- **256 KiB real-file Range test** requiring HTTP 206, correct range start, every byte and the configured speed gate (1.0 Mbps default, 500 Kbps opt-in floor).
- **Continuous scanning**, up to 100 knocks, 32 checks and 8 speed tests at a time, with live tested/found progress.
- **Automatic replacement** of failed proxies during a download, with spares from other networks that are checked every 45 seconds.
- **Proxies that last are preferred.** Of 100 good ones followed in a test, 23 still worked after four minutes, and 52 never again. Those that keep working for ten minutes usually go on, so they count three times their speed. One that broke rests for five minutes and may return.
- **Warm-pool re-testing**.
- **Persistent warm pool** (up to 80 entries, kept for 24 hours) in internal app storage.
- **Tamper check for `http://` links**: a proxy whose bytes differ from the real file is rejected.
- **Proxies screen**: one search button with progress, and a card for each fast proxy with protocol, source, country, anonymity, measured speed and time to first byte. How they are chosen is explained in a card that opens on a tap.

### Updates
- The app asks GitHub for a new version when it starts, at most twice a day, and shows what is new. This can be switched off.
- The file is checked against the checksum GitHub lists, and Android only installs it when it is signed with the same key as the installed app.

### Interface
- **Flat theme**: solid surfaces with 1px borders, short motion and status in words, never by colour alone; dark, light and system themes.
- **Find things again**: search by name or site, sort by newest, name or size, and press and hold to choose several downloads and resume, pause, share or delete them together.
- **Downloads screen**: a speed card with graph while something is downloading, status filters, and cards with progress, time left, lane strip and lane-by-lane details. Finished pictures, videos and songs show a small picture, and one tap opens the file.
- **New download sheet**: a field for links with paste, with or without proxies, and test files (10 MB / 100 MB / 1 GB) while the field is empty.
- **Settings screen** with what most people need first, a theme picker and reset.
- **Custom bottom navigation** with active-download count and proxy-ready indicator; back returns to Downloads.
- **All graphics are original**: adaptive launcher icon, in-app brand mark, empty-state illustration, proxy radar, speed graph, lane strips, and the banner above (`docs/banner.svg`).

---

## A quick tour

| Tab / surface | What you can do |
|---|---|
| **Downloads** | Watch the speed, search, sort and filter, open a finished file with one tap, choose several with a long press, pause/resume all, and expand a running one to see every lane. |
| **New download** | Paste or type links, or pick a test file, choose with or without proxies, then start. |
| **Browser** | Open sites, log in, and tap downloads there. Swipe left for bookmarks and right for the overview. Press and hold links and pictures for more. |
| **Proxies** | Run a fresh scan of the live lists, watch live tested/found counters and inspect validated proxies. |
| **Settings** | Share or clear the log, choose 8–16 lanes, 0.5–10 Mbps gate (1.0 Mbps default, 500 Kbps opt-in floor), 100–3000 candidates per scan, direct fallback, Wi-Fi-only, and Dark/Light/System theme. |

A typical test drive:

1. Open Amaze DLR — a notification permission prompt may appear on Android 13+ (needed for completion alerts only).
2. Tap **New download** → **Test · 100 MB** (or paste any direct `http(s)` link).
3. Start it. The card moves from **Probing** → **Downloading** within seconds, with a live lane strip and a line telling how many lanes run on proxies.
4. Expand the card to see each lane's protocol, country, state, throughput and parts written.
5. Pause, resume, or rotate/restart the app — completed parts are preserved.

> Download only what you have the right to. Amaze DLR does not bypass logins, DRM or paywalls; with the browser it uses your own login.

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
│     │  │  │                HttpRangeReader.kt  ProxyListClient.kt  CandidateQueue.kt
│     │  │  │                ProxyScanner.kt  ProxyProber.kt  OkHttpProxyProber.kt  Socks4.kt
│     │  │  ├─ storage/     StorageManager.kt  DownloadStore.kt  SettingsStore.kt
│     │  │  │                ProxyPoolStore.kt
│     │  │  ├─ download/    DownloadManager.kt  DownloadEngine.kt  LaneScheduler.kt
│     │  │  │                PartBoard.kt  ProxyFinder.kt  HttpPartTransport.kt  LanePlanner.kt
│     │  │  │                DownloadControl.kt  DownloadService.kt  DownloadNotifier.kt
│     │  │  ├─ browser/     Browser.kt  BrowserTab.kt  BrowserStore.kt
│     │  │  │                AdFilter.kt  StandIns.kt  PageHelp.kt  MediaFinder.kt
│     │  │  │                PageWatcher.kt  WebAddress.kt  SwipeTracker.kt
│     │  │  │                SavedPages.kt  IconStore.kt  PagePictures.kt
│     │  │  ├─ stream/      StreamFetcher.kt  HlsPlaylist.kt  DashManifest.kt  MediaJoiner.kt …
│     │  │  ├─ sites/       Site.kt  VideoSites.kt  YtDlp.kt  YouTube.kt  Mega.kt  GoogleDrive.kt  TeraBox.kt  FileKey.kt
│     │  │  ├─ torrent/     Torrents.kt  TorrentEngine.kt  TorrentSession.kt
│     │  │  ├─ platform/    DownloadIntents.kt
│     │  │  ├─ update/      AppUpdate.kt  Updater.kt
│     │  │  └─ ui/          AmazeApp.kt  AmazeViewModel.kt  NewDownloadSheet.kt
│     │  │                   browser/  components/  screens/  theme/
│     │  └─ res/            drawable/  mipmap-anydpi-v26/  values/  xml/
│     └─ test/java/com/khalsatorrent/amazedlr/
│        ├─ core/FormatTest.kt
│        ├─ core/ProxyGateTest.kt
│        ├─ network/ProxyListClientTest.kt  CandidateQueueTest.kt  ProxyLabTest.kt
│        ├─ sim/     proxy scan simulator
│        └─ download/LanePlannerTest.kt
├─ docs/
│  ├─ ARCHITECTURE.md  RELEASING.md
│  └─ banner.svg
├─ gradle/libs.versions.toml + wrapper/
├─ build.gradle.kts  settings.gradle.kts  gradle.properties
├─ .github/workflows/  build.yml  app-check.yml  release.yml
├─ scripts/  version.properties  CHANGELOG.md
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

### Releasing a new version

**Actions → Publish → Run workflow** tries the app on a test phone and publishes it. **Actions → Release** publishes without the test phone. See [`docs/RELEASING.md`](docs/RELEASING.md), including the one-time signing key setup.

The repository does not contain a signing key. A local `./gradlew :app:assembleRelease` produces an unsigned APK unless `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` are set. Minification is disabled by default; see `app/proguard-rules.pro` for the keep rules if you enable it.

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
| Tests | JUnit 4 — URL/file-name parsing, Range parsing, chunk math, proxy-gate defaults/sanitisation/migration, proxy list parsing, ad filter rules, candidate ordering, subnet-diverse selection, lane planning, simulated scans, and real-socket tests against local mock proxies |

---

## Permissions & privacy

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Download files, fetch free proxy feeds, detect Wi-Fi/Ethernet for Wi-Fi-only mode |
| `CHANGE_NETWORK_STATE` | Ask Android for mobile data next to Wi-Fi while Boost is on |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Keep active downloads running in a visible foreground notification |
| `POST_NOTIFICATIONS` | Completion, failure and progress notifications on Android 13+ |
| `REQUEST_INSTALL_PACKAGES` | Start the installation of an update of this app after you tap Update |
| `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED` | Start scheduled downloads on time, also after a restart of the phone |
| `WAKE_LOCK` | Keep the CPU alive briefly (up to 6 hours) while downloads run in the background |

- **No accounts, analytics, ads or tracking.** The browser keeps bookmarks, history and cookies on the phone only.
- App data stays on-device: download records, settings and the warm proxy pool are stored in internal app storage. Backups are disabled.
- Files are saved publicly to `Downloads/AmazeDLR` on Android 10+; on Android 8–9 they go to the app-specific external `Android/data/com.khalsatorrent.amazedlr/files/Download/AmazeDLR` folder.
- **Proxy caution:** a proxy lane carries your HTTP request (and for plain `http://` URLs, the response bytes) through a third-party server from a public list. Only use it for content you are comfortable fetching that way. Lane 1 is always direct, and proxies only join after passing the gate. They can be switched off in Settings or for a single download. Prefer HTTPS links. No proxy binary or private proxy service is bundled.
- **Clear-text traffic** is enabled in the manifest because many legitimate direct links are plain `http://`; HTTPS is used automatically whenever the link supports it.

---

## The log

Settings → **Log** keeps a record of every search and lane: which proxies passed, how fast they were, and why each one was dropped. **Share log** sends it as a text file. It is on by default, holds at most 2 MB, and stays on the phone unless you share it. It contains site names and proxy addresses, but no full links or file names.

---

## Known limits

- **No live streams, no DRM.**
- **Boost counts what the app itself uses** and stops before your limit, unless you choose **Unlimited**. Your provider may count slightly differently. It does not speed up MEGA, YouTube or a server that limits each file rather than each address.
- **Torrents** need Android 9 or newer. An interrupted torrent is checked first when it continues, which takes a while for large ones.
- **Video sites change often.** yt-dlp usually follows within days and the app fetches it by itself. YouTube videos for logged-in users only cannot be saved.
- **Pictures** in posts are not saved, only videos and sound.
- **Some sites refuse programs** (Bandcamp, for example). Play the video in the app's browser then; it usually shows up under "files found".
- **Phones with an Intel processor** cannot use the released app since 1.8.1.
- **Google logins** are often refused inside other apps, so files on Google Drive that are only shared with you may not work.
- **TeraBox** changes its site often and sometimes asks to prove that a person is there. Then open the link in the app's browser and use the buttons there.
- **No proxy authentication.** The free lists hold only open proxies; authenticated proxies are not supported.
- **Free-proxy throughput is not guaranteed.** The default 1.0 Mbps gate may legitimately yield zero qualifying proxies; the 500 Kbps floor is available as an explicit opt-in, and direct fallback is the transparent alternative.
- **Android deletes unfinished files after a week.** Apps cannot change that for the Downloads folder. A download that was paused for longer starts again from the beginning.
- **Android 8–9 files are app-specific** and removed when the app is uninstalled. Android 10+ public Downloads copies survive uninstall.
- **Single-stream files without range support cannot resume mid-file**; pausing keeps the partial file, but resuming restarts from byte 0 (the UI says so).
- **Proxy quality is point-in-time.** A proxy that passes at scan time can die seconds later; its lane then gets a new one.
- **After a restart of the phone** scheduled downloads start on their own; those that were running appear paused and continue on tap or **Resume all**.
- **Six hours a day.** Android 15 and newer stop background downloads after six hours a day. They continue when you open the app and resume them.

---

## License

Copyright © 2026 khalsatorrent-droid

Amaze DLR is free software under the **GNU General Public License, version 3 or later**. See [LICENSE](LICENSE). You may use, share and change it; whoever shares a changed version has to share its source code under the same license. Versions up to 1.4.0 were released under the MIT license and stay available under it.

The license changed because the app reads YouTube with the [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) by Team NewPipe, which is licensed under the GPL-3.0-or-later. Other video sites are read by [yt-dlp](https://github.com/yt-dlp/yt-dlp) (Unlicense), which runs through [youtubedl-android](https://github.com/yausername/youtubedl-android) (GPL-3.0). Boost, the way yt-dlp is kept up to date, and several browser features (address suggestions, bookmark folders, site icons, bringing back closed tabs, naming many files at once) follow [Maglev](https://github.com/Kaos599/Maglev) (GPL-3.0). The browser's ad blocking reads the lists of [uBlock Origin](https://github.com/uBlockOrigin/uAssets) and [EasyList](https://easylist.to) (GPL-3.0), which are downloaded and not part of the app. Torrents use [libtorrent](https://libtorrent.org) (BSD) through [libtorrent4j](https://github.com/aldenml/libtorrent4j) (MIT).

Amaze DLR is an independent project. The proxy lists are third-party public resources fetched live at runtime; this repository does not redistribute proxy entries. Inspiration credit: [Tachibana's downloader](https://f-droid.org/packages/com.tachibana.downloader/) for its Material download-manager UX.
