# Amaze DLR — Architecture

This document describes how Amaze DLR keeps **network transport**, **download scheduling**, **destination storage** and **UI** separate, and how a download moves through those layers.

## 1. Layers at a glance

| Layer | Package | Owns | Must not contain |
|---|---|---|---|
| **Core** | `core/` | Serializable models (`DownloadItem`, `LaneInfo`, `ProxyCandidate`, `ProxyScanState`, `AppSettings`), formatting/chunk math (`Format`), the proxy speed-gate rule and settings migration (`ProxyGate`), shared links (`Links`), cancellation contract (`TransferGuard`) | Android networking, file I/O, Compose |
| **Network** | `network/` | OkHttp clients (`NetworkClients`), connectivity (`NetworkMonitor`), metadata probe (`DirectProbe`), validated byte-range streams (`HttpRangeReader`, `RangeSession`), free proxy lists (`ProxyListClient`), proxy speed testing (`ProxyScanner`), filter list download (`FilterLists`) | File writes, chunk queues, download state, Compose |
| **Storage** | `storage/` | Final-file destination (`StorageManager`, `StorageHandle`), JSON record stores (`DownloadStore`, `SettingsStore`, `ProxyPoolStore`) | OkHttp, scheduling, Compose |
| **Scheduling / domain** | `download/` | Queue and state ownership (`DownloadManager`), chunk scheduling (`DownloadEngine`), lane allocation (`LanePlanner`), pause/cancel handle (`DownloadControl`), foreground service (`DownloadService`), notifications (`DownloadNotifier`) | Raw OkHttp `Call`/`Request` construction, raw `FileChannel`/`File` persistence, Compose |
| **Browser** | `browser/` | Tabs and WebViews (`Browser`, `BrowserTab`), bookmarks and history (`BrowserStore`), ad blocking (`AdFilter`, `StandIns`, `PageHelp` and the scripts in `assets/browser`), media detection (`MediaFinder`), address parsing (`WebAddress`). It hands a `DownloadRequest` with the login headers to the UI | Downloading, scheduling, Compose |
| **Streams** | `stream/` | HLS and DASH parsing (`HlsPlaylist`, `DashManifest`), loading and decrypting parts (`StreamFetcher`), joining picture and sound (`MediaJoiner`) | Download state, Compose |
| **Sites** | `sites/` | Readers for sites whose links lead to a page instead of a file (`Site`, `VideoSites`, `YouTube`, `Mega`, `GoogleDrive`, `TeraBox`) and decryption while writing (`FileKey`). They are asked again at every start, because the addresses expire | Download state, Compose |
| **Torrents** | `torrent/` | The shared torrent session (`TorrentSession`), magnet links and .torrent files (`Torrents`, a `Site`), one torrent download (`TorrentEngine`) | Download state, Compose |
| **Platform glue** | `platform/` | Android open/share intents for completed downloads (`DownloadIntents`) | Compose, network |
| **UI** | `ui/`, `MainActivity` | Compose screens/components/theme, `AmazeViewModel`, app shell | Direct file I/O, proxies/OkHttp, persistent stores |

Dependency direction is inward: `ui → download → (network, storage) → core` and `ui → platform → storage → core`. `network` and `storage` do not depend on each other. `download` is the only layer that composes both.

## 2. Contracts at the boundaries

### 2.1 Cancellation: `TransferGuard`

`core/TransferGuard.kt` is the only thing network code knows about scheduling:

```kotlin
interface TransferGuard {
    val shouldStop: Boolean
    fun attach(stop: () -> Unit)
    fun detach(stop: () -> Unit)
}
```

- `DownloadControl` (scheduling) implements it with `paused`, `cancelled` and a concurrent set of in-flight stop handles.
- `DirectProbe.probe(url, guard)` attaches `{ call.cancel() }` before `call.execute()` and detaches it in `finally`. It never imports `DownloadControl`.
- `HttpRangeReader.openRange(...)` / `openStream(...)` attach a stop handle to the call; `RangeSession.close()` detaches it. Pause and cancel abort in-flight socket reads without the network layer knowing why.
- `attach` re-checks `shouldStop` after registering to close the race where pause/cancel lands between the check and registration.

### 2.2 Network → scheduler: `HttpRangeReader` and `RangeSession`

