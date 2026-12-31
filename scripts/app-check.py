#!/usr/bin/env python3
"""Uses the app on an emulator the way a person would and fails when something is wrong.

Needs a booted emulator with the debug APK installed. A small web server on this machine
stands in for a website; the emulator reaches it at 10.0.2.2.
"""
import base64, hashlib, http.server, io, json, os, random, re, subprocess, sys, threading, time, zipfile
import xml.etree.ElementTree as ET
import zlib

PACKAGE = "com.khalsatorrent.amazedlr"
SITE = "http://10.0.2.2:8123"
FILE = bytes(range(256)) * 4 * 1024 * 3  # 3 MB
NEWER = "newer.apk"
MEDIA = "test-media"
failures = []


def adb(*args, binary=False):
    out = subprocess.run(["adb", *args], capture_output=True, timeout=90).stdout
    return out if binary else out.decode(errors="replace")


def torrent_file():
    """A torrent of one file that this machine serves over the web."""
    piece = 65536
    hashes = b"".join(hashlib.sha1(FILE[i:i + piece]).digest() for i in range(0, len(FILE), piece))
    text = lambda b: b"%d:%s" % (len(b), b)
    info = b"d6:lengthi%de4:name%s12:piece lengthi%de6:pieces%se" % (len(FILE), text(b"from-torrent.bin"), piece, text(hashes))
    return b"d4:info" + info + b"8:url-list" + text(f"{SITE}/seed/".encode()) + b"e"


