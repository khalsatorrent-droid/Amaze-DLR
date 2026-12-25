package com.khalsatorrent.amazedlr.browser

import org.json.JSONObject

/**
 * Notices the media that a page and the players embedded in it load, also where the address
 * alone does not tell. A small script runs in every frame before the page's own scripts and
 * reports addresses; it cannot call anything in the app and gets no answers.
 */
object PageWatcher {
    const val CHANNEL = "amazeMedia"

    data class Report(val url: String, val mime: String?, val seconds: Double, val height: Int, val name: String? = null)

    /** Reports come from web pages, so nothing in them is trusted. */
    fun read(message: String): Report? {
        if (message.length > 20_000) return null
        val json = runCatching { JSONObject(message) }.getOrNull() ?: return null
        val url = json.optString("u").takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        return Report(
            url = url,
            mime = json.optString("m").take(100).ifBlank { null },
            seconds = json.optDouble("d", 0.0).takeIf { it.isFinite() && it in 0.0..1e6 } ?: 0.0,
            height = json.optInt("h", 0).coerceIn(0, 20_000),
            name = json.optString("n").take(200).ifBlank { null }
        )
    }

    val SCRIPT = """
(function () {
  var port = window.$CHANNEL;
  if (!port) return;
  var told = {}, count = 0;
  function tell(url, mime, seconds, height, name) {
    try {
      url = new URL(url, location.href).href;
      if (url.indexOf('http') !== 0) return;
      var key = url + '|' + (seconds ? 1 : 0);
      if (told[key] || count > 400) return;
      told[key] = 1; count++;
      port.postMessage(JSON.stringify({u: url, m: mime || '', d: isFinite(seconds) ? seconds : 0, h: height || 0, n: name || ''}));
    } catch (e) {}
  }
  var media = /^(video|audio)\/|mpegurl|dash\+xml/i;
  var texts = /json|text|xml|javascript|octet|mpegurl|^$/i;
  var links = /https?:(?:\\?\/){2}[^"'\s<>\\]+(?:\\?\/[^"'\s<>\\]*)*?\.(?:m3u8|mpd|mp4|webm)(?:\?[^"'\s<>\\]*)?/gi;
  // Cloud storage sites tell their own page the address of each file next to its name.
  function files(value, depth) {
    if (!value || typeof value !== 'object' || depth > 6) return;
    if (typeof value.dlink === 'string' && value.dlink) tell(value.dlink, 'x-file', 0, 0, value.server_filename || value.filename || value.name);
    for (var key in value) files(value[key], depth + 1);
  }
  function search(text) {
    if (!text || text.length > 3000000) return;
    if (text.indexOf('"dlink"') >= 0) try { files(JSON.parse(text), 0); } catch (e) {}
    var found = text.replace(/\\u0026/g, '&').match(links) || [];
    for (var i = 0; i < found.length && i < 40; i++) tell(found[i].replace(/\\\//g, '/').replace(/&amp;/g, '&'));
  }
  function body(url, mime, text) {
    if (typeof text !== 'string') return;
    var head = text.slice(0, 400).replace(/^[\uFEFF\s]+/, '');
    if (head.indexOf('#EXTM3U') === 0) tell(url, 'application/vnd.apple.mpegurl');
    else if (/<MPD[\s>]/.test(head)) tell(url, 'application/dash+xml');
    else search(text);
  }
  var ownFetch = window.fetch;
  if (ownFetch) window.fetch = function () {
    var answer = ownFetch.apply(this, arguments);
    answer.then(function (r) {
      try {
        var mime = r.headers.get('content-type') || '', size = +(r.headers.get('content-length') || 0);
        if (media.test(mime)) tell(r.url, mime);
        if (r.url && texts.test(mime) && size < 3000000 && r.body && !r.bodyUsed) {
          r.clone().text().then(function (t) { body(r.url, mime, t); }, function () {});
        }
      } catch (e) {}
    }, function () {});
    return answer;
  };
  var send = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function () {
    this.addEventListener('load', function () {
      try {
        var mime = this.getResponseHeader('content-type') || '';
        if (media.test(mime)) tell(this.responseURL, mime);
        if (this.responseType === '' || this.responseType === 'text') body(this.responseURL, mime, this.responseText);
        else if (this.responseType === 'json') search(JSON.stringify(this.response));
        else if (this.responseType === 'arraybuffer' && this.response && this.response.byteLength < 3000000) {
          var start = new Uint8Array(this.response, 0, Math.min(8, this.response.byteLength));
          if (start[0] === 35 && start[1] === 69 && start[2] === 88) tell(this.responseURL, 'application/vnd.apple.mpegurl');
        }
      } catch (e) {}
    });
    return send.apply(this, arguments);
  };
  function player(event) {
    var v = event.target;
    if (v && v.currentSrc && /^(VIDEO|AUDIO)$/.test(v.tagName)) {
      tell(v.currentSrc, v.tagName === 'VIDEO' && v.videoHeight ? 'video/mp4' : 'audio/mpeg', v.duration, v.videoHeight);
    }
  }
  document.addEventListener('loadedmetadata', player, true);
  document.addEventListener('playing', player, true);
  function scripts() {
    var all = document.querySelectorAll('script:not([src])');
    for (var i = 0; i < all.length && i < 200; i++) search(all[i].textContent);
    var players = document.querySelectorAll('video,audio,source');
    for (var j = 0; j < players.length; j++) {
      var p = players[j], u = p.currentSrc || p.src;
      if (u) tell(u, p.type || (p.tagName === 'AUDIO' ? 'audio/mpeg' : 'video/mp4'), p.duration, p.videoHeight);
    }
  }
  document.addEventListener('DOMContentLoaded', scripts);
  window.addEventListener('load', scripts);
})();
""".trimIndent()
}