`HttpRangeReader` builds the request and validates the response:

- `Accept-Encoding: identity`, custom user agent, `Accept: */*`.
- `openRange(start, endInclusive)` requires HTTP `206` and a `Content-Range` start that matches the requested start.
- `openStream(rangeStart)` accepts `200` or `206`; single-stream callers inspect `RangeSession.responseCode` to detect a server that ignored `Range` and restarted at byte 0.
- Exposes only `responseCode`, `startOffset`, `expectedBytes`, `read(buffer, offset, length)` and `close()`. No destination information exists in this layer.

`HttpRangeReader.forLane(url, proxy)` chooses the right client: direct or a proxy-configured `OkHttpClient` (`HTTP` via `CONNECT`, `SOCKS5`/`SOCKS4` via Java `Proxy`).

### 2.3 Scheduler → storage: `StorageManager` and `StorageHandle`

`StorageManager.open(item, totalBytes)` returns a `StorageHandle`:

```kotlin
class StorageHandle internal constructor(...) : Closeable {
    val uri: String?
    val localPath: String?
    fun writeAt(buffer: ByteBuffer, position: Long): Int
    fun truncate(size: Long)
    fun finalizeFile()
    fun deleteFile()
    override fun close()
}
```

- All `FileChannel`, `FileOutputStream`, `RandomAccessFile`, MediaStore `ContentValues`, `IS_PENDING`, `Os.ftruncate` and legacy `MediaScannerConnection` logic stays inside `storage/`.
- The engine performs positional writes through `writeAt`, never sees a `FileChannel`, and never opens or closes the destination itself.
- `finalizeFile()` closes the descriptor and clears `IS_PENDING` (Android 10+) or triggers a media scan (Android 8–9).
- `deleteFile()` closes and deletes the pending entry/file, used on cancel.

### 2.4 Persistence stores

| Store | Storage | Caller |
|---|---|---|
| `DownloadStore` | `filesDir/downloads.json` (atomic temp+rename) | `DownloadManager` |
| `SettingsStore` | `amaze_settings` SharedPreferences | `DownloadManager` |
| `ProxyPoolStore` | `filesDir/proxy_pool.json` (atomic temp+rename) | `DownloadManager` |
| `StorageManager` | MediaStore Downloads or app-specific external Downloads | `DownloadEngine` via manager |

`DownloadStore.load()` converts any record that was active at process death into `PAUSED`, recomputes completed bytes from chunk indices, and clears ephemeral speed fields. A damaged entry is skipped, the unreadable file is kept as `downloads.unreadable.json`, and parts of unlisted downloads are not cleaned up then. `DownloadManager` hands every new list to one coroutine that writes it, so taps and lanes never wait for the storage.

`SettingsStore.load()` migrates v1.0.0 settings through `ProxyGate.migrateLegacy`: schema 1 (or a missing `settings_schema`) with the legacy 2.0 Mbps default becomes the 1.0 Mbps default. Schemas before 3 with the old default of 600 candidates per scan get the new default of 1,500. `save()` writes the current schema, so deliberate choices made afterward persist. `ProxyGate.sanitize` snaps the gate to 0.5 Mbps steps and clamps it to the 0.5–10.0 Mbps range.

`ProxyListClient` records each candidate's `source` label, the name of the list. The warm-pool JSON may contain entries saved before this field existed; `ignoreUnknownKeys` plus the default value decodes them as `Proxifly`.

## 3. Scheduling model

### 3.1 `DownloadManager`

Singleton owned by the application process (`DownloadManager.get(context)`). It exposes:

- `StateFlow<List<DownloadItem>> downloads`
- `StateFlow<AppSettings> settings`
- `StateFlow<ProxyScanState> proxyScan`

Commands: `enqueue`, `start`, `pause`, `cancel`, `removeRecord`, `clearCompleted`, `pauseAll`, `resumeAll`, `cancelAllActive`, `scanProxyPool`, `updateSettings`.

It holds a per-item `ActiveJob(job, control)` map; state mutations are serialized through a single lock and persisted at most every 1.2 s during progress updates (immediately on lifecycle transitions). Notification updates are throttled to 0.9 s.

`executeItem` is the orchestration pipeline:

```text
enqueue / start
   │
   ▼
PROBING ── DirectProbe (direct, 1-byte Range) ──► metadata, Range support, size
   │
   ├── small (<1 MiB) / no Range / unknown size ──► QUEUED (single direct lane) ──► single-stream engine
   │
   └── multipart capable
          │
          ▼
       QUEUED ──► DOWNLOADING (DownloadEngine) ◄── proxies ── ProxyFinder ◄── ProxyScanner
          │
          ├── Completed / Paused / Failed / Cancelled
          ▼
       finalize / persist / notify
```

- A multipart download starts at once. `ProxyFinder` runs beside the engine and searches through `ProxyScanner`; one search runs at a time across all downloads. The first search re-tests the warm pool (max 80, kept for 24 h). A proxy that breaks during a download is forgotten.
- `LanePlanner` is a pure mapping from live lane state to the stored and displayed `LaneInfo`. On resume, lane totals are kept and proxies are searched anew.
- Wi-Fi-only gating happens before probe/scan/engine and sets `PAUSED` with a clear "Waiting for Wi-Fi" status message.

### 3.2 `DownloadEngine`

`run()` chooses multipart or single-stream.

**Multipart (`runMultipart`)** connects four pieces. All but the transport are plain scheduling code that the simulator runs in virtual time.

| Piece | Responsibility |
|---|---|
| `PartBoard` | Which bytes are missing and who fetches them |
| `LaneScheduler` | One coroutine per lane: route, failures, replacement |
| `ProxyFinder` (`ProxySupply`) | Keeps tested proxies ready and searches for more |
| `HttpPartTransport` (`PartTransport`) | Copies a range from the network to its place in the file |

- **Pieces.** `PartBoard.next` gives a lane the middle of the largest stretch nobody works on. A request asks for everything up to the next lane (`reach`), and `follow` moves on into the next part over the same connection. When a connection breaks, `giveBack` returns only the bytes still missing. When nothing is left to hand out, an idle lane helps: it takes over a piece that has not moved for 3 seconds, or a share of the slowest piece in proportion to its speed.
- **How many direct lanes.** `tuneDirect` measures the usual lanes for 1.5 seconds after a warm-up of 1 second, opens as many again, and measures again. When each new lane adds at least 40% of what a lane brought before, it goes on, up to 32. Otherwise, or when the server refuses, it closes them and tries 4 more after 15 seconds, then 30 and 60. MEGA downloads stay at the usual number and get no Boost.
- **Direct or proxy.** Lane 0 is always direct. A proxy must beat both the gate and what the direct lane it replaces brings; where the server refuses connections, only the gate. Extra lanes never use proxies. Without direct fallback there is no measurement and lanes wait for proxies. `ProxySupply.wanted` turns proxies off for one download at any time; its lanes then go direct.
- **Dropping a proxy.** At once when the server or proxy answers with an error status, when 2.5 seconds run below half the required speed, or when it is silent for 3 seconds (5 before the first byte). Otherwise after two failures in a row that each delivered less than 512 KB. At below 35% of its own best speed it makes room for a waiting one, or gets a new connection when none is waiting.
- **Resting.** A proxy that went slow or silent after delivering 1 MB or more rests 15 seconds, longer each time and at most four times, and is then ready again.
- **Silent direct lanes** get a new connection after 6 seconds, if other lanes receive something meanwhile.
- **Measuring again.** Every 4 seconds the direct lanes are measured. If they bring much less than proxies have to beat twice in a row, proxies only have to beat the new speed.
- **Swapping.** While the slowest lane runs below 4 Mbps, the finder looks for proxies at least 1.3 times as fast; the slowest lane then trades its proxy.
- **Replacing it.** `take` prefers the fastest ready proxy on a /16 network no other lane uses. The finder first fills the lanes and seven spares, then collects quietly until there are three proxies for every lane. Searches after the first use fewer connections, skip every address already tried, and pause for 15 to 160 seconds when they find nothing. After a download, `restock` fills the stock on unmetered networks.
- **Failing.** Proxies can never fail a download. It fails when no lane received a byte for 25 seconds (6 seconds when the server answers but refuses), or at once when the file cannot be written.
- **Progress.** A 500 ms ticker reports lane state and throughput. Pause aborts all calls through `DownloadControl`; completed parts are kept.