def picture(width, height, colour):
    """A PNG with stripes, made by hand."""
    chunk = lambda kind, data: len(data).to_bytes(4, "big") + kind + data + zlib.crc32(kind + data).to_bytes(4, "big")
    light = bytes(min(255, c + 70) for c in colour)
    rows = b"".join(b"\0" + (bytes(colour) if y // 20 % 2 else light) * width for y in range(height))
    head = width.to_bytes(4, "big") + height.to_bytes(4, "big") + bytes([8, 2, 0, 0, 0])
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", head) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


SLOW = random.Random(5).randbytes(60_000_000)


class Slow:
    """A file from a server that gives each connection only 3 Mbps."""
    lock = threading.Lock()
    now = most = 0

    @classmethod
    def serve(cls, site):
        wanted = re.match(r"bytes=(\d+)-(\d*)", site.headers.get("Range", ""))
        start, end = (int(wanted[1]), int(wanted[2] or len(SLOW) - 1)) if wanted else (0, len(SLOW) - 1)
        with cls.lock:
            cls.now += 1
            cls.most = max(cls.most, cls.now)
        try:
            site.send_response(206 if wanted else 200)
            site.send_header("Content-Type", "application/octet-stream")
            site.send_header("Accept-Ranges", "bytes")
            if wanted:
                site.send_header("Content-Range", f"bytes {start}-{end}/{len(SLOW)}")
            site.send_header("Content-Length", str(end - start + 1))
            site.end_headers()
            at = start
            due = time.time()
            # One of them is slow enough to be paused on the way, however many lanes there are.
            step = 5_000 if "lost" in site.path else 37_500
            while site.command != "HEAD" and at <= end:
                site.wfile.write(SLOW[at:min(at + step, end + 1)])
                at += step
                due += 0.1
                time.sleep(max(0.0, due - time.time()))
        except OSError:
            site.close_connection = True
        finally:
            with cls.lock:
                cls.now -= 1


class Site(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/":
            page = b"""<html><head><title>Test site</title><meta name=viewport content='width=device-width'></head>
            <body style='font-size:22px'><h1>Hello from the test site</h1>
            <p><a href='/get'>Fetch the report</a></p><p><a href='/second' target='_blank'>Second page</a></p>
            <video src='/holiday-clip.mp4' controls width=200></video></body></html>"""
            return self.reply(200, page, {"Content-Type": "text/html", "Set-Cookie": "session=abc; Path=/"})
        if path == "/second":
            return self.reply(200, b"<html><title>Second</title><h1>Second page here</h1></html>", {"Content-Type": "text/html"})
        if path == "/get" and "session=abc" not in self.headers.get("Cookie", ""):
            return self.reply(403, b"login first", {"Content-Type": "text/plain"})
        if path in ("/get", "/holiday-clip.mp4"):
            head = {"Content-Type": "application/octet-stream" if path == "/get" else "video/mp4", "Accept-Ranges": "bytes"}
            if path == "/get":
                head["Content-Disposition"] = 'attachment; filename="report-2026.bin"'
            wanted = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
            if not wanted:
                return self.reply(200, FILE, head)
            start, end = int(wanted[1]), int(wanted[2] or len(FILE) - 1)
            head["Content-Range"] = f"bytes {start}-{end}/{len(FILE)}"
            return self.reply(206, FILE[start:end + 1], head)
        if path == "/ad-test":
            here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ad-test.html")
            return self.reply(200, open(here, "rb").read(), {"Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store"})
        if path == "/ads.js":
            return self.reply(200, b"window.canRunAds = true;", {"Content-Type": "application/javascript"})
        if path == "/headers":
            return self.reply(200, json.dumps(dict(self.headers)).encode(), {"Content-Type": "application/json", "Cache-Control": "no-store"})
        if path == "/windows":
            ad = "https://www.popads.net/go"
            return self.reply(200, f"""<html><head><title>Windows</title><meta name=viewport content='width=device-width'></head><body style='font-size:24px'>
            <h1>Windows page</h1><p><button onclick="window.open('{ad}')">Ad window</button></p><p><button onclick="location='{ad}'">Ad instead</button></p>
            <p><button onclick="window.open('/second')">Real window</button></p><section class=around><div class=noisy style='background:#fc0;padding:20px'><b>Noisy box</b></div></section><p>Below the box</p></body></html>""".encode(), {"Content-Type": "text/html"})
        if path == "/swipes":
            photos = "".join(f"<img src='/photo/{n}.png' width=300 height=200>" for n in range(1, 5))
            return self.reply(200, f"""<html><head><title>Swipe page</title><meta name=viewport content='width=device-width'><link rel=icon href='/icon.png'></head>
            <body style='font-size:22px'><p style='padding:20px 0'>Plain text to read</p>
            <div style='overflow-x:auto;white-space:nowrap;height:90px'><b>Scrolls aside</b><span style='display:inline-block;width:1500px'>&nbsp;</span></div>
            <div style='touch-action:pan-y;background:#ddd;padding:24px 0'>Moved by a script</div>
            <div id=kept style='background:#cde;padding:24px 0'>Keeps its touches</div>
            <div style='overflow:hidden;white-space:nowrap;background:#edc;padding:24px 0'>Cut off aside<span style='display:inline-block;width:900px'>&nbsp;</span></div>
            <p><a href='/books/one.pdf'>A book</a></p>{photos}<p style='height:1500px'>The long rest</p>
            <script>document.getElementById('kept').addEventListener('touchmove', function (e) {{ e.preventDefault() }}, {{passive: false}});
            window.onerror = function () {{ document.title = 'An error was seen' }};
            window.dispatchEvent(new Event('touchstart')); window.dispatchEvent(new Event('touchmove'));</script></body></html>""".encode(), {"Content-Type": "text/html"})
        if path == "/icon.png":
            return self.reply(200, picture(64, 64, (20, 110, 160)), {"Content-Type": "image/png"})
        if path.startswith("/photo/"):
            number = int(re.search(r"\d+", path)[0])
            return self.reply(200, picture(600, 400, (40 * number, 90, 200 - 40 * number)), {"Content-Type": "image/png"})
        if path == "/player":
            return self.reply(200, b"<html><head><title>Two films</title></head><body><h1>Film page</h1><iframe src='/embed' width=300 height=200></iframe></body></html>", {"Content-Type": "text/html"})
        if path == "/embed":
            # As many players do: the address says nothing, and only this page may load the stream.
            return self.reply(200, b"<html><body>player<script>fetch('/media/hls/list').then(r=>r.text());"
                              b"var x=new XMLHttpRequest();x.open('GET','/media/dash/manifest.mpd');x.send()</script></body></html>", {"Content-Type": "text/html"})
        if path.startswith("/media/") and ".." not in path:
            if not self.headers.get("Referer", "").startswith(SITE + "/"):
                return self.reply(403, b"not from here", {"Content-Type": "text/plain"})
            file = os.path.join(MEDIA, path[len("/media/"):])
            if os.path.isfile(file):
                return self.reply(200, open(file, "rb").read(), {"Content-Type": "text/plain"})
        if path in ("/slow/big.bin", "/slow/boosted.bin", "/slow/patient.bin", "/slow/nightly.bin", "/slow/lost.bin"):
            return Slow.serve(self)
        if path == "/files":
            return self.reply(200, b"<html><head><title>Files</title><meta name=viewport content='width=device-width'></head><body style='font-size:22px'><p><a href='/small.torrent'>Small torrent</a></p>"
                              b"<p><a href='/books/one.pdf'>One</a> <a href='/books/two.pdf'>Two</a> <a href='/pack.zip'>Pack</a> <a href='/second'>No file</a></p><p><button onclick='make()'>Make a file</button> <button onclick='copy()'>Copy a link</button></p><script>function copy(){var i=document.createElement(\"input\");i.value=location.origin+\"/books/copied.pdf\";document.body.appendChild(i);i.select();document.execCommand(\"copy\");i.remove()}function make(){var a=document.createElement(\"a\");"
                              b"a.href=URL.createObjectURL(new Blob([\"made here \".repeat(200000)],{type:\"text/plain\"}));a.download=\"made.txt\";a.click();URL.revokeObjectURL(a.href)}</script></body></html>", {"Content-Type": "text/html"})
        if path == "/small.torrent":
            return self.reply(200, torrent_file(), {"Content-Type": "application/x-bittorrent"})
        if path.startswith("/seed/"):
            wanted = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
            start, end = (int(wanted[1]), int(wanted[2] or len(FILE) - 1)) if wanted else (0, len(FILE) - 1)
            head = {"Content-Type": "application/octet-stream", "Content-Range": f"bytes {start}-{end}/{len(FILE)}"}
            return self.reply(206 if wanted else 200, FILE[start:end + 1], head)
        if path == "/pack.zip":
            out = io.BytesIO()
            with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as pack:
                pack.writestr("notes/first.txt", "first")
                pack.writestr("../../outside.txt", "must stay inside")
            return self.reply(200, out.getvalue(), {"Content-Type": "application/zip"})
        if path.startswith("/books/"):
            return self.reply(200, b"%PDF-1.4 " + path.encode() * 50, {"Content-Type": "application/pdf"})
        if path == "/latest.json":
            size, digest = os.path.getsize(NEWER), hashlib.sha256(open(NEWER, "rb").read()).hexdigest()
            answer = {"tag_name": "v99.0.0", "body": "**Better.** Now with:\r\n\r\n- A newer version\r\n\r\n---\r\nfooter",
                      "assets": [{"name": "app.apk", "browser_download_url": f"{SITE}/app.apk", "size": size, "digest": f"sha256:{digest}"}]}
            return self.reply(200, json.dumps(answer).encode(), {"Content-Type": "application/json"})
        if path == "/app.apk":
            return self.reply(200, open(NEWER, "rb").read(), {"Content-Type": "application/octet-stream"})
        self.reply(404, b"", {})

    def do_HEAD(self):
        self.do_GET()

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if self.path == "/report":
            Site.noticed = json.loads(body)
        self.reply(200, b"", {})

    noticed = None

    def reply(self, code, body, head):
        try:
            self.send_response(code)
            for name, value in head.items():
                self.send_header(name, value)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)
        except OSError:
            pass

    def log_message(self, *_):
        pass


def nodes():
    for _ in range(4):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        text = adb("shell", "cat", "/sdcard/ui.xml")
        try:
            return [n.attrib for n in ET.fromstring(text[text.index("<"):]).iter("node")]
        except (ValueError, ET.ParseError):
            time.sleep(1)
    return []


def find(what):
    for node in nodes():
        if re.search(what, node.get("text", "")) or re.search(what, node.get("content-desc", "")):
            return node
    return None


def wait(what, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        node = find(what)
        if node:
            return node
        time.sleep(0.7)
    return None


def see(what, seconds=20):
    node = wait(what, seconds)
    print(("ok      " if node else "MISSING ") + what, flush=True)
    if not node:
        failures.append(what)
        print("   on screen: " + " | ".join(filter(None, (n.get("text") or n.get("content-desc") for n in nodes())))[:900])
        shot("missing")
    return node


def tap(what, seconds=20, long=False):
    node = see(what, seconds)
    if node:
        press(node, long)


def press(node, long=False):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
    x, y = str((x1 + x2) // 2), str((y1 + y2) // 2)
    adb("shell", "input", "swipe", x, y, x, y, "900") if long else adb("shell", "input", "tap", x, y)
    time.sleep(1.2)


def go(address):
    tap("Web address")
    adb("shell", "input", "text", address)
    adb("shell", "input", "keyevent", "ENTER")
    time.sleep(2)


def shot(name):
    """Prints a small screenshot into the log, or saves it in the folder SHOTS."""
    if os.environ.get("SHOTS"):
        with open(os.path.join(os.environ["SHOTS"], name + ".png"), "wb") as out:
            out.write(adb("exec-out", "screencap", "-p", binary=True))
        return
    try:
        from PIL import Image
        picture = Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", binary=True))).convert("RGB")
        picture.thumbnail((330, 760))
        out = io.BytesIO()
        picture.save(out, "JPEG", quality=62)
        print(f"SCREENSHOT {name} {base64.b64encode(out.getvalue()).decode()}", flush=True)
    except Exception as error:
        print(f"no screenshot {name}: {error}")


def crashed():
    log = adb("logcat", "-d", "-b", "crash")
    if PACKAGE in log:
        failures.append("the app crashed")
        print("CRASH\n" + log[:6000])


def applog():
    return adb("shell", "run-as", PACKAGE, "sh", "-c", "'cat files/log/*'").splitlines()


def mobile_state():
    """What Android says about mobile data."""
    print("   mobile data on: " + adb("shell", "settings", "get", "global", "mobile_data").strip())
    for line in adb("shell", "dumpsys", "connectivity").splitlines():
        if "CELLULAR" in line and ("NetworkAgentInfo" in line or PACKAGE in line):
            print("   " + line.strip()[:420])


def boost():
    """Wi-Fi and mobile data together, with battery saver on. The emulator has both."""
    print("   networks: " + " ".join(re.findall(r"type: \w+", adb("shell", "dumpsys", "connectivity", "networks")))[:200])
    tap("^Settings$")
    scroll_to("Wi-Fi and mobile data together")
    tap("Wi-Fi and mobile data together")
    # The rest of the card is further down.
    adb("shell", "input", "swipe", "500", "1500", "500", "900", "400")
    time.sleep(1)
    see("Mobile data limit")
    see("Starts with the next download|Using Wi-Fi")
    adb("shell", "dumpsys", "battery", "unplug")  # there is no battery saver while the phone charges
    adb("shell", "cmd", "power", "set-mode", "1")
    see("Paused by battery saver")
    shot("boost-battery-saver")
    tap("Also with battery saver on")
    see("Starts with the next download")
    shot("boost")
    Slow.most = 0
    began = time.time()
    send(SITE + "/slow/boosted.bin")
    time.sleep(12)
    shot("boosting")
    mobile_state()
    while time.time() - began < 150 and "boosted.bin" not in adb("shell", "ls", "/sdcard/Download/AmazeDLR/"):
        time.sleep(1)
    print(f"   60 MB with Boost: {time.time() - began:.0f} s, up to {Slow.most} connections")
    if hashlib.sha1(adb("exec-out", "cat", "/sdcard/Download/AmazeDLR/boosted.bin", binary=True)).digest() != hashlib.sha1(SLOW).digest():
        failures.append("the file over Wi-Fi and mobile data was not saved correctly")
    log = [line for line in applog() if "boost" in line.lower() or "obile" in line]
    print("   " + "\n   ".join(line[:220] for line in log[-14:]))
    if not any("uses mobile data" in line for line in log):
        failures.append("mobile data was not used")
    if adb("shell", "settings", "get", "global", "low_power").strip() != "1":
        failures.append("battery saver was not on during the download")
    adb("shell", "cmd", "power", "set-mode", "0")
    adb("shell", "dumpsys", "battery", "reset")
    tap("^Settings$")
    scroll_to("Used today|used today")
    see("Used today|used today")
    shot("boost-used")
    # The switch is above what was just looked at.
    for _ in range(4):
        if find("Wi-Fi and mobile data together"):
            break
        adb("shell", "input", "swipe", "500", "900", "500", "1500", "400")
        time.sleep(1)
    tap("Wi-Fi and mobile data together")


def charging():
    """Only while charging: a download waits, starts with the cable, stops without it, and "Start now" overrules it."""
    saved = lambda: "patient.bin" in adb("shell", "ls", "/sdcard/Download/AmazeDLR/")
    adb("shell", "dumpsys", "battery", "unplug")
    tap("^Settings$")
    scroll_to("Only while charging")
    tap("Only while charging")
    send(SITE + "/slow/patient.bin")
    time.sleep(3)
    tap("^Downloads$")
    see("Starts when the phone charges")
    shot("waits-for-charging")
    adb("shell", "dumpsys", "battery", "set", "ac", "1")
    time.sleep(8)
    if Slow.now < 1:
        failures.append("plugging in did not start the download")
    adb("shell", "dumpsys", "battery", "unplug")
    see("Starts when the phone charges", 30)
    if saved() or Slow.now > 0:
        failures.append("unplugging did not stop the download")
    tap("^Start now$")
    end = time.time() + 150
    while time.time() < end and not saved():
        time.sleep(1)
    print(f"   Start now without a charger: {'saved' if saved() else 'not saved'}")
    if hashlib.sha1(adb("exec-out", "cat", "/sdcard/Download/AmazeDLR/patient.bin", binary=True)).digest() != hashlib.sha1(SLOW).digest():
        failures.append("the interrupted download was not saved correctly")
    adb("shell", "dumpsys", "battery", "reset")
    tap("^Settings$")
    scroll_to("Only while charging")
    tap("Only while charging")


def streams():
    """Saves an HLS and a DASH stream that an embedded player loads."""
    tap("^Browser$")
    go(SITE + "/player")
    see("Film page", 30)
    see("2 files found", 30)
    for label, size in (("180p", "HLS"), ("Video stream", "DASH")):
        tap("2 files found")
        time.sleep(3)
        shot("streams-" + size)
        rows = [n for n in nodes() if re.search("Video stream · ", n.get("text", ""))]
        print("   " + " | ".join(n["text"] for n in rows))
        wanted = [n for n in rows if ("180p to 360p" in n["text"]) == (size == "HLS")]
        if not wanted:
            failures.append(size + " stream was not described")
            adb("shell", "input", "keyevent", "BACK")
            continue
        press(wanted[0])
        see("Download this file\\?")
        if size == "HLS":
            tap("^180p$")
        shot("quality-" + size)
        tap("^Download$")
        time.sleep(2)
    tap("^Downloads$")
    time.sleep(12)
    shot("streams-done")
    adb("shell", "rm", "-rf", "/data/local/tmp/check")
    names = [n for n in adb("shell", "ls", "/sdcard/Download/AmazeDLR/").splitlines() if n.startswith("Two films")]
    print("   saved: " + ", ".join(names))
    heights = []
    for name in names:
        adb("pull", f"/sdcard/Download/AmazeDLR/{name}", "check.mp4")
        info = json.loads(subprocess.run(["ffprobe", "-v", "error", "-of", "json", "-show_entries", "stream=codec_type,codec_name,height,duration", "check.mp4"],
                                         capture_output=True, text=True).stdout or "{}").get("streams", [])
        print(f"   {name}: " + ", ".join(f"{s.get('codec_name')} {s.get('height', '')} {s.get('duration')}s" for s in info))
        if any(not s.get("codec_name") for s in info):
            data = open("check.mp4", "rb").read()
            at = data.find(b"moov") - 4
            print(f"MOOV {base64.b64encode(data[at:at + int.from_bytes(data[at:at + 4], 'big')]).decode()}")
            print(subprocess.run(["ffprobe", "-hide_banner", "check.mp4"], capture_output=True, text=True).stderr)
            failures.append(f"{name} has a track without a known format")
        broken = subprocess.run(["ffmpeg", "-v", "error", "-i", "check.mp4", "-f", "null", "-"], capture_output=True, text=True).stderr
        if broken:
            print("   " + broken[:500])
        kinds = {s["codec_type"] for s in info}
        if kinds != {"video", "audio"} or any(abs(float(s["duration"]) - 9) > 0.5 for s in info):
            failures.append(f"{name} is not complete")
        heights += [s["height"] for s in info if "height" in s]
    if sorted(heights) != [180, 270]:
        failures.append(f"expected pictures 180 and 270 lines high, got {heights}")


def files():
    """Takes several files from a page, unpacks one, and downloads a torrent."""
    tap("^Browser$")
    go(SITE + "/files")
    see("Small torrent", 30)
    tap("Browser menu")
    tap("All files on this page")
    see("one.pdf")
    shot("page-files")
    tap("Choose all")
    tap("^Download \\d files$")
    time.sleep(3)
    tap("Make a file")
    see("Saved: made.txt")
    if adb("shell", "cat", "/sdcard/Download/AmazeDLR/made.txt") != "made here " * 200000:
        failures.append("the file made by the page was not saved correctly")
    tap("Small torrent")
    see("from-torrent.bin", 30)
    shot("torrent")
    tap("^Download 1 file")
    time.sleep(3)
    tap("^Downloads$")
    see("from-torrent.bin")
    for _ in range(30):
        if "from-torrent.bin" in adb("shell", "ls", "/sdcard/Download/AmazeDLR/") and not find("Looking for|Connected to|Saving|Checking"):
            break
        time.sleep(2)
    shot("files-done")
    if hashlib.sha1(adb("exec-out", "cat", "/sdcard/Download/AmazeDLR/from-torrent.bin", binary=True)).digest() != hashlib.sha1(FILE).digest():
        failures.append("the torrent was not saved correctly")
        print("   " + words())
    for name in ("one.pdf", "two.pdf", "pack.zip"):
        if name not in adb("shell", "ls", "/sdcard/Download/AmazeDLR/"):
            failures.append(name + " is missing")
    for _ in range(6):
        if find("More for pack.zip"):
            break
        adb("shell", "input", "swipe", "500", "1700", "500", "900", "300")
        time.sleep(1)
    tap("More for pack.zip")
    tap("^Unpack$")
    time.sleep(3)
    listing = adb("shell", "find", "/sdcard/Download", "-name", "'*.txt'")
    print("   unpacked: " + listing.replace("\n", " "))
    if "AmazeDLR/pack/notes/first.txt" not in listing or "AmazeDLR/pack/outside.txt" not in listing:
        failures.append("the archive was not unpacked correctly")


def lanes():
    """A server that is slow per connection: more lanes have to open, and proxies can be switched off."""
    tap("^Downloads$")
    tap("New download")
    see("With proxies")
    tap("Without proxies")
    see("Only direct connections")
    shot("new-download")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)
    tap("^Settings$")
    scroll_to("^Use proxies$")
    see("^Use proxies$")
    shot("settings-lanes")
    began = time.time()
    send(SITE + "/slow/big.bin")
    time.sleep(12)
    # Android cannot list what is on a screen that never stands still, so there are only pictures until it is done.
    shot("lanes")
    while time.time() - began < 150 and "big.bin" not in adb("shell", "ls", "/sdcard/Download/AmazeDLR/"):
        time.sleep(1)
    print(f"   60 MB at 3 Mbps per connection: {time.time() - began:.0f} s, up to {Slow.most} connections (8 would take 20 s, 1 would take 160 s)")
    tap("^Downloads$")
    tap("More for big.bin")
    shot("lanes-done")
    adb("shell", "input", "keyevent", "BACK")
    if hashlib.sha1(adb("exec-out", "cat", "/sdcard/Download/AmazeDLR/big.bin", binary=True)).digest() != hashlib.sha1(SLOW).digest():
        failures.append("the file over many lanes was not saved correctly")
    if Slow.most <= 9:
        failures.append("no extra lanes were opened")


def scroll_to(what):
    """Looks further down, and then further up: a screen opens where it was left."""
    for start, end in (("1700", "700"), ("800", "1900")):
        before = None
        for _ in range(12):
            if find(what):
                return
            seen = words()
            if seen == before:
                break
            before = seen
            adb("shell", "input", "swipe", "500", start, "500", end, "300")
            time.sleep(1)


def ads():
    """Ads go away, and a page that looks for an ad blocker finds none. The filter lists come from the internet."""
    adb("reverse", "tcp:8123", "tcp:8123")
    site = "http://site.localhost:8123"
    tap("^Browser$")
    time.sleep(int(os.environ.get("LISTS", "30")))  # they are fetched when the browser is first shown
    go(site + "/ad-test")
    see("No trick noticed the blocker", 60)
    shot("ad-test")
    for row in Site.noticed or []:
        if not row["clean"]:
            print("   noticed: " + row["name"] + "  " + row["detail"])
            failures.append("noticed: " + row["name"])
    see("The article itself")
    for ad in ("ADVERTISEMENT", "AD SLOT"):
        if find(ad):
            failures.append(ad + " is shown")

    go(site + "/windows")
    see("Windows page")
    tap("Ad window")
    time.sleep(3)
    see("Windows page")
    if find("^2$"):
        failures.append("an ad window was opened")
    tap("Ad instead")
    see("Stopped this page from opening an ad", 8)
    see("Windows page")
    tap("Real window")
    see("Second page here", 20)
    adb("shell", "input", "keyevent", "BACK")
    see("Windows page")

    tap("Browser menu")
    tap("Hide something on this page")
    see("Tap what you want to hide")
    tap("Noisy box")
    see("Hide the marked part")
    shot("picking")
    tap("^Bigger$")
    tap("^Hide$")
    see("Hidden, also next time")
    for again in (False, True):
        if again:
            go(site + "/windows")
            see("Below the box")
        if find("Noisy box"):
            failures.append("the box is still shown" + (" the next time" if again else ""))
    tap("Browser menu")
    tap("Show what you hid here")
    if not wait("Noisy box", 10):
        # Android's list of what is on a page is sometimes older than the page.
        go(site + "/windows")
    see("Noisy box")


def swipe_on(what, way, dx=520, ms=180):
    """Moves a finger to the side on something. The middle of the screen, away from Android's back gesture."""
    node = find(what)
    if not node:
        failures.append("nothing to swipe on: " + what)
        return
    y = sum(map(int, re.findall(r"\d+", node["bounds"])[1::2])) // 2
    adb("shell", "input", "swipe", str(540 - way * dx // 2), str(y), str(540 + way * dx // 2), str(y), str(ms))
    time.sleep(1.3)


def absent(what, why):
    gone = not find(what)
    print(("ok      " if gone else "WRONG   ") + why, flush=True)
    if not gone:
        failures.append(why)
        shot("wrong")
        adb("shell", "input", "keyevent", "BACK")
        time.sleep(1)


def swipes():
    """Panels beside the page, and pages that keep a swipe for themselves."""
    LEFT, RIGHT = -1, 1
    tap("^Browser$")
    see("Swipe left for bookmarks")
    swipe_on("Browse and download", LEFT)
    see("No bookmarks yet|Search bookmarks|^Bookmarks$")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)
    see("Browse and download")

    go(SITE + "/swipes")
    see("Plain text to read", 40)
    absent("An error was seen", "the page sees no error")
    time.sleep(2)
    for text, why in (("Scrolls aside", "a carousel keeps its swipe"), ("Moved by a script", "a slider keeps its swipe"),
                      ("Keeps its touches", "a page that takes the touch keeps it"), ("Cut off aside", "a hidden carousel keeps its swipe")):
        for way in (LEFT, RIGHT):
            swipe_on(text, way)
            absent("^Close the panel$", why)
    adb("shell", "input", "swipe", "540", "1500", "500", "900", "200")
    absent("^Close the panel$", "scrolling opens nothing")
    adb("shell", "input", "swipe", "500", "700", "540", "1900", "200")
    time.sleep(1)

    swipe_on("Plain text to read", LEFT)
    tap("^Save this page$")
    see("This page is saved")
    shot("bookmarks")
    tap("^Change Swipe page$")
    tap("^Folder$|^None$")
    adb("shell", "input", "text", "Trips")
    tap("^Save$")
    tap("^Trips$")
    see("^Swipe page$")
    shot("folder")
    adb("shell", "input", "keyevent", "BACK")
    see("^Bookmarks$")
    # Longer than the others: when the app is busy for a moment, "input" leaves out the rest of a short movement.
    swipe_on("^Bookmarks$", RIGHT, ms=500)
    absent("^Close the panel$", "the panel is pushed away with a finger")

    swipe_on("Plain text to read", RIGHT)
    see("^Overview$")
    see("Save 4 pictures")
    see("^1 tab$")
    time.sleep(2)
    shot("overview")
    tap("All 5 files")
    tap("^Choose all$")
    tap("One name for all")
    adb("shell", "input", "text", "Goa")
    time.sleep(2)
    see("^Download 5 files$")  # above the keyboard
    shot("files")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)
    tap("^Download 5 files$")
    see("Download started: 5", 8)
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)

    tap("Browser menu")
    tap("^New tab$")
    see("^Trips$|^Swipe page$")  # a tile on the start page
    shot("start-page")
    go(SITE + "/second")
    see("Second page here")
    swipe_on("Web address", RIGHT, 400)
    see("Plain text to read")
    swipe_on("Web address", LEFT, 400)
    see("Second page here")
    swipe_on("Second page here", RIGHT)
    see("^2 tabs$")
    time.sleep(1)
    shot("tabs")
    tap("^Close tab$")
    see("^1 tab$")
    tap("^Undo$")
    see("^2 tabs$")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)

    tap("Web address")
    adb("shell", "input", "text", "swi")
    see("^Open tab$|^Bookmark$")
    shot("suggestions")
    tap("^Swipe page$")
    see("Plain text to read")

    tap("Browser menu")
    scroll_to("Browser settings")
    tap("Browser settings")
    scroll_to("Swipe right on a page")
    shot("swipe-settings")
    tap("^Nothing$")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)
    swipe_on("Plain text to read", LEFT)
    absent("^Close the panel$", "a swipe that is switched off does nothing")
    names = adb("shell", "ls", "/sdcard/Download/AmazeDLR/")
    for name in ("Goa 01", "Goa 05"):
        if name not in names:
            failures.append("missing file: " + name)
    print(names)


