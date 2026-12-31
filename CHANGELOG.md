# Changelog

Write what is new under "Unreleased". The Release workflow turns it into the notes of the next version.

## Unreleased

## 1.12.0

**Swipe in the browser.**

- **Swipe left on a page for your bookmarks,** with folders, search and "Save this page". **Swipe right for the overview:** pictures, videos and files on the page, running downloads, and all tabs with a small picture of each.
- **The page comes first:** picture carousels, sliders, maps and zoomed pages keep their own swipes, and the edge of the screen stays Android's back gesture.
- **Swipe on the address bar** to go to the next tab.
- Both sides can be changed or switched off in the browser settings.

**More in the browser**

- **Suggestions while you type** in the address bar, from open tabs, bookmarks and history. "Open the link you copied" is one of them.
- **Bookmark folders,** and bookmarks can be renamed and changed.
- **The start page** shows your bookmarks and recent pages with their icons.
- **Undo** brings back a tab that was closed by mistake.
- **All files on a page:** search in the list, see what you already have, look again after scrolling, and give all chosen files one name with numbers.

**Tidier screens**

- **Downloads:** finished pictures, videos and songs show a small picture of themselves, and one tap opens the file. The speed card is only there while something is downloading.
- **Proxies, Settings and New download** say the same in far fewer words, and the settings most people need come first. Explanations are folded away until you tap them.
- Messages at the bottom can be swiped away.

**Fixed**

- **Torrents could close the app** right after they started, on phones where Android's own storage service has a certain error. They are now collected in the app's own storage, which does not need that service.
- Waiting downloads notice sooner that the network is back.