**Boost (`MobileData`)** adds lanes over mobile data, starting with one next to the direct Wi-Fi lane and growing up to 12 per download when each adds speed, numbered after the usual ones.

- `LaneScheduler` sees them through `MobileRoute` and keeps a `Group` for each way out: bytes, open connections, refusals, and how many the server has accepted. `tune` finds the right number of lanes for each group on its own, because a limit per address counts separately for Wi-Fi and mobile data.
- `MobileData` asks Android for the mobile network when a download starts and gives it back 30 seconds after the last one. Its connections use that network's sockets and DNS. All of them end at once when Wi-Fi goes, a VPN or Data Saver starts, battery saver starts (unless `boostInBatterySaver` is on), the phone roams or gets hot, or the user switches Boost off.
- `MobileBudget` hands out the user's limit in pieces of 8 MB before they are used and adds 3% for what the network itself needs, so the limit cannot be passed by connections that are still running.
- A link that is refused over mobile data (401, 403, 404, 410) before it brought a byte is tied to the Wi-Fi address; mobile data is then left out for this download.
- The rules are modelled on the Boost mode of [Maglev](https://github.com/Kaos599/Maglev) (GPL-3.0).

**Servers that refuse.** After 429, 503 or a refused connection the group keeps to the number of connections that were accepted, waits as long as `Retry-After` says (at most 2 minutes), and tries one more later.

**Rules before a start.** `DownloadManager.blocked` checks Wi-Fi only, charging and download hours (`DownloadHours`); `applyRules` runs when one of them changes and starts or holds back downloads. `lookAgain` compares the size on the server before a paused download goes on, and notices a link that now leads to a web page.

**Streams (`StreamEngine`)** run the same `LaneScheduler`, `ProxyFinder` and `LaneMeter` over a `SegmentBoard`. Parts are small files of unknown size, so they are fetched whole and cannot be left half-way (`WorkBoard.divisible`): a lane changes its route between parts. Idle lanes fetch the slowest parts a second time. `SegmentTransport` loads a part into a file, and `SegmentStore` decrypts it and appends it to its track when its turn has come; until then it waits as `part-N`. Playlists and keys always come directly. Proxies are tried on missing parts (`SampleProber`); for http links they must first deliver a part that equals the one loaded directly. Streams of sites with their own reader use six direct lanes.

**Sites read by yt-dlp.** `VideoSites` lists the sites and which of their pages are posts. `YtDlp` runs yt-dlp as a process of its own (`--dump-json`, one line per video) and turns its errors into what they mean for the user. `VideoPage` reduces the answer to one way per picture size, preferring what every phone plays and what needs no joining. A finished file goes to `DownloadEngine`, everything else to `StreamEngine`. YouTube stays gentle: six direct lanes.

- **Staying up to date.** `YtDlp.update` compares the published SHA-256 with the file in use, fetches the new one, runs it once with `--version`, and puts the old one back when that fails. This happens before the first use, once a day after use, and when a page could not be understood (at most once an hour).
- **Logins.** A page is always read without a login first. Only when the site asks for one, the cookies of the app's browser for that site are written to a private file, given to yt-dlp and deleted. Files that need a cookie are loaded directly, never through proxies.

**Single-stream (`runSingle`)**:

- One direct `HttpRangeReader`, one ticker, one blocking copy on `Dispatchers.IO`.
- If `supportsRanges` and `totalBytes` are known, resumes at `downloadedBytes` with `Range: bytes=N-`.
- If the server answers `200` instead of `206`, `StorageHandle.truncate(0)` rewinds the file and counters so the download restarts from byte 0 consistently.
- Pause closes the handle and returns the current offset; cancel deletes the file; completion finalizes and reports the written total.

### 3.3 Adaptive chunking

`Format.computeChunkSize(totalBytes, connections)`:

```text
target   = totalBytes / (connections × 64)
least    = clamp(totalBytes / (connections × 2), 64 KiB, 256 KiB)
clamped  = clamp(target, least, 8 MiB)
aligned  = largest multiple of 64 KiB ≤ clamped and ≥ 64 KiB
result   = min(aligned, max(64 KiB, totalBytes))
```

Only whole parts survive an interruption, so they are small. That costs nothing, because lanes run on from part to part over the same connection. `Format.MIN_MULTIPART_BYTES = 1 MiB` avoids scanning proxies for trivially small files.

## 4. Network layer details

### 4.1 OkHttp profiles (`NetworkClients`)

One shared base client owns the connection pool (64 idle, 60 s) and dispatcher (128 requests, 128 per host). Derived clients vary timeouts and proxies:

| Client | Connect / read / call timeout | Proxy | Retry |
|---|---|---|---|
| `directDownloadClient` | 15 s / 20 s / none | none | on connection failure |
| `directProbeClient` | 15 s / 15 s / 25 s | none | on connection failure |
| `listClient` | 15 s / 30 s / 45 s | none | on connection failure |
| `proxyTestClient` | 4 s / 6 s / 7 s | candidate | off |
| `proxyDownloadClient` | 5 s / 8 s / none | candidate | off |

All clients use HTTP/1.1, because HTTP/2 would squeeze every direct lane into one connection.

### 4.2 Free-proxy feeds (`ProxyListClient`)

- Fetches seven independent lists in parallel, one task per file. Proxies on several of them work far more often, so breadth is worth more than length:
  - **Proxifly:** `proxies/protocols/{http,socks5,socks4}/data.json` from `raw.githubusercontent.com/proxifly/free-proxy-list/main/...`, falling back to `cdn.jsdelivr.net/gh/proxifly/free-proxy-list@main/...`. JSON entries carry protocol, host, port, anonymity, score and geolocation.
  - **IPLocate:** `protocols/{http,socks5,socks4}.txt` from `raw.githubusercontent.com/iplocate/free-proxy-list/main/...`, falling back to `cdn.jsdelivr.net/gh/iplocate/free-proxy-list@main/...`. Plain-text `host:port` lines, refreshed upstream every 30 minutes; entries are labelled `IPLocate` with anonymity `anonymous` because the list provides no per-proxy rating.
  - **Databay, hideip.me, OpenProxyList:** plain text, one file per protocol. hideip.me adds the country.
  - **Monosans, ProxyScrape:** one JSON file each. They tell how quick or how often up a proxy was; the good ones get the score `QUICK`.
- When the first server has not answered after 2.5 seconds, the mirror is asked as well and the first answer counts.
- A failed source/feed is ignored while another feed succeeds; if every feed fails, `lists()` throws so the scanner reports `Feed unavailable`.
- Skips invalid entries and private or reserved addresses, so a list can never point the phone at its own router.
- Emits each list as soon as it arrives and keeps it in memory for 10 minutes.

### 4.3 Finding proxies

| Piece | Responsibility |
|---|---|
| `ProxyBook` | What is known about proxies, shared by all downloads |
| `CandidateQueue` | Which unknown proxy to try next |
| `ProxyScanner` | One search: knock, check, measure |
| `Knocker` | Tests with one thread whether addresses answer |
| `OkHttpProxyProber` | The requests |
| `SampleProber` (download) | Measures on missing parts of the file instead of throwaway data |

**`ProxyBook`** remembers up to 300 working proxies for a day with a running average of the speed they really delivered. One that has worked before is forgotten only after three failures in a row, resting 5 minutes after the first two. A dead proxy rests 30 minutes, a slow one 15, and one that a server refused rests 20 minutes for that server only. Dead ones are only believed once something else has answered, since without a network everything looks dead. A proxy at work is reserved, so two downloads never share it. `worth` ranks them by speed, counted up to three times for those that have worked for ten minutes and half or less for those that failed last time. One that shows a wrong certificate is not asked again for a day.

**`ProxyFinder`** (download) asks the proxies in its reserve again when they have not worked for 45 seconds, and drops the dead ones. When none answers it may be the phone's own network, so then only the second failure counts.

**`CandidateQueue`** groups candidates by protocol, by how many lists they are on (or which, for one), by whether a list calls them quick, and by whether they use port 80 or 443 (mostly ordinary web servers). Groups are picked at random, weighted by the square of their estimated success rate. It starts from measured shares and follows the results of the current search and, at half weight, the ones before it (`ProxyBook.experience`). Hosts are capped at 2 ports and /24 networks at 4 addresses.

**`ProxyScanner`** keeps all state on a single-threaded dispatcher. 100 knocks (1.5 s), 32 checks (`bytes=0-0`, up to 7 s) and 8 speed tests run at a time. Knocking pauses while 64 proxies wait for their check, and checking while 8 wait for their speed test, because the earlier steps would otherwise take the bandwidth away from the tests. Known proxies whose speed is fresh skip the speed test. The gate applies to `ProxyGate.deliveredMbps`: the speed of one download part including the wait for its first byte. `SpeedMeter` lets the second half of a test count when it was faster, because a new connection needs time to reach full speed. A search ends when enough proxies pass, when `shouldStop()` turns true, when candidates run out, or after 45 seconds. A search without a download tests with a public file; when its server does not answer within 4 seconds, another one is used (`poolTest`). When an https server turns away eight working proxies without accepting one, the link is taken to be bound to the phone's address.

**HTTPS proxies (`TlsProxy.kt`).** Android's TLS may write directly to the file descriptor below it, so OkHttp gets a plain local socket whose bytes two threads pass through the TLS connection to the proxy. The proxy's own certificate is not checked. The TLS connection to the file server runs inside and is checked as always; therefore these proxies are only used for https links.

**SOCKS4 (`Socks4.kt`).** OkHttp passes SOCKS proxies an unresolved host name, which Java refuses to send to a SOCKS4 server. The app performs the handshake in its own socket. OkHttp's connection pool ignores the socket factory when comparing addresses, so a per-proxy `Dns` object keeps connections of different proxies apart.

### 4.4 Direct probe (`DirectProbe`)

Sends `Range: bytes=0-0` followed redirects. Metadata precedence:

- File name: `Content-Disposition` (`filename*` preferred, then quoted/bare `filename`) → final URL path segment → `download.bin`, then sanitized and given an extension from MIME.
- MIME: sanitized `Content-Type` → extension lookup.
- Size/Range support: `206` + numeric `Content-Range` total → range-capable; otherwise `200` with `Content-Length` → non-range-capable. `206` without a numeric total is treated as non-range-capable for scheduling safety.

### 4.5 Ad blocking (`browser/`)

- `FilterLists` downloads the lists of uBlock Origin and EasyList every three days. `AdFilter` reads them (about 175,000 rules) and answers three questions: is this request blocked, what is hidden on this page, and which small programs does it need.
- **No page may notice.** A blocked request gets status 200 and a stand-in (`StandIns`, `assets/browser/stand-ins`) that offers the same functions as the real script and does nothing. Hiding uses a style sheet that the page cannot see, and measuring a hidden box returns the size it would have had. The names of the bridge are random and removed from `window`. `page.js` holds this part, `programs.js` the programs that lists call by name (`##+js(...)`).
- Hosts that only count visitors are blocked as requests, but a link through them still opens.
- A window opened by a page stays hidden until its address is known, and is closed unseen when it is an ad.
- Older versions of Android System WebView send the app's name with every request (`X-Requested-With`). This says nothing about ad blocking, and newer versions leave it out.
- `scripts/ad-test.html` tries 35 known ways to find a blocker. `PART=ads py scripts/app-check.py` runs it on an emulator.
### 4.6 Swipes on a page (`browser/`, `ui/browser/`)

- **The page comes first.** `page.js` looks at the first movement of a finger after the page's own listeners. It says `swipe` only when nothing under the finger scrolls aside, no `touch-action` asks for the movement, the page did not keep the event, and the page is not zoomed. Without that word the app does nothing.
- `SwipeFrame` holds the WebView and asks `SwipeTracker`, which has no Android classes and is unit-tested: far enough, more aside than along, no long press, one finger, and not in the strip at the edge that belongs to Android's back gesture.
- **A slow page answers late,** sometimes when a quick finger is almost or already gone. The speed is therefore measured from the first touch, and an answer up to 600 ms late still opens the panel.
- `SideDrawer` is the panel. Its position is only read while drawing, so moving it does not compose anything again.
- The listeners never throw: a page can make up touch events, and would see the error.
- `SavedPages` (folders, search, suggestions) is plain logic. `IconStore` keeps the icons of sites, never those of private tabs. `PagePictures` loads small pictures of what is on the page, only on networks that are not metered.
- `PART=swipes py scripts/app-check.py` tries all of this on an emulator.

## 5. Storage layer details

### 5.1 Android 10+ (API 29+): MediaStore

- Destination collection: `MediaStore.Downloads` on `VOLUME_EXTERNAL_PRIMARY`.
- Relative path: `Download/AmazeDLR/`.
- Insert with `IS_PENDING = 1`; collision-safe display names (`name (1).ext`, …) queried against the same relative path.
- `openFileDescriptor(uri, "rw")` → `FileOutputStream` → `FileChannel`. File length is pre-sized with `Os.ftruncate(fd, totalBytes)` when the total is known, so positional writes land at their final offsets immediately.
- Existing `storageUri` is reused on resume; if it cannot be reopened, a new unique pending file is created.
- `finalizeFile()` sets `IS_PENDING = 0`; cancel deletes the MediaStore row.

### 5.2 Android 8–9 (API 26–28): app-specific external storage

- Directory: `getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)/AmazeDLR` (fallback `filesDir/downloads/AmazeDLR`).
- `RandomAccessFile(file, "rw")`; `setLength(totalBytes)` when known, otherwise truncate to 0.
- Existing `localPath` is reused on resume; otherwise a unique name is chosen (`name (1).ext`, …).
- Finalize closes the file, then calls `MediaScannerConnection.scanFile`.
- `contentUri()` wraps the file with `FileProvider` (`${applicationId}.fileprovider`, paths in `res/xml/file_paths.xml`) so open/share intents can grant read access.

### 5.3 File layout summary

```text
Android 10+ : /storage/emulated/0/Download/AmazeDLR/<name>
Android 8–9 : /storage/emulated/0/Android/data/com.khalsatorrent.amazedlr/files/Download/AmazeDLR/<name>
App records : /data/data/com.khalsatorrent.amazedlr/files/downloads.json
Torrents    : /data/data/com.khalsatorrent.amazedlr/files/torrent-files/<id>/, moved to the downloads when complete
Warm pool   : /data/data/com.khalsatorrent.amazedlr/files/proxy_pool.json
Settings    : SharedPreferences "amaze_settings" → keys "settings_json" + "settings_schema" (3)
```

## 6. Platform integration

- **`DownloadService`** is a foreground service with `foregroundServiceType="dataSync"`. It updates the ongoing notification, acquires a non-reference-counted partial wake lock (6 h cap), and stops itself when no active items remain. Notification actions are forwarded back into `DownloadManager`.
- **`DownloadNotifier`** owns notification channels (`active`, `completed`, `errors`), progress notifications for one or many items (Pause/Resume/Cancel), completion notifications with an Open action, and failure notifications.
  - Notification layer is Android platform glue for the scheduler; its only storage touch is asking `StorageManager` for a content URI when adding the Open action.
- **`DownloadIntents`** (`platform/`) resolves the completed file's content URI through `StorageManager` and builds system Open/Share choosers with `FLAG_GRANT_READ_URI_PERMISSION`. The ViewModel calls it; Compose screens never touch storage or intents directly.
- **`MainActivity`** is edge-to-edge, owns `AmazeViewModel`, and forwards `ACTION_SEND` text and `ACTION_VIEW` links from `onCreate` / `onNewIntent` into `AmazeViewModel.handleIntent`.
- **`AmazeDlrApplication`** creates notification channels at startup.

## 7. UI layer

- `MainActivity` collects `settings` for theme selection and applies the matching `AmazeDlrTheme` (dark / light / system). `AmazeApp` renders the flat background, a custom four-tab bottom bar, snackbar host, and the modal new-download sheet.
- `AmazeViewModel` is the only bridge between Compose and `DownloadManager`/`DownloadIntents`. It converts command results and open/share errors into a buffered `Channel<String>` consumed as snackbars.
- Screens are stateless with respect to persistence: they receive immutable `DownloadItem`/`AppSettings`/`ProxyScanState` values and emit callbacks.
- UI files import only `core` models/formatting/links, `ui` primitives and `ui`/`download` entry points through the ViewModel. They do not import `network`, `storage`, OkHttp, `DownloadEngine`, or `HttpRangeReader`. Shared outbound links live in `core/Links.kt` so the UI never needs a network class just to open the project page.

### Visual system

| Token | Dark | Light |
|---|---|---|
| Canvas | `#060A13` → `#0A1120` aurora/grid overlay | `#EEF3FB` → `#E4ECF9` |
| Card | glass `#151F33` → `#0C1425` | `#FFFFFF` → `#F7FAFF` glass |
| Accent mint | `#5EF2C2` | `#0C9C78` |
| Accent cyan | `#4CC9F0` | `#0A7FB3` |
| Accent violet | `#9385FF` | `#6353E8` |
| Accent amber | `#FFC857` | `#C57C00` |
| Status red | `#FF6B7A` | `#D83A4B` |

Custom Canvas/Compose graphics: `BrandMark` (layered rounded-square mark with the gradient down-arrow + spark), `EmptyDownloadsArt` (stacked download sheets, lane tracks, orbit rings), `ProxyRadar` (animated concentric sweep and blips while scanning), `SpeedGraph` (filled area + stroke), `LaneStrip` (per-lane progress capsules), and launcher/notification vectors. `docs/banner.svg` is the hand-authored README hero.

## 8. Tests

Unit tests avoid Android framework classes and cover pure logic:

- `core/FormatTest` — URL extraction/validation, file-name sanitization, `Content-Disposition` and `Content-Range` parsing, MIME/extension mapping, human-readable formatting (including 500 Kbps / 1.0 Mbps gate labels), adaptive chunk math/coverage, file-kind classification, host parsing.
- `core/ProxyGateTest` — 1.0 Mbps default and 0.5 Mbps opt-in floor, slider step coverage, half-step snapping and clamping, NaN/infinite guards, settings migration that preserves explicit choices, and the delivered-speed rule.
- `network/ProxyListClientTest` — plain-text list parsing and junk rejection.
- `SwipesAndBookmarksTest` — when a finger means a swipe for the app, bookmark folders, suggestions, names for many files.
- `AdFilterTest` — filter rules, exceptions, stand-ins and hiding; with `FILTER_LISTS=<folder>` also against the real lists.
- `network/ProxyBookTest` — remembered speeds, resting, reservations.
- `network/FailuresTest` — short failure reasons that never contain links or addresses.
- `download/PartBoardTest` — byte ranges are assigned exactly once under random failures, take-overs and splits.
- `download/LaneSchedulerTest` — replacement, back-off, patience and the direct-lane measurement with scripted transports.
- `download/DownloadLabTest` — complete downloads over real sockets through proxies that die or hang; the file must be identical.
- `sim/DownloadSimulationTest` — whole downloads in virtual time, compared with 1.1.0. Writes `app/build/reports/download-simulation.md`.
- `network/CandidateQueueTest` — fair sharing between groups, learning from results, merging of lists, host and network caps.
- `network/ProxyLabTest` — the real network code against local mock HTTP, SOCKS5 and SOCKS4 proxies, including stalled, slow and dishonest ones.
- `sim/ProxyScanSimulationTest` — the real `ProxyScanner` in virtual time against modelled proxies, compared with the 1.0.1 algorithm in several situations. Writes `app/build/reports/proxy-simulation.md`.
- `download/LanePlannerTest` — lane labels and states, 8–16 clamping, totals kept on resume.

Instrumented tests are not included; engine behavior is verified by compilation plus unit coverage of the pure planning pieces, and the Build workflow runs all of it for every change.

## 9. The log

`AppLog` (core) is a switchable sink that any layer may write to. `LogStore` (storage) installs it, appends lines on its own thread to two files of at most 1 MB in private storage, and exports them through the FileProvider when the user shares the log. Never log a full link or a file name. `Failures` turns exceptions into short reasons without links or addresses.

## 10. Known architectural trade-offs

- `DownloadManager` is intentionally the single scheduler/orchestrator and is large; it is the only class that knows all layers. Pulling state transitions into a separate reducer would be possible, but the current locked-mutation helpers keep cross-layer races (pause/cancel vs. engine outcome) easy to audit in one file.
- Progress state updates trigger `StateFlow` emissions every 500 ms per active item. JSON persistence is throttled (1.2 s) and notifications are throttled (0.9 s) to keep I/O off the hot path.