def private_things():
    """Hides a file, copies a link, saves elsewhere, and makes a backup. Uses Android's own windows as well."""
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
    tap("^Browser$")
    go(SITE + "/files")
    tap("Copy a link")
    adb("shell", "input", "keyevent", "HOME")
    time.sleep(2)
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
    see("Download the copied link")
    shot("copied")
    tap("^Download$")
    time.sleep(3)

    tap("^Downloads$")
    scroll_to("More for copied.pdf")
    tap("More for copied.pdf")
    tap("^Hide$")
    see("Hidden. Find it")
    if "copied.pdf" in adb("shell", "ls", "/sdcard/Download/AmazeDLR/") or find("More for copied.pdf"):
        failures.append("the file is not hidden")
    adb("shell", "locksettings", "set-pin", "1234")
    tap("^Settings$")
    scroll_to("Open hidden downloads")
    tap("Open hidden downloads")
    time.sleep(3)
    shot("unlock")
    adb("shell", "input", "text", "1234")
    adb("shell", "input", "keyevent", "ENTER")
    see("^Hidden downloads$")
    see("copied.pdf")
    shot("hidden")
    tap("More for copied.pdf")
    tap("Show again")
    time.sleep(3)
    if "copied.pdf" not in adb("shell", "ls", "/sdcard/Download/AmazeDLR/"):
        failures.append("the hidden file did not come back")
    adb("shell", "locksettings", "clear", "--old", "1234")

    adb("shell", "mkdir", "-p", "/sdcard/Films")
    tap("^Settings$")
    scroll_to("Choose folder")
    tap("Choose folder")
    time.sleep(4)
    shot("folder-picker")
    print("   " + words())
    scroll_to("^Films$")
    tap("^Films$")
    tap("(?i)use this folder")
    tap("(?i)^allow$")
    see("Phone/Films")
    shot("folder")
    send(SITE + "/books/elsewhere.pdf")
    time.sleep(4)
    print("   Films: " + adb("shell", "ls", "/sdcard/Films/"))
    if "elsewhere.pdf" not in adb("shell", "ls", "/sdcard/Films/"):
        failures.append("the file is not in the chosen folder")
        print("   " + words())

    tap("^Settings$")
    scroll_to("Save backup")
    tap("Save backup")
    time.sleep(4)
    shot("backup-picker")
    tap("(?i)^save$")
    see("Backup saved")
    tap("^Restore$")
    time.sleep(4)
    print("   Films: " + adb("shell", "ls", "-a", "/sdcard/Films/").replace("\n", " ") + "| phone: " + adb("shell", "ls", "/sdcard/").replace("\n", " "))
    scroll_to("^AmazeDLR backup")  # the name, not the button above it that opens a preview
    tap("^AmazeDLR backup")
    see("Backup restored")
    shot("restored")


