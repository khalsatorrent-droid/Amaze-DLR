"""Reads one link of each site with the newest yt-dlp and shows what kind of data comes back."""
import json, subprocess, sys, urllib.request, concurrent.futures as cf
URLS = """https://www.instagram.com/reel/Chunk8-jurw/
https://www.instagram.com/p/BQ0eAlwhDrw/
https://www.tiktok.com/@patroxofficial/video/6742501081818877190
https://www.tiktok.com/@barudakhb_/video/6984138651336838402
https://twitter.com/captainamerica/status/719944021058060289
https://x.com/starwars/status/665052190608723968
https://www.facebook.com/reel/1195289147628387
https://www.facebook.com/cnn/videos/10155529876156509/
https://www.reddit.com/r/videos/comments/6rrwyj/that_small_heart_attack/
https://www.reddit.com/r/aww/comments/90bu6w/heat_index_was_110_degrees_so_we_offered_him_a/
https://vimeo.com/76979871
https://player.vimeo.com/video/54469442
http://www.dailymotion.com/video/x5kesuj
https://clips.twitch.tv/FaintLightGullWholeWheat
http://soundcloud.com/ethmusic/lostin-powers-she-so-heavy
https://www.pinterest.com/pin/664281013778109217/
https://maskofthedragon.tumblr.com/post/626907179849564160/mona-talking-in-english
https://streamable.com/dnd1
https://www.bilibili.com/video/BV13x41117TL
https://rumble.com/embed/v5pv5f
https://www.linkedin.com/posts/the-mathworks_2_what-is-mathworks-cloud-center-activity-7151241570371948544-4Gu7
https://www.jiosaavn.com/song/leja-re/OQsEfQFVUXk
https://www.snapchat.com/spotlight/W7_EDlXWTBiXAEEniNoMPwAAYYWtidGhudGZpAX1TKn0JAX1TKnXJAAAAAA
https://bsky.app/profile/bsky.app/post/3l3vgf77uco2g
https://archive.org/details/Cops1922
https://imgur.com/A61SaA1
https://9gag.com/gag/ae5Ag7B
https://www.loom.com/share/43d05f362f734614a2e81b4694a3a523
https://ok.ru/video/20079905452
https://vk.com/video205387401_165548505
https://benprunty.bandcamp.com/track/lanius-battle
https://www.ted.com/talks/candace_parker_how_to_break_down_barriers_and_not_accept_limits
https://commons.wikimedia.org/wiki/File:Die_Temperaturkurve_der_Erde_(ZDF,_Terra_X)_720p_HD_50FPS.webm
https://media.ccc.de/v/39c3-schlechte-karten-it-sicherheit-im-jahr-null-der-epa-fur-alle
https://coub.com/view/5u5n1
https://odysee.com/@gardeningincanada:b/plants-i-will-never-grow-again.-the:e
https://likee.video/v/k6QcOp
https://www.youtube.com/watch?v=aqz-KE-bpKQ""".split()

def test(f):
    h = dict(f.get("http_headers") or {}); h["Range"] = "bytes=0-1"
    if f.get("cookies"):
        jar = {}
        for part in f["cookies"].split("; "):
            k, _, v = part.partition("=")
            if k not in ("Domain", "Path", "Expires", "Secure"): jar[k] = v.strip('"')
        h["Cookie"] = "; ".join(f"{k}={v}" for k, v in jar.items())
    def go(h):
        try:
            with urllib.request.urlopen(urllib.request.Request(f["url"], headers=h), timeout=20) as r: return f"{r.status} {r.headers.get('Content-Type')} {r.headers.get('Content-Range')}"
        except Exception as e: return str(e)[:60]
    out = "with all: " + go(h)
    if f.get("cookies"): h.pop("Cookie"); out += " | without cookie: " + go(h)
    out += " | plain: " + go({"Range": "bytes=0-1", "User-Agent": "Mozilla/5.0"})
    return out

def one(url):
    p = subprocess.run(["yt-dlp", "-J", "--no-playlist", "--no-warnings", "--socket-timeout", "20", url], capture_output=True, text=True, timeout=150)
    lines = [f"\n=== {url}"]
    if p.returncode or not p.stdout.strip().startswith("{"):
        return "\n".join(lines + ["   " + x[:330] for x in p.stderr.strip().splitlines()[-2:]])
    d = json.loads(p.stdout)
    lines.append(f"   {d.get('extractor')} type={d.get('_type')} title={d.get('title')!r:.70} dur={d.get('duration')} live={d.get('live_status')} uploader={d.get('uploader')!r:.30} entries={len(d.get('entries') or [])}")
    for e in (d.get("entries") or [d])[:2]:
        fs = e.get("formats") or []
        for f in fs[:3] + (fs[3:][-9:]):
            lines.append("   " + " ".join(f"{k}={str(f.get(k))[:26]}" for k in ("format_id", "protocol", "ext", "container", "vcodec", "acodec", "height", "tbr", "abr", "filesize", "filesize_approx", "language")) +
                f" cookies={bool(f.get('cookies'))} headers={sorted(set(f.get('http_headers') or {}) - {'User-Agent','Accept','Accept-Language','Sec-Fetch-Mode'})} fragments={len(f.get('fragments') or [])} drm={f.get('has_drm')}")
        if fs:
            lines.append("   LOAD " + test(fs[-1]))
            if fs[-1].get("fragments"): lines.append("   FRAG " + json.dumps(fs[-1]["fragments"][:2])[:400] + " base=" + str(fs[-1].get("fragment_base_url"))[:80])
    return "\n".join(lines)

def safe(u):
    try: return one(u)
    except Exception as e: return f"\n=== {u}\n   {type(e).__name__} {str(e)[:120]}"
print(subprocess.run(["yt-dlp", "--version"], capture_output=True, text=True).stdout)
with cf.ThreadPoolExecutor(6) as pool:
    for r in pool.map(safe, URLS): print(r, flush=True)