The new browser features follow ideas from [Maglev](https://github.com/Kaos599/Maglev) 1.3 to 1.8.

## 1.11.1

- **Boost with battery saver on:** a new switch in Settings under Boost keeps mobile data and Wi-Fi together in power saving mode. It is off at first, because it uses more battery.
- Boost now says whether battery saver or Data Saver is pausing it.

## 1.11.0

**Ads stay away, and pages do not notice.**

- **New ad blocker in the browser**, with the lists of uBlock Origin and EasyList. It blocks many more ads and trackers, removes the empty boxes they leave, and closes windows that turn out to be ads before you see them.
- **Pages are not told that ads are blocked.** Blocked requests get a harmless answer instead of an error. On a test page with 35 known tricks, none finds the blocker; 17 did in 1.10.0. Some sites may still find a way.
- **Hide something on this page:** tap a part of a page in the browser menu's new mode, and it stays away. "Show what you hid here" brings it back.
- **Hide cookie banners** in the browser settings.
- **A page that is replaced by an ad** is stopped, with "Open anyway" in case it was meant.
- **Copied and shared links** no longer carry tracking marks such as `utm_source`.

**Proxies are found faster and break less often.**

- **Seven lists instead of two.** Proxies that several lists name are tried first, because they work far more often.
- **Quicker search:** the most promising kinds go first, dead ones are given up sooner, speed tests get the bandwidth they need, and the app remembers which kinds worked last time.
- **The reserve is kept fresh:** most free proxies stop working within minutes, so the waiting ones are asked again every 45 seconds. A download no longer gets one that died meanwhile.
- **Searching no longer depends on one server:** when the one used for speed tests is down, another takes over.
- **Proxies that last** are preferred to those that are only fast for a moment. One that breaks after good work gets another chance later.

## 1.10.0

**Find and tidy up your downloads.**

- **Search** by name or site, and **sort** by newest, name or size.
- **Select several:** press and hold a download, then resume, pause, share or delete all of them together.
- **Clear finished** takes finished downloads off the list. The files stay, and **Undo** brings the entries back.
- **Share several links at once** with the app. They open in the New download sheet, so you can look through them first.
- **Finished downloads take less room** in the list, and nothing on a card is said twice any more.
- **More details on finished downloads:** how long it took, the average speed, how much Boost brought over mobile data, and the folder the file is really in.

**Fixed**

- **Damaged files after a pause:** when Android or a cleaner app had deleted the unfinished file of a paused download, the app went on as if the first part were still there, and the finished file was broken. It now starts again.
- **Lost list of downloads:** the list could be lost when the app was ended while saving it. It is now replaced in one step, and one damaged entry no longer takes the others with it.
- **Hidden files** that were taken off the list stayed inside the app where nobody could reach them. They are listed again under Hidden downloads.
- **Deleting asks first** when part of the file is already there. One tap on the bin used to be enough.
- **Start now** did nothing for a download in line while others were running. It now starts at once.
- **Links** that end with a bracket, such as `Foo_(bar)`, lost it. Links with `[ ]`, `|` or `%` and servers with `_` in their name were refused.
- "Download failed" notifications disappear when the download is started again or deleted, and "Download complete" names the right folder.
- The number on the Active filter now counts waiting downloads too.
- A copied link is not offered again after a restart of the app.

## 1.9.1

**Boost:** now starts with one mobile-data lane next to the direct Wi-Fi lane. More mobile-data lanes open only while each one adds speed.

## 1.9.0

**Redesigned UI, inspired by [Maglev](https://github.com/Kaos599/Maglev).** Flat surfaces with hairline borders, short ease-out motion, text status labels, 44dp touch targets and a calmer palette in dark and light themes.

- **Searchable settings** with grouped cards, a clearer Boost card and a confirmation before resetting all settings. Search understands section names such as "privacy" and "network".
- **Downloads:** a live speed card with a graph, filterable list, clearer lane strip and expandable lane details.
- **Proxy pool:** status card, scan progress and validated proxies sorted by measured speed.
- **Browser, sheets and dialogs:** flat address bar, styled tabs and consistent flat dialogs, sheets and text fields.
- **Bottom navigation** uses text badges ("New", counts) instead of unexplained dots.
- **Unlimited mobile data in Boost:** Boost now offers **Unlimited** as the first limit choice, so mobile data can be used without a cap while Boost is on. The app still pauses Boost while roaming, on a VPN, and with Data Saver or battery saver on.

## 1.8.1

**Videos from Instagram, TikTok, X, Facebook and more.** Share a post with Amaze DLR, paste its link, or tap the green button in the browser, and choose the quality.

- **Also:** Reddit, Vimeo, Dailymotion, Twitch clips and videos, Pinterest, LinkedIn, Bluesky, SoundCloud, TED, Internet Archive and others.
- **Any other page:** "Look for the video with yt-dlp" in the browser menu tries the page that is open.
- **It keeps itself up to date.** The pages are read on your phone by [yt-dlp](https://github.com/yt-dlp/yt-dlp), which gets its newest version from GitHub by itself, so a change on a site no longer needs a new version of this app.
- **Posts for logged-in people:** log in once in the app's browser. The login is used only when a site asks for it, and only for that site.
- **Several videos in one post** can be saved together.
- Files from these sites use the same lanes as other downloads.

**YouTube** has a second way: when the usual one fails, yt-dlp is asked.

The app is about 30 MB larger. The first video of such a site takes up to a minute longer, because the reader is set up and gets its newest version.

Thanks to yt-dlp, [youtubedl-android](https://github.com/yausername/youtubedl-android) and [Maglev](https://github.com/Kaos599/Maglev).

**Boost: Wi-Fi and mobile data together.** Downloads of files get the speed of both. It is off at first; switch it on under Settings → Boost.

- **You set the limit,** per day or per month (1 GB per day at first). The app stops using mobile data before it is reached and shows how much is used.
- Mobile data only adds to Wi-Fi. It is never used while roaming, on a VPN, with Data Saver or battery saver on, or when the phone is hot, and it is let go 30 seconds after the last download.
- Lanes over mobile data have their own label. In the simulator, 200 MB from a server that gives 3.5 Mbps per connection take 17 seconds instead of 22 with 40 Mbps of mobile data next to 100 Mbps of Wi-Fi, and 26 instead of 58 with 30 Mbps of Wi-Fi.
- The idea and its rules come from [Maglev](https://github.com/Kaos599/Maglev), an open-source download manager.

**When to download.**

- **Only while charging:** downloads wait for the cable and go on by themselves.
- **Download hours,** for example from 11 pm to 6 am.
- **Start now** makes an exception for one download.

**Fewer failures.**

- **Servers that limit connections:** the app remembers how many a server accepted, stays at that number, and waits as long as the server asks, instead of trying again and again.
- **Not enough space** is noticed before a download starts, with the amount that is missing.
- **Changed files:** before a paused download goes on, the app checks that the link still leads to the same file, so that a file is never put together from two different ones.
- A link that has run out and now leads to a web page says so, and how to go on.

## 1.8.0

**Video streams use all lanes.** HLS (.m3u8) and DASH streams used to load six parts at a time, in order, so one slow part held up the rest.

- **Proxies for streams,** with the same reserve, tests and automatic replacement as for files. If a link only works from your own address, the app notices and stays direct. Logins never go through a proxy without encryption.
- **More direct connections,** up to 32, while each one adds speed.
- A part that gets stuck is taken over by another lane, and near the end the slowest parts are fetched twice; the first one to finish counts.
- The lanes show in the card and in the log, and "Continue without proxies" works for streams too.
- Every complete part survives an interruption, also those that arrived out of order.
- Saving a finished video needs about twice its size in free space instead of three times.
- **Fixed:** the app could close by itself in the moment a torrent finished.
- Parts of deleted downloads that were left behind because Android closed the app are removed at the next start.

## 1.7.0

**Uses more of a fast connection.** Many servers give each connection only a few Mbps.

- The app now opens more direct connections, up to 32, for as long as each one adds speed, and closes them again when they do not. In the simulator, 200 MB over a 100 Mbps line from a server that gives 3.5 Mbps per connection take 22 seconds instead of 36 to 59.
- A connection runs on from one part of the file into the next instead of asking again for each part.
- A connection that goes silent is replaced after 3 to 6 seconds instead of 8 to 20.
- **Proxies that slow down** get a rest and come back later, while another one takes over.
- **Three good proxies for every proxy lane** are kept ready. They are remembered for the next download, and on Wi-Fi the stock is filled up after a download.
- **Without proxies:** a switch in Settings, a choice for each new download, and "Continue without proxies" in the menu of a running one.
- An interrupted download loses less, because the file is saved in smaller parts.

**Torrents.** Tap a magnet link or .torrent file in the browser or another app, or paste a magnet link, and choose the files you want. An interrupted torrent continues where it stopped. While a torrent downloads, others get parts of it from you, at 200 KB/s at most; that ends as soon as it is complete. Needs Android 9 or newer.

**Save anywhere.** Choose any folder in Settings, also on the SD card.

- **All files on a page:** the browser menu lists every file a page links to, sorted by kind. Take one or all.
- **Copied links:** copy a link to a file, open the app, and it offers to download it. Can be switched off.
- **Links from a text file:** in the New download window.
- **Unpack ZIP files** from the menu of a finished download.
- **YouTube playlists and subtitles.**
- **Files that a page makes itself** can now be saved from the browser.
- **Hidden downloads:** move a finished file into the app, where galleries and file managers do not see it. It opens with your screen lock.
- **Backup:** settings, bookmarks, history and the download list in one file, to move to another phone.

## 1.6.1

- **YouTube:** videos opened from a mix or a playlist work. They were refused with "URL not accepted".

## 1.6.0

**Links to cloud storage.** Paste or share a link, or open it in the browser, and choose what to download.

- **MEGA:** files and folders. They are decrypted on your phone while they arrive. The app tells you when MEGA's free limit is used up; it does not get around it.
- **Google Drive:** files and folders that are shared with everyone who has the link. Documents, tables and slides come as Word, Excel and PowerPoint files.
- **TeraBox:** with your own login. Open the link in the app's browser and log in there once. The login stays on your phone.

Folders show all their files, also those in folders inside, and you choose which ones you want. Every start asks the site again, so interrupted downloads continue even when the old address has expired.

## 1.5.0

**Finds videos the way 1DM does.** The browser now watches everything a page and the players inside it load, not only addresses that look like a video. Each video is listed with its quality, length and size.

- **Saves streams.** HLS (.m3u8) and DASH (.mpd) streams become one MP4 or WebM file, in the quality you choose. Separate picture and sound are joined. An interrupted stream continues where it stopped.
- **YouTube.** Open a video in the browser, or paste or share its link, and choose a quality or only the sound. YouTube changes often, so this can stop working until the next update of the app.
- Live broadcasts and copy-protected videos cannot be saved. The app says so.

**New tools for downloads**

- **Queue.** Choose how many downloads run at the same time. The others wait in line and start by themselves.
- **Start later** at a time you choose, also after a restart of the phone.
- **Tries again by itself** after an error, and continues when the network or Wi-Fi is back.
- **Speed limit** for all downloads together.
- **Many links at once,** one per line, and numbered files such as photo[01-20].jpg.
- **Expired link?** Give a download a new link and it continues where it stopped.
- Rename files, compare checksums, delete files, and sort files into folders by kind.

**License.** The app is now under the GPL-3.0 instead of MIT, because it uses the NewPipe Extractor to read YouTube.

## 1.4.0

**New: a browser.** Open a site in the Browser tab and tap a download there; Amaze DLR takes it over with all its lanes.

- **Logins work.** A file that needs a login downloads with the login of the browser. Your login only goes to the site it belongs to, and never through a free proxy without encryption.
- **Finds videos and music on a page.** When something plays, a button shows what can be downloaded.
- **Blocks ads and pop-ups.** The list of ad servers updates itself every week. Both can be switched off.
- **Tabs and private tabs.** Private tabs keep no history and forget their logins when the last one closes.
- Bookmarks, history, search with a choice of search engines, find in page, desktop version, save as PDF, full screen videos.
- Press and hold a link or picture to download it, copy it or open it in a new tab.

**New: updates inside the app.** When it starts, the app looks for a new version, at most twice a day. It shows what is new, and downloads and starts the installation when you tap Update. The first time, Android asks you to allow Amaze DLR to install apps. You can also check in Settings, or switch it off there.

Not yet possible: saving video streams (.m3u8), which are listed but cannot be downloaded in this version, and files a page makes itself ("blob" downloads).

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