def send(link):
    """Shares a link with the app, as other apps do."""
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity", "-a", "android.intent.action.SEND", "-t", "text/plain",
        "--es", "android.intent.extra.TEXT", "'" + link + "'")


def words():
    return " | ".join(filter(None, (n.get("text") for n in nodes())))[:700]


def other_sites():
    """Tells how real links work. They belong to others and may be gone, so nothing here fails the check."""
    for name, link in (
        ("MEGA folder", "https://mega.nz/folder/e4diDZ7T#iJnegBO_m6OXBQp27lHCrg"),
        ("MEGA file", "https://mega.nz/file/vJ9EBJBC#vA1XpbngXcnN7lqXEWGQFPDc5ZlG6yltCHwGN-0O2LQ"),
        ("Google table", "https://docs.google.com/spreadsheets/d/1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms/edit"),
        ("Drive folder", "https://drive.google.com/drive/folders/15uNXeRBIhVvZJIhL4yTw4IsStMhUaaxl"),
        ("TeraBox", "https://www.terabox.com/s/1AbCdEfGhIjKlMnOpQrStUv"),
        # A film under a free licence. Only its list of files is loaded.
        ("Magnet", "magnet:?xt=urn:btih:dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c&dn=Big+Buck+Bunny&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&tr=udp%3A%2F%2Fexplodie.org%3A6969"),
    ):
        send(link)
        found = wait("One file|\\d+ files|did not work|needs your login", 110)
        shot("site-" + name.replace(" ", "-"))
        print(f"   {name}: {words()}")
        if found and find("One file|Download 1 file"):
            tap("^Download ")
            time.sleep(4)
            for _ in range(60):
                if not find("Asking|Downloading|Starting|lanes on|Direct lanes only"):
                    break
                time.sleep(3)
            shot("done-" + name.replace(" ", "-"))
            print(f"   {name}: {words()}")
        else:
            adb("shell", "input", "keyevent", "BACK")
            time.sleep(1)
    print(adb("shell", "ls", "-l", "/sdcard/Download/AmazeDLR/"))
    film = "bbb_sunflower_1080p_60fps_normal.mp4"
    if film in adb("shell", "ls", "/sdcard/Download/AmazeDLR/"):
        # Written by many lanes in any order and decrypted on the way, so look at several places of it.
        adb("shell", "true")
        subprocess.run(["adb", "pull", f"/sdcard/Download/AmazeDLR/{film}", "film.mp4"], capture_output=True, timeout=300)
        for start in ("0", "200", "400", "610"):
            out = subprocess.run(["ffmpeg", "-v", "error", "-ss", start, "-i", "film.mp4", "-t", "12", "-f", "null", "-"], capture_output=True, text=True).stderr
            print(f"   film at {start} s: " + (out[:300] or "fine"))
        log = adb("shell", "run-as", PACKAGE, "sh", "-c", "'cat files/log/*'")
        print("\n".join("   " + line for line in log.splitlines() if "dl " in line)[-2500:])


