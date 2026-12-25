# Changelog

Write what is new under "Unreleased". The Release workflow turns it into the notes of the next version.

## Unreleased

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
