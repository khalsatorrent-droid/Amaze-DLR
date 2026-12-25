# Changelog

Write what is new under "Unreleased". The Release workflow turns it into the notes of the next version.

## Unreleased

## 1.3.0

**Smarter proxies.** The app now handles proxies the way CNCVerse Bridge does, and adds to it.

- **Finds more.** It knocks at 100 addresses at a time and gives those that answer plenty of time. Before, proxies that start slowly were thrown away although they work well.
- **Tests on real parts of your file,** so testing moves the download forward and wastes no data. The speed is judged once the connection is up to speed, which is fairer to distant proxies.
- **Replaces slow ones.** While lanes run below 4 Mbps it keeps looking and lets faster proxies take the slowest places.
- **Remembers** for a day how fast each proxy really was, and leaves dead, slow and refused ones alone for a while.
- **Notices when a server slows down.** Many are fast for a few seconds only. Proxies are now called in when that happens.
- **Notices links that only work from your own address** and tells you, instead of searching for nothing.
- **Uses HTTPS proxies** as well.
- **Ignores private addresses in the lists,** so a list can never make your phone contact your own router.

## 1.2.0

**Failed proxies are replaced while a download runs.**

- When a proxy dies, stalls or becomes too slow, its lane gets a new one. The app keeps searching in the background and keeps spares ready. Before, a lane gave up its proxy after two tries and stayed direct for good.
- Downloads start at once. Proxies join as they are found, instead of the download waiting for the search.
- A broken connection continues where it stopped, so nothing is downloaded twice.
- The app measures how fast direct lanes are on each server and only uses proxies that are faster.
- Near the end, idle lanes help the slowest one, so the last part no longer holds everything up.
- Trouble with proxies can no longer fail a download, and a short network outage does not either.
- Direct lanes now really use separate connections on servers with HTTP/2.

**New: a log.** Settings → Log shows how much is stored and lets you share or clear it. It records what every search and lane did and why proxies failed, without full links or file names. You can switch it off.

**Clearer download card.** It shows how many lanes run on proxies, how many proxies each lane has used, and how much of the file came through proxies. Lanes that went direct no longer show the speed of the proxy they lost.

## 1.1.0

**Finding proxies is much faster, and finds more of them.**

- Proxies are checked continuously, 96 at a time, instead of in batches of 48 that each waited for their slowest member.
- Every kind of proxy is tried. Before, HTTPS downloads only ever reached the SOCKS5 list. Each scan now shifts towards whichever list is working best.
- The speed test measures the speed a download part really gets. Before, the time to open the connection counted too, so many proxies well above the limit were rejected.
- SOCKS4 proxies work now. They could never connect before.
- Proxies that worked in the last 24 hours are tried first (before: 20 minutes), and are forgotten after failing twice in a row.
- A scan never delays a download by more than 45 seconds, and pausing stops it at once.
- For `http://` links, a proxy that alters the file is rejected.
- Up to 1,500 candidates per scan by default (before: 600), adjustable up to 3,000. If you never changed the old default, it is raised automatically.

**Installing this version:** 1.0.1 was signed with a temporary key, so uninstall it first. Files already in Downloads/AmazeDLR stay on Android 10 and newer. On Android 8 and 9 they are deleted with the app, so move them first. Later versions install straight over this one.

## 1.0.1

First public release.