def hours():
    """Download hours: a download waits for them, and goes on when the rule is switched off."""
    saved = lambda: "nightly.bin" in adb("shell", "ls", "/sdcard/Download/AmazeDLR/")
    tap("^Settings$")
    scroll_to("^Download hours$")
    tap("^Download hours$")
    rule = see("^Downloads run from")
    print("   " + rule["text"] if rule else "")
    # It must not be a time that the rule allows, which is the case while it is day in Tokyo.
    now = int(adb("shell", "date", "+%H"))
    if now >= 23 or now < 7:
        adb("shell", "cmd", "alarm", "set-timezone", "Asia/Tokyo")
        print("   the clock says " + adb("shell", "date").strip())
    send(SITE + "/slow/nightly.bin")
    time.sleep(3)
    tap("^Downloads$")
    see("Starts in your download hours")
    shot("waits-for-its-hours")
    if saved() or Slow.now > 0:
        failures.append("the download did not wait for its hours")
    tap("^Settings$")
    scroll_to("^Download hours$")
    tap("^Download hours$")
    end = time.time() + 120
    while time.time() < end and not saved():
        time.sleep(1)
    print(f"   after switching the rule off: {'saved' if saved() else 'not saved'}")
    if not saved():
        failures.append("the download did not start when the rule was switched off")


