#!/usr/bin/env python3
"""Uses the app on an emulator the way a person would and fails when something is wrong.

Needs a booted emulator with the debug APK installed. A small web server on this machine
stands in for a website; the emulator reaches it at 10.0.2.2.
"""
import base64, hashlib, http.server, io, json, os, re, subprocess, sys, threading, time
import xml.etree.ElementTree as ET

PACKAGE = "com.khalsatorrent.amazedlr"
SITE = "http://10.0.2.2:8123"
FILE = bytes(range(256)) * 4 * 1024 * 3  # 3 MB
NEWER = "newer.apk"
failures = []


def adb(*args, binary=False):
    out = subprocess.run(["adb", *args], capture_output=True, timeout=90).stdout
    return out if binary else out.decode(errors="replace")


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
    if not node:
        return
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
    """Prints a small screenshot into the log."""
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


def update():
    """Updates to the newer version that the test server offers. Android asks for permission first."""
    def version():
        return "".join(re.findall(r"versionName=(\S+)", adb("shell", "dumpsys", "package", PACKAGE))[:1])

    print("before the update: " + version())
    adb("shell", "am", "force-stop", PACKAGE)
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
    # "Later" was tapped at the start, so the offer now waits in the settings.
    tap("^Settings$", 40)
    for _ in range(6):
        if find("Update to 99.0.0"):
            break
        adb("shell", "input", "swipe", "500", "1700", "500", "500", "300")
        time.sleep(1)
    shot("settings")
    tap("Update to 99.0.0")
    see("Version 99.0.0 is here")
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
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
    see("report-2026.bin", 30)
    shot("updated")


def main():
    server = http.server.ThreadingHTTPServer(("0.0.0.0", 8123), Site)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    adb("shell", "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    adb("logcat", "-c")
    adb("shell", "am", "start", "-n", f"{PACKAGE}/.MainActivity")
    # The offer to update comes first; it is taken up at the end.
    tap("^Later$", 40)
    see("Amaze")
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
    for extra in EXTRA:
        extra()
    update()
    crashed()
    stored = adb("shell", "ls", "-l", "/sdcard/Download/AmazeDLR/")
    print(stored)
    if str(len(FILE)) not in stored:
        failures.append("the finished file has the wrong size")
    print("\nFAILED: " + ", ".join(failures) if failures else "\nEverything worked")
    sys.exit(1 if failures else 0)


EXTRA = []

if __name__ == "__main__":
    main()
