/*
 * Runs in every page and frame before the page's own scripts. It finds media (see PageWatcher.kt)
 * and removes ads (see AdFilter.kt), without a page being able to tell:
 *  - what the app adds to the page is taken away again before the page can look,
 *  - functions that are replaced still look like the browser's own,
 *  - when a page measures something that is hidden, it gets the size it would have.
 * Pages cannot call the app through this, and the app trusts nothing that comes from here.
 */
(function () {
  'use strict';
  var port = window['%CHANNEL%'], app = window['%BRIDGE%'];
  try { delete window['%CHANNEL%']; } catch (e) {}
  try { delete window['%BRIDGE%']; } catch (e) {}
  if (!port) return;

  // ------------------------------------------------------------------ the browser's own functions, before a page changes them
  var apply = Reflect.apply, slice = Function.prototype.call.bind(Array.prototype.slice);
  var spot = Object.getOwnPropertyDescriptor, define = Object.defineProperty;
  var later = window.setTimeout.bind(window), NativeProxy = Proxy, NativeResponse = window.Response;
  var listen = Function.prototype.call.bind(EventTarget.prototype.addEventListener);
  var findAll = Function.prototype.call.bind(Document.prototype.querySelectorAll);
  var closest = Function.prototype.call.bind(Element.prototype.closest);
  var parse = JSON.parse, write = JSON.stringify;
  var isTop = window.top === window;

  // ------------------------------------------------------------------ disguise
  var originals = new WeakMap();
  var known = originals.has.bind(originals), original = originals.get.bind(originals), remember = originals.set.bind(originals);

  /** A function that does [work] and otherwise is like [real]. */
  function like(real, work) {
    var copy = new NativeProxy(real, {apply: function (target, self, args) { return work(target, self, args); }});
    remember(copy, real);
    return copy;
  }
  /** Replaces the function [name] of [owner]. */
  function replace(owner, name, work) {
    var d = owner && spot(owner, name);
    if (!d || typeof d.value !== 'function' || !(d.configurable || d.writable)) return;
    d.value = like(d.value, work);
    try { define(owner, name, d); } catch (e) {}
  }
  /** Replaces how the property [name] of [owner] is read, and written when [put] is given. */
  function replaceGet(owner, name, work, put) {
    var d = owner && spot(owner, name);
    if (!d || !d.get || !d.configurable) return;
    d.get = like(d.get, work);
    if (put && d.set) d.set = like(d.set, put);
    define(owner, name, d);
  }
  replace(Function.prototype, 'toString', function (real, self, args) { return apply(real, known(self) ? original(self) : self, args); });

  // ------------------------------------------------------------------ requests, shared by the parts below
  var beforeFetch = [], afterFetch = [], beforeSend = [], afterLoad = [];
  var asked = new WeakMap(), fetchNow = window.fetch;

  function addressOf(thing) {
    try { return typeof thing === 'string' ? thing : thing instanceof URL ? thing.href : thing && thing.url || String(thing); } catch (e) { return ''; }
  }
  if (window.fetch) replace(window, 'fetch', function (real, self, args) {
    var url = addressOf(args[0]), more = args[1] || {}, method = String(more.method || args[0] && args[0].method || 'GET');
    for (var i = 0; i < beforeFetch.length; i++) {
      var instead = beforeFetch[i](url, method, more);
      if (instead) return Promise.resolve(instead);
    }
    var answer = apply(real, self, args);
    if (!afterFetch.length) return answer;
    var changed = answer;
    afterFetch.forEach(function (work) { changed = work(changed, url, method) || changed; });
    return changed;
  });
  replace(XMLHttpRequest.prototype, 'open', function (real, self, args) {
    try { asked.set(self, {method: String(args[0]), url: addressOf(args[1])}); } catch (e) {}
    return apply(real, self, args);
  });
  replace(XMLHttpRequest.prototype, 'send', function (real, self, args) {
    var about = asked.get(self) || {method: 'GET', url: ''};
    try {
      for (var i = 0; i < beforeSend.length; i++) if (beforeSend[i](self, about)) return undefined;
      listen(self, 'load', function () { afterLoad.forEach(function (work) { try { work(self, about); } catch (e) {} }); });
    } catch (e) {}
    return apply(real, self, args);
  });

  // ------------------------------------------------------------------ media
  (function () {
    var told = {}, count = 0;
    function tell(url, mime, seconds, height, name) {
      try {
        url = new URL(url, location.href).href;
        if (url.indexOf('http') !== 0) return;
        var key = url + '|' + (seconds ? 1 : 0);
        if (told[key] || count > 400) return;
        told[key] = 1; count++;
        port.postMessage(write({u: url, m: mime || '', d: isFinite(seconds) ? seconds : 0, h: height || 0, n: name || ''}));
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
      if (text.indexOf('"dlink"') >= 0) try { files(parse(text), 0); } catch (e) {}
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
    afterFetch.push(function (answer) {
      answer.then(function (r) {
        try {
          var mime = r.headers.get('content-type') || '', size = +(r.headers.get('content-length') || 0);
          if (media.test(mime)) tell(r.url, mime);
          if (r.url && texts.test(mime) && size < 3000000 && r.body && !r.bodyUsed) {
            r.clone().text().then(function (t) { body(r.url, mime, t); }, function () {});
          }
        } catch (e) {}
      }, function () {});
    });
    afterLoad.push(function (x) {
      var mime = x.getResponseHeader('content-type') || '';
      if (media.test(mime)) tell(x.responseURL, mime);
      if (x.responseType === '' || x.responseType === 'text') body(x.responseURL, mime, x.responseText);
      else if (x.responseType === 'json') search(write(x.response));
      else if (x.responseType === 'arraybuffer' && x.response && x.response.byteLength < 3000000) {
        var start = new Uint8Array(x.response, 0, Math.min(8, x.response.byteLength));
        if (start[0] === 35 && start[1] === 69 && start[2] === 88) tell(x.responseURL, 'application/vnd.apple.mpegurl');
      }
    });

    // Files a page makes itself only exist inside it. Pages often forget them right after the
    // tap, so the latest ones are held on to until the app has asked.
    var made = [], names = {}, said = false;
    function hello() { if (!said) { said = true; port.postMessage('hello'); } }
    replace(URL, 'createObjectURL', function (real, self, args) {
      var url = apply(real, self, args), thing = args[0];
      try {
        if (thing instanceof Blob) {
          made.push([url, thing]);
          if (made.length > 6) made.shift();
          if (thing.size < 1000000 && /mpegurl/i.test(thing.type)) thing.text().then(search, function () {});
          hello();
        }
      } catch (e) {}
      return url;
    });
    function nameOf(link) { if (link && link.href && link.hasAttribute && link.hasAttribute('download')) names[String(link.href).slice(0, 300)] = link.getAttribute('download'); }
    listen(document, 'click', function (e) { try { nameOf(e.target && e.target.closest && e.target.closest('a[download]')); } catch (e) {} }, true);
    replace(HTMLElement.prototype, 'click', function (real, self, args) { try { nameOf(self); } catch (e) {} return apply(real, self, args); });

    function save(url, ticket) {
      var name = names[url.slice(0, 300)] || '', held = made.filter(function (m) { return m[0] === url; })[0];
      // Only the frame that has it can answer; the page itself also can for what is in the address.
      if (!held && !isTop) return;
      function fail() { port.postMessage(write({ticket: ticket, failed: true, data: ''})); }
      (held ? Promise.resolve(held[1]) : fetchNow.call(window, url).then(function (r) { return r.blob(); })).then(function (blob) {
        var step = 600000;
        function next(offset) {
          var reader = new FileReader();
          reader.onerror = fail;
          reader.onload = function () {
            port.postMessage(write({ticket: ticket, name: name, mime: blob.type, size: blob.size, offset: offset, data: String(reader.result).split(',')[1] || ''}));
            if (offset + step < blob.size) later(function () { next(offset + step); }, 0);
          };
          reader.readAsDataURL(blob.slice(offset, offset + step));
        }
        next(0);
      }).catch(fail);
    }
    port.onmessage = function (e) {
      try {
        var wish = parse(e.data);
        if (wish.save) save(wish.save, wish.ticket);
        if (wish.pick !== undefined && pick) pick(wish);
      } catch (e) {}
    };
    if (isTop) hello();

    function player(event) {
      var v = event.target;
      if (v && v.currentSrc && /^(VIDEO|AUDIO)$/.test(v.tagName)) {
        tell(v.currentSrc, v.tagName === 'VIDEO' && v.videoHeight ? 'video/mp4' : 'audio/mpeg', v.duration, v.videoHeight);
      }
    }
    listen(document, 'loadedmetadata', player, true);
    listen(document, 'playing', player, true);
    function scripts() {
      var all = findAll(document, 'script:not([src])');
      for (var i = 0; i < all.length && i < 200; i++) search(all[i].textContent);
      var players = findAll(document, 'video,audio,source');
      for (var j = 0; j < players.length; j++) {
        var p = players[j], u = p.currentSrc || p.src;
        if (u) tell(u, p.type || (p.tagName === 'AUDIO' ? 'audio/mpeg' : 'video/mp4'), p.duration, p.videoHeight);
      }
    }
    listen(document, 'DOMContentLoaded', scripts);
    listen(window, 'load', scripts);
  })();

  // ------------------------------------------------------------------ swipes
  // A swipe to the side opens a panel of the app, but only when the page has no use for it itself.
  if (isTop && window.TouchEvent) try { (function () {
    function reader(owner, name) { return Function.prototype.call.bind(spot(owner, name).get); }
    var touches = reader(TouchEvent.prototype, 'touches'), across = reader(Touch.prototype, 'clientX'), along = reader(Touch.prototype, 'clientY');
    var prevented = reader(Event.prototype, 'defaultPrevented'), pathOf = Function.prototype.call.bind(Event.prototype.composedPath);
    var full = reader(Element.prototype, 'scrollWidth'), width = reader(Element.prototype, 'clientWidth'), height = reader(Element.prototype, 'clientHeight');
    var name = reader(Element.prototype, 'tagName'), kind = reader(Node.prototype, 'nodeType');
    var styleOf = window.getComputedStyle.bind(window), view = window.visualViewport, zoom = view && reader(VisualViewport.prototype, 'scale');
    var own = /^(INPUT|TEXTAREA|SELECT|CANVAS|VIDEO|AUDIO|IFRAME|OBJECT|EMBED)$/i, x = 0, y = 0, open = false;
    function used(path) {
      if (view && zoom(view) > 1.02) return true;
      if (kind(path[0]) === 1 && closest(path[0], '[contenteditable]:not([contenteditable="false"]),[role="slider"],[draggable="true"]')) return true;
      for (var i = 0; i < path.length && path[i] !== document; i++) {
        var n = path[i];
        if (kind(n) !== 1) continue;
        var tag = name(n), style = styleOf(n), touch = style.touchAction, over = style.overflowX;
        if (own.test(tag) || touch !== 'auto' && touch !== 'manipulation') return true;
        if (tag === 'BODY' || tag === 'HTML' || over === 'visible') continue;
        var more = full(n) - width(n);
        // What is cut off beside a low box is most likely the next picture of a carousel.
        if (over === 'auto' || over === 'scroll' ? more > 1 : more > width(n) * 0.2 && height(n) < window.innerHeight * 0.8) return true;
      }
      return false;
    }
    // Both run after the page's own listeners. When the page keeps an event to itself, nothing is said.
    // A page can make such events up, and must not see an error then.
    function quietly(work) { return function (e) { try { work(e); } catch (error) { open = false; } }; }
    listen(window, 'touchstart', quietly(function (e) {
      open = false;
      var t = touches(e);
      if (t.length !== 1 || prevented(e)) return;
      x = across(t[0]); y = along(t[0]); open = true;
    }), {passive: true});
    listen(window, 'touchmove', quietly(function (e) {
      if (!open) return;
      var t = touches(e), dx = Math.abs(across(t[0]) - x), dy = Math.abs(along(t[0]) - y);
      if (t.length === 1 && dx < 6 && dy < 6) return;
      open = false;
      if (t.length === 1 && dx > dy && !prevented(e) && !used(pathOf(e))) port.postMessage('swipe');
    }), {passive: true});
  })(); } catch (e) {}

  // ------------------------------------------------------------------ rules for this page
  var pick = null;
  if (!app) return;
  var rules = {off: true}, here = location.hostname;
  try {
    // Frames without an address of their own belong to the page that made them.
    if (!here && self.origin !== 'null') here = new URL(self.origin).hostname;
    var above = location.ancestorOrigins, first = above && above.length ? above[above.length - 1] : '';
    if (!here && above && above.length) here = new URL(above[0]).hostname;
    var top = isTop ? here : first && first !== 'null' ? new URL(first).hostname : here;
    rules = parse(app.rules(here, top, location.href.slice(0, 2000)));
  } catch (e) {}
  if (rules.off) return;

  // ------------------------------------------------------------------ hiding
  var letters = Math.random().toString(36).slice(2, 8), mark = 'data-' + 'abcdefghij'[Math.floor(Math.random() * 10)] + letters;
  var sheet = null, selectors = [], joined = '', judged = new WeakMap();
  try {
    sheet = new CSSStyleSheet();
    var adopted = spot(Document.prototype, 'adoptedStyleSheets');
    adopted.set.call(document, slice(adopted.get.call(document)).concat(sheet));
    // The page sees and changes a list of its own, in which ours is not.
    var own = [];
    var sync = function () { adopted.set.call(document, own.filter(Boolean).concat(sheet)); };
    var shown = new NativeProxy(own, {
      set: function (list, key, value) { list[key] = value; sync(); return true; },
      deleteProperty: function (list, key) { delete list[key]; sync(); return true; }
    });
    replaceGet(Document.prototype, 'adoptedStyleSheets',
      function (real, self, args) { return self === document ? shown : apply(real, self, args); },
      function (real, self, args) {
        if (self !== document) return apply(real, self, args);
        var next = Array.from(args[0]);
        apply(real, self, [next.concat(sheet)]);
        own.length = 0;
        next.forEach(function (one) { own.push(one); });
      });
  } catch (e) { sheet = null; }

  function hide(list) {
    if (!sheet || !list.length) return;
    if (!selectors.length) sheet.replaceSync(list.map(function (s) { return s + '{display:none!important}'; }).join('\n'));
    else list.forEach(function (s) { try { sheet.insertRule(s + '{display:none!important}', sheet.cssRules.length); } catch (e) {} });
    selectors = selectors.concat(list);
    joined = ':is(' + selectors.join(',') + ')';
    if (!works(joined)) { selectors = selectors.filter(works); joined = ':is(' + selectors.join(',') + ')'; }
    judged = new WeakMap();
  }
  var probe = document.createElement('i');
  function works(selector) { try { closest(probe, selector); return true; } catch (e) { return false; } }
  function hideOne(element) { if (!element.hasAttribute(mark)) element.setAttribute(mark, ''); }
  function addStyle(selector, style) { try { sheet.insertRule(selector + '{' + style + '}', sheet.cssRules.length); } catch (e) {} }

  /** Whether [element] is invisible because of us. Only asked when it seems to have no size. */
  function ours(element) {
    if (!joined) return false;
    try {
      var now = performance.now(), last = judged.get(element);
      if (last && now - last[0] < 400) return last[1];
      var is = !!closest(element, joined);
      judged.set(element, [now, is]);
      return is;
    } catch (e) { return false; }
  }
  /** What [read] says when nothing is hidden. Nothing is drawn in between. */
  function truth(read) {
    sheet.disabled = true;
    try { return read(); } finally { sheet.disabled = false; }
  }
  if (sheet) {
    var measure = function (isNothing) {
      return function (real, self, args) {
        var value = apply(real, self, args);
        return isNothing(value) && ours(self) ? truth(function () { return apply(real, self, args); }) : value;
      };
    };
    var zero = measure(function (v) { return !v; });
    ['offsetHeight', 'offsetWidth', 'offsetTop', 'offsetLeft', 'offsetParent'].forEach(function (name) { replaceGet(HTMLElement.prototype, name, zero); });
    ['clientHeight', 'clientWidth', 'scrollHeight', 'scrollWidth'].forEach(function (name) { replaceGet(Element.prototype, name, zero); });
    replace(Element.prototype, 'getBoundingClientRect', measure(function (v) { return !v.width && !v.height; }));
    replace(Element.prototype, 'getClientRects', measure(function (v) { return !v.length; }));
    replace(Element.prototype, 'checkVisibility', zero);
    replace(window, 'getComputedStyle', function (real, self, args) {
      var style = apply(real, self, args), element = args[0];
      if (style.display !== 'none' || !ours(element)) return style;
      return new NativeProxy(style, {
        get: function (target, key) {
          var value = truth(function () { return target[key]; });
          return typeof value !== 'function' ? value : like(value, function (f, _, given) { return truth(function () { return apply(f, target, given); }); });
        }
      });
    });
  }

  hide(['[' + mark + ']'].concat(rules.hide || [], rules.everywhere || []));

  // Rules for all sites are many thousands, so the app is asked for those that go with the names on this page.
  var seen = new Set(), names = [];
  function look(element) {
    var id = element.id, classes = element.classList;
    if (typeof id === 'string' && id && !seen.has('#' + id)) { seen.add('#' + id); names.push('#' + id); }
    for (var i = 0; classes && i < classes.length; i++) {
      var name = '.' + classes[i];
      if (!seen.has(name)) { seen.add(name); names.push(name); }
    }
  }
  function survey(root) {
    if (!rules.generic) return;
    if (root.nodeType === 1) look(root);
    var all = root.querySelectorAll ? root.querySelectorAll('[id],[class]') : [];
    for (var i = 0; i < all.length; i++) look(all[i]);
  }
  function askForNames() {
    if (!names.length) return;
    var list = names.splice(0, names.length);
    try { hide(parse(app.find(list.join('\n'), here))); } catch (e) {}
  }

  // An ad that was not loaded would leave its frame behind.
  function collapse(event) {
    var e = event.target;
    if (!e || !/^(IFRAME|IMG)$/.test(e.tagName)) return;
    try {
      var url = e.currentSrc || e.src;
      if (!/^https?:/.test(url) || e.tagName === 'IMG' && (e.naturalWidth > 3 || e.naturalHeight > 3)) return;
      if (e.tagName === 'IFRAME' && new URL(url).origin === location.origin) return;
      if (app.isAd(url, e.tagName, here)) hideOne(e);
    } catch (e) {}
  }
  listen(document, 'load', collapse, true);

  // ------------------------------------------------------------------ rules that a stylesheet cannot express
  var OPERATORS = /^:(has-text|contains|-abp-contains|style|remove|remove-attr|remove-class|upward|nth-ancestor|matches-css|matches-css-before|matches-css-after|matches-path|matches-attr|matches-media|min-text-length|others|xpath)\(/;

  function matcher(text) {
    if (!text) return function () { return true; };
    var parts = /^\/([\s\S]+)\/([a-z]*)$/.exec(text);
    if (parts) try {
      var expression = new RegExp(parts[1], parts[2].replace(/[gy]/g, ''));
      return function (s) { return expression.test(s); };
    } catch (e) { return function () { return false; }; }
    return function (s) { return String(s).indexOf(text) >= 0; };
  }
  function unquoted(text) { return /^(['"]).*\1$/.test(text) ? text.slice(1, -1) : text; }

  /** Splits a rule into plain selectors and what is done with their matches. */
  function steps(rule) {
    var list = [], css = '', i = 0, depth = 0;
    while (i < rule.length) {
      var c = rule[i];
      if (c === '\\') { css += rule.slice(i, i + 2); i += 2; continue; }
      if (c === '"' || c === "'") {
        var close = rule.indexOf(c, i + 1);
        if (close < 0) close = rule.length;
        css += rule.slice(i, close + 1); i = close + 1; continue;
      }
      var found = c === ':' && depth === 0 && OPERATORS.exec(rule.slice(i, i + 24));
      if (found) {
        if (css.trim()) list.push(['css', css]);
        css = '';
        var start = i + found[0].length, end = start, open = 1;
        while (end < rule.length && open) {
          if (rule[end] === '\\') end++; else if (rule[end] === '(') open++; else if (rule[end] === ')') open--;
          end++;
        }
        if (open) return null;
        list.push([found[1], rule.slice(start, end - 1)]);
        i = end;
        continue;
      }
      if (c === '(' || c === '[') depth++;
      if (c === ')' || c === ']') depth--;
      css += c; i++;
    }
    if (css.trim()) list.push(['css', css]);
    return list;
  }
  function filterBy(test) { return function (nodes, value) { var fits = test(value); return nodes.filter(function (n) { return n.nodeType === 1 && fits(n); }); }; }
  function styleTest(pseudo) {
    return filterBy(function (value) {
      var at = value.indexOf(':'), name = value.slice(0, at).trim(), wanted = value.slice(at + 1).trim();
      var fits = /^\/.*\/[a-z]*$/.test(wanted) ? matcher(wanted) : function (s) { return s === wanted; };
      return function (n) { return fits(window.getComputedStyle(n, pseudo).getPropertyValue(name)); };
    });
  }
  var texts = filterBy(function (value) { var fits = matcher(unquoted(value)); return function (n) { return fits(n.textContent); }; });
  var DO = {
    'css': function (nodes, value) {
      var out = new Set();
      nodes.forEach(function (n) {
        if (n === document) findAll(document, value.trim()).forEach(function (m) { out.add(m); });
        else if (/^[\s>+~]/.test(value)) {
          // What follows "+" or "~" is next to the element, so it is looked for from above it.
          var root = /^\s*[+~]/.test(value) ? n.parentElement : n;
          if (!root) return;
          n.setAttribute(mark + 'x', '');
          root.querySelectorAll('[' + mark + 'x]' + value).forEach(function (m) { out.add(m); });
          n.removeAttribute(mark + 'x');
        } else if (n.matches(value)) out.add(n);
      });
      return Array.from(out);
    },
    'has-text': texts, 'contains': texts, '-abp-contains': texts,
    'min-text-length': filterBy(function (value) { return function (n) { return n.textContent.length >= +value; }; }),
    'matches-css': styleTest(undefined), 'matches-css-before': styleTest('::before'), 'matches-css-after': styleTest('::after'),
    'matches-attr': filterBy(function (value) {
      var parts = /^"?([^"=]+|\/.+?\/)"?(?:="?(.*?)"?)?$/.exec(value) || [0, value, ''], name = /^\//.test(parts[1]) ? matcher(parts[1]) : function (s) { return s === parts[1]; }, content = matcher(parts[2] || '');
      return function (n) { return Array.from(n.attributes).some(function (a) { return name(a.name) && content(a.value); }); };
    }),
    'matches-path': function (nodes, value) { return matcher(value)(location.pathname + location.search) ? nodes : []; },
    'matches-media': function (nodes, value) { return window.matchMedia(value).matches ? nodes : []; },
    'upward': function (nodes, value) {
      var out = new Set();
      nodes.forEach(function (n) {
        if (/^\d+$/.test(value)) for (var i = +value; i > 0 && n; i--) n = n.parentElement; else n = n.parentElement && n.parentElement.closest(value);
        if (n) out.add(n);
      });
      return Array.from(out);
    },
    'others': function (nodes) {
      var keep = new Set(), out = [];
      nodes.forEach(function (n) { for (var a = n; a; a = a.parentElement) keep.add(a); n.querySelectorAll('*').forEach(function (m) { keep.add(m); }); });
      if (nodes.length) document.body.querySelectorAll('*').forEach(function (m) { if (!keep.has(m) && keep.has(m.parentElement) && nodes.indexOf(m.parentElement) < 0) out.push(m); });
      return out;
    },
    'xpath': function (nodes, value) {
      var out = [];
      nodes.forEach(function (n) {
        var found = document.evaluate(value, n, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
        for (var i = 0; i < found.snapshotLength; i++) out.push(found.snapshotItem(i));
      });
      return out;
    }
  };
  DO['nth-ancestor'] = DO.upward;
  var ENDS = {
    'style': function (n, value) { value.split(';').forEach(function (one) {
      var at = one.indexOf(':'), text = one.slice(at + 1).trim(), urgent = /!\s*important$/i.test(text);
      if (at > 0) n.style.setProperty(one.slice(0, at).trim(), text.replace(/!\s*important$/i, '').trim(), urgent ? 'important' : '');
    }); },
    'remove': function (n) { n.remove(); },
    'remove-attr': function (n, value) { var fits = matcher(value); Array.from(n.attributes).forEach(function (a) { if (value === a.name || /^\//.test(value) && fits(a.name)) n.removeAttribute(a.name); }); },
    'remove-class': function (n, value) { var fits = matcher(value); Array.from(n.classList).forEach(function (c) { if (value === c || /^\//.test(value) && fits(c)) n.classList.remove(c); }); }
  };
  var special = [];
  (rules.special || []).forEach(function (rule) {
    var list = steps(rule);
    if (!list || !list.length) return;
    if (list.length === 2 && list[0][0] === 'css' && list[1][0] === 'style') return addStyle(list[0][1], list[1][1]);
    special.push(list);
  });
  function applySpecial() {
    special.forEach(function (list) {
      try {
        var nodes = [document];
        for (var i = 0; i < list.length && nodes.length; i++) {
          var name = list[i][0], value = list[i][1];
          if (ENDS[name]) { nodes.forEach(function (n) { if (n.nodeType === 1) ENDS[name](n, value); }); return; }
          if (nodes[0] === document && name !== 'css' && name !== 'matches-path' && name !== 'matches-media' && name !== 'xpath') nodes = Array.from(findAll(document, '*'));
          nodes = DO[name](nodes, value);
        }
        nodes.forEach(function (n) { if (n.nodeType === 1) hideOne(n); });
      } catch (e) {}
    });
  }

  // ------------------------------------------------------------------ keeping up with the page
  var changed = [], waiting = false;
  function work() {
    waiting = false;
    changed.splice(0, changed.length).forEach(function (n) { if (n.isConnected) survey(n); });
    askForNames();
    if (special.length) applySpecial();
  }
  new MutationObserver(function (records) {
    for (var i = 0; i < records.length; i++) for (var n = records[i].addedNodes, j = 0; j < n.length; j++) if (n[j].nodeType === 1) changed.push(n[j]);
    if (changed.length && !waiting) { waiting = true; later(work, special.length ? 90 : 25); }
  }).observe(document, {childList: true, subtree: true});
  listen(document, 'DOMContentLoaded', function () { changed.push(document.documentElement); work(); });

  // ------------------------------------------------------------------ choosing something to hide by hand
  var chosen = null;
  function nameFor(element) {
    function esc(s) { return CSS.escape(s); }
    function one(e) {
      if (e.id && !/\d{3}/.test(e.id)) return '#' + esc(e.id);
      var names = Array.from(e.classList).filter(function (c) { return !/\d{3}|^(active|open|show|hover|focus)/.test(c); }).slice(0, 3);
      return e.localName + names.map(function (c) { return '.' + esc(c); }).join('');
    }
    var path = one(element), e = element;
    while (e.parentElement && e !== document.body && findAll(document, path).length > 1 && path.split('>').length < 6) {
      var last = one(e), same = Array.from(e.parentElement.children).filter(function (s) { return s.matches(last); });
      if (same.length > 1 && path.split('>').length === 1) path = last + ':nth-of-type(' + (Array.from(e.parentElement.children).filter(function (s) { return s.localName === e.localName; }).indexOf(e) + 1) + ')';
      e = e.parentElement;
      path = one(e) + '>' + path;
      if (/^#/.test(path)) break;
    }
    return path;
  }
  pick = function (wish) {
    var cover = document.getElementById(mark), frame = cover && cover.firstChild;
    function show() {
      var r = chosen.getBoundingClientRect();
      frame.style.cssText = 'all:initial;position:fixed;box-sizing:border-box;pointer-events:none;background:rgba(93,242,194,.28);border:2px solid #5DF2C2;border-radius:4px;left:' + r.left + 'px;top:' + r.top + 'px;width:' + r.width + 'px;height:' + r.height + 'px';
      port.postMessage(write({picked: nameFor(chosen), more: chosen.parentElement && chosen.parentElement !== document.body && chosen.parentElement !== document.documentElement ? 1 : 0}));
    }
    if (wish.pick === 'start') {
      if (cover) cover.remove();
      cover = document.createElement('div'); cover.id = mark;
      cover.style.cssText = 'all:initial;position:fixed;inset:0;z-index:2147483647;touch-action:pan-y;cursor:crosshair';
      frame = document.createElement('div'); cover.appendChild(frame);
      listen(cover, 'click', function (e) {
        e.preventDefault(); e.stopPropagation();
        cover.style.pointerEvents = 'none';
        var under = document.elementFromPoint(e.clientX, e.clientY);
        cover.style.pointerEvents = '';
        if (under && under !== document.body && under !== document.documentElement) { chosen = under; show(); }
      }, true);
      document.documentElement.appendChild(cover);
    } else if (wish.pick === 'more') {
      if (cover && chosen && chosen.parentElement && chosen.parentElement !== document.body) { chosen = chosen.parentElement; show(); }
    } else {
      if (cover) cover.remove();
      if (wish.pick === 'hide' && wish.selector) hide([wish.selector]);
      chosen = null;
    }
  };

  // ------------------------------------------------------------------ small programs the lists ask for
  var programs = {};
  /*PROGRAMS*/
  (rules.programs || []).forEach(function (call) {
    var run = programs[call[0].replace(/\.js$/, '')];
    if (run) try { run.apply(null, call.slice(1)); } catch (e) {}
  });
})();