def stored():
    return adb("shell", "ls", "/sdcard/Download/AmazeDLR/")


def several():
    """A list of links at once, then searching, sorting, choosing, and taking back a mistake."""
    send(" ".join(f"{SITE}/books/{name}.pdf" for name in ("walnut", "almond", "hazel")))
    see("^3 files$")
    shot("shared-list")
    tap("^Download 3 files$")
    time.sleep(5)
    see("walnut.pdf")
    for name in ("walnut", "almond", "hazel"):
        if name + ".pdf" not in stored():
            failures.append(name + ".pdf was not saved")
    shot("list")

    tap("^Search downloads$")
    adb("shell", "input", "text", "almond")
    time.sleep(1)
    see("^almond.pdf$")
    shot("search")
    if find("^walnut.pdf$"):
        failures.append("the search shows what was not searched for")
    tap("Clear search")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)

    tap("Sort and tidy up")
    shot("sort")
    tap("^By name$")
    scroll_to("^hazel.pdf$")
    names = [n["text"] for n in nodes() if n.get("text") in ("walnut.pdf", "almond.pdf", "hazel.pdf")]
    if names != sorted(names) or len(names) < 2:
        failures.append(f"sorted by name, the list shows {names}")
    adb("shell", "input", "swipe", "500", "700", "500", "2000", "200")
    adb("shell", "input", "swipe", "500", "700", "500", "2000", "200")
    time.sleep(1)

    tap("More for almond.pdf")
    shot("finished-menu")
    tap("^Remove from list$")
    see("Taken off the list")
    shot("undo")
    if find("^almond.pdf$"):
        failures.append("the download is still listed")
    tap("^Undo$")
    see("^almond.pdf$")

    tap("^almond.pdf$", long=True)
    see("^1 selected$")
    tap("^Select all$")
    see("^[3-9] selected$")
    shot("selected")
    tap("^Delete$")
    see("Their files are deleted")
    shot("delete-selected")
    dialog = [n for n in nodes() if n.get("text") == "Delete"]
    press(dialog[-1])
    time.sleep(3)
    left = [name for name in ("walnut", "almond", "hazel") if name + ".pdf" in stored()]
    if left:
        failures.append("deleted, but still there: " + ", ".join(left))
    if find("^(walnut|almond|hazel).pdf$"):
        failures.append("deleted downloads are still listed")
    shot("after-delete")


