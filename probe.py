"""How long does one connection through a free proxy stay fast, and does a new connection help?"""
import json, random, subprocess, threading, time, urllib.request, statistics as st
from concurrent.futures import ThreadPoolExecutor

URL = "https://proof.ovh.net/files/1Gb.dat"
SIZE = 1 << 30
RAW = "https://raw.githubusercontent.com/"

def get(u):
    return urllib.request.urlopen(u, timeout=30).read().decode()

def lists():
    out = {}
    for p in ("http", "https", "socks4", "socks5"):
        try:
            for o in json.loads(get(RAW + f"proxifly/free-proxy-list/main/proxies/protocols/{p}/data.json")):
                out[f"{p}://{o['ip']}:{o['port']}"] = "Proxifly"
        except Exception as e: print("list", p, e)
        try:
            for l in get(RAW + f"iplocate/free-proxy-list/main/protocols/{p}.txt").split():
                l = l.split("://")[-1]
                out[f"{p}://{l}"] = "IPLocate"
        except Exception as e: print("list", p, e)
    return out

def curl(proxy, start, seconds, extra=()):
    x = proxy.replace("socks5://", "socks5h://").replace("socks4://", "socks4a://")
    cmd = ["curl", "-sN", "--connect-timeout", "5", "--max-time", str(seconds + 6), "-r", f"{start}-", *extra]
    if proxy.startswith("https://"): cmd += ["--proxy-insecure"]
    if proxy != "direct": cmd += ["-x", x]
    return subprocess.Popen(cmd + [URL], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)

def run(proxy, seconds, fresh_every=None):
    """Bytes per half second over [seconds]; a new connection every [fresh_every] seconds."""
    slots = [0] * int(seconds * 2)
    begin = time.time()
    firsts = []
    while time.time() - begin < seconds - 0.2:
        opened = time.time()
        p = curl(proxy, random.randrange(0, SIZE // 2), seconds)
        limit = min(begin + seconds, opened + fresh_every) if fresh_every else begin + seconds
        killer = threading.Timer(max(0.1, limit - time.time()), p.kill); killer.start()
        got = 0
        while True:
            b = p.stdout.read1(65536)
            if not b: break
            now = time.time()
            if not got: firsts.append(round(now - opened, 2))
            got += len(b)
            i = int((now - begin) * 2)
            if i < len(slots): slots[i] += len(b)
        p.wait(); killer.cancel()
        if not got: time.sleep(0.3)
    return slots, firsts

def quick(proxy):
    x = proxy.replace("socks5://", "socks5h://").replace("socks4://", "socks4a://")
    try:
        r = subprocess.run(["curl", "-s", "-o", "/dev/null", "-w", "%{size_download} %{time_total} %{http_code}", "--proxy-insecure", "--connect-timeout", "3", "--max-time", "7",
                            "-r", "0-524287", "-x", x, URL], capture_output=True, text=True, timeout=10)
        size, t, code = r.stdout.split()
        return proxy, (float(size) * 8 / 1e6 / float(t) if code == "206" else 0)
    except Exception:
        return proxy, 0

def study(item):
    proxy, speed = item
    res = {"proxy": proxy, "quick": round(speed, 2)}
    tests = [("long", None), ("new4", 4), ("new8", 8)]
    random.shuffle(tests)
    for name, every in tests:
        res[name], res[name + "_first"] = run(proxy, 30, every)
        time.sleep(2)
    res["order"] = [t[0] for t in tests]
    return res

all_ = lists(); print("listed", len(all_))
pick = list(all_); random.shuffle(pick)
pick.sort(key=lambda p: not p.startswith("https"))
with ThreadPoolExecutor(250) as ex: good = [r for r in ex.map(quick, pick[:9000]) if r[1] >= 1.0]
print("usable at 1 Mbps or more:", len(good), {p: sum(g[0].startswith(p + ":") for g in good) for p in ("http", "https", "socks4", "socks5")})
random.shuffle(good)
with ThreadPoolExecutor(12) as ex: out = list(ex.map(study, good[:60]))
json.dump(out, open("probe.json", "w"))
print("JSON " + json.dumps(out))