def lost_file():
    """The unfinished file disappears while its download is paused. What comes out must still be right."""
    send(SITE + "/slow/lost.bin")
    time.sleep(8)
    for _ in range(5):
        # Android cannot list what is on a screen that never stands still, so this does what the button in the notification does.
        print("   " + adb("shell", "su", "0", "am", "start-foreground-service", "-n", f"{PACKAGE}/.download.DownloadService", "-a", f"{PACKAGE}.action.PAUSE_ALL").strip())
        time.sleep(2)
        see("tap resume to continue")
        before = words()
        if re.search(r"[1-9]\d*%", before):
            break
        # A busy machine has hardly begun after that time.
        tap("^Resume$")
        time.sleep(12)
    print("   " + before[:300])
    shot("paused")
    parts = [n for n in adb("shell", "ls", "-a", "/sdcard/Download/AmazeDLR/").splitlines() if "lost.bin" in n]
    print("   unfinished file: " + ", ".join(parts))
    if not parts or not re.search(r"[1-9]\d*%", before):
        failures.append("there is no unfinished file to lose")
    for name in parts:
        adb("shell", "rm", f"/sdcard/Download/AmazeDLR/{name}")
    tap("^Resume$")
    end = time.time() + 150
    while time.time() < end and "lost.bin" not in stored():
        time.sleep(1)
    time.sleep(2)
    data = adb("exec-out", "cat", "/sdcard/Download/AmazeDLR/lost.bin", binary=True)
    wrong = sum(data[i:i + 65536] != SLOW[i:i + 65536] for i in range(0, len(SLOW), 65536))
    print(f"   {len(data)} of {len(SLOW)} bytes, {wrong} of {len(SLOW) // 65536 + 1} pieces wrong")
    if data != SLOW:
        failures.append("the download went on although its file was gone, and is damaged")
    shot("lost-done")
    print("\n".join("   " + line[:200] for line in applog() if "is gone" in line))


def video_sites():
    """Saves videos of sites that yt-dlp reads. Single ones may be gone, but not all of them."""
    folder = "/sdcard/Download/AmazeDLR/"
    worked = []
    for name, link in (
        ("X", "https://twitter.com/captainamerica/status/719944021058060289"),
        ("TikTok", "https://www.tiktok.com/@barudakhb_/video/6984138651336838402"),
        ("Instagram", "https://www.instagram.com/p/BQ0eAlwhDrw/"),
        ("Facebook", "https://www.facebook.com/reel/1195289147628387"),
        ("Dailymotion", "https://www.dailymotion.com/video/x5kesuj"),
        ("Bluesky", "https://bsky.app/profile/bsky.app/post/3l3vgf77uco2g"),
    ):
        old = set(adb("shell", "ls", folder).splitlines())
        began = time.time()
        send(link)
        # The first one also sets up the reader and gets its newest version.
        found = wait("^\\d+p$|^HD$|^Original$|^Video 1|did not work|needs your login", 240)
        shot("video-" + name)
        print(f"   {name} after {time.time() - began:.0f} s: {words()}")
        button = find("^Download \\d+ files") or find("^Download (\\d+p|HD|Original)")
        if not button:
            adb("shell", "input", "keyevent", "BACK")
            time.sleep(1)
            continue
        press(button)
        end = time.time() + 120
        new = []
        while time.time() < end and not new:
            time.sleep(3)
            new = [n for n in adb("shell", "ls", folder).splitlines() if n not in old and n.endswith((".mp4", ".webm")) and not n.startswith(".pending")]
        time.sleep(5)
        for file in new[:1]:
            subprocess.run(["adb", "pull", folder + file, "video.bin"], capture_output=True, timeout=300)
            out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=codec_name,height:format=duration,size", "-of", "compact", "video.bin"], capture_output=True, text=True)
            print(f"   {name}: {file}: " + (out.stdout + out.stderr).replace("\n", " ")[:300])
            if "codec_name" in out.stdout and not out.stderr:
                worked.append(name)
        if not new:
            print(f"   {name}: nothing was saved. {words()}")
        tap("^Downloads$", 5)
    shot("videos-saved")
    print("   saved from: " + ", ".join(worked))
    print("\n".join("   " + line[:230] for line in applog() if "video reader" in line or "failed" in line)[-4000:])
    if len(worked) < 2:
        failures.append("videos of other sites could not be saved")


def youtube():
    """Only tells how it went: YouTube often refuses the addresses of data centers."""
    send("https://www.youtube.com/watch?v=jNQXAC9IVRw")
    # When the usual way fails, yt-dlp gets its turn, which takes longer.
    if wait("Sound only|YouTube did not work", 240):
        shot("youtube")
        print("   YouTube: " + " | ".join(filter(None, (n.get("text") for n in nodes())))[:700])
    else:
        failures.append("no answer about YouTube")
        shot("youtube")
    if find("Sound only"):
        tap("^\\d+p")
        time.sleep(25)
        shot("youtube-download")
        print("   YouTube: " + " | ".join(filter(None, (n.get("text") for n in nodes())))[:700])
        print(adb("shell", "ls", "-l", "/sdcard/Download/AmazeDLR/"))
    else:
        adb("shell", "input", "keyevent", "BACK")
    log = adb("shell", "run-as", PACKAGE, "sh", "-c", "'cat files/log/*'")
    print("\n".join("   " + line for line in log.splitlines() if "youtube" in line.lower() or "failed" in line)[-2000:])


def update():
    """Updates to the newer version that the test server offers. Android asks for permission first."""
    def version():
        return "".join(re.findall(r"versionName=(\S+)", adb("shell", "dumpsys", "package", PACKAGE))[:1])

    print("before the update: " + version())
    see("Version 99.0.0 is here", 40)
    see("A newer version")
    shot("update")
    adb("shell", "appops", "set", PACKAGE, "REQUEST_INSTALL_PACKAGES", "allow")
    tap("^Update$")
    # From here on it is Android's own installer.
    tap("^(Update|Install)$", 40)
    shot("installer")
    for _ in range(30):
        if version() == "99.0.0":
            break
        time.sleep(2)
    print("after the update: " + version())
    if version() != "99.0.0":
        failures.append("the update was not installed")
        shot("not-updated")
        return
    # The installer's "App installed" screen can come late, on top of the app that was just opened.
    end = time.time() + 90
    while time.time() < end:
        if wait("App installed", 6):
            opened = find("^Open$")
            if opened:
                press(opened)
        else:
            adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
        time.sleep(3)
        if find("New download") and not find("App installed"):
            break
    if not see("New download", 30):
        # Without the app on screen, every later step would only repeat this failure.
        print("\nFAILED: the updated app did not open")
        sys.exit(1)
    shot("updated")


def no_proxies():
    """GitHub's machines are for testing this app, not for looking for proxies on the internet."""
    # Offered when a run before this one left a link on the clipboard.
    if wait("Download the copied link", 3):
        tap("^No$")
    tap("^Settings$")
    scroll_to("^Use proxies$")
    tap("^Use proxies$")
    tap("^Downloads$")


def main():
    part = os.environ.get("PART", "1")
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 8123), Site)
    # The app often closes connections early, and that is fine.
    server.handle_error = lambda *_: None
    threading.Thread(target=server.serve_forever, daemon=True).start()
    adb("shell", "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    adb("logcat", "-c")
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
    if part in globals():
        # Only one thing, to look into it.
        if wait("^Later$", 30):
            tap("^Later$")
        no_proxies()
        globals()[part]()
        crashed()
        print("\n".join(applog()[-60:]))
        print("\nFAILED: " + ", ".join(failures) if failures else "\nEverything worked")
        sys.exit(1 if failures else 0)
    # Everything after this runs in the updated app.
    update()
    no_proxies()
    shot("start")

    tap("^Browser$")
    see("Browse and download")
    shot("browser-start")
    go(SITE)
    see("Hello from the test site", 40)
    see("1 file found")
    shot("page")

    tap("Fetch the report")
    see("Download this file\\?")
    see("report-2026")
    shot("prompt")
    tap("^Download$")
    see("Download started", 8)

    tap("1 file found")
    see("holiday-clip.mp4")
    shot("media")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)

    tap("Second page")
    see("Second page here")
    tap("Show tabs|^2$")
    see("Test site")
    shot("tabs")
    tap("^Private$")
    time.sleep(1)
    if not wait("Private tab", 4):
        print("private tabs are not available on this WebView")
        adb("shell", "input", "keyevent", "BACK")
    tap("Browser menu")
    see("New private tab")
    shot("menu")
    adb("shell", "input", "keyevent", "BACK")
    time.sleep(1)

    tap("^Downloads$")
    see("report-2026.bin")
    see("Done", 60)
    shot("downloads")
    tap("^Settings$")
    see("Settings")
    for extra in EXTRA[part]:
        extra()
    crashed()
    stored = adb("shell", "ls", "-l", "/sdcard/Download/AmazeDLR/")
    print(stored)
    if str(len(FILE)) not in stored:
        failures.append("the finished file has the wrong size")
    print("\nFAILED: " + ", ".join(failures) if failures else "\nEverything worked")
    sys.exit(1 if failures else 0)


# Three parts, which run side by side on emulators of their own.
EXTRA = {"1": [lanes, boost, streams, files], "2": [several, lost_file, charging, hours, private_things, other_sites, ads, swipes], "3": [video_sites, youtube],
         # Before a release: what is new, on one emulator.
         "release": [several, lost_file, lanes, boost, charging, hours, ads, swipes, video_sites]}

if __name__ == "__main__":
    main()
