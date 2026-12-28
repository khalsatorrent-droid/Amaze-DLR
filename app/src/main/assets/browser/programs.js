/*
 * The programs that filter lists call by name, such as "site.example##+js(set, adblock, false)".
 * Written for this app after their description in uBlock Origin's documentation. This is put
 * into page.js, whose helpers it uses. Only those a list asks for on a site are run there.
 */
  var secret = 'e' + Math.random().toString(36).slice(2);
  // Listens from the start, so that a page's own listeners never hear of it.
  if (rules.programs && rules.programs.length) listen(window, 'error', function (e) { if (String(e.message).indexOf(secret) >= 0) { e.preventDefault(); e.stopImmediatePropagation(); } }, true);
  function nothing() {}
  function not(text) {
    var no = /^!/.test(text || ''), fits = matcher(no ? text.slice(1) : text);
    return function (s) { return fits(s) !== no; };
  }
  /** Stops the script that is running, without anything in the console. */
  function abort() {
    throw new ReferenceError(secret);
  }
  function sourceOf(f) { try { return typeof f === 'function' ? apply(Function.prototype.toString, f, []) : typeof f === 'object' && f && f.handleEvent ? String(f.handleEvent) : String(f); } catch (e) { return ''; } }

  /** What a list may put in place of something. [free] allows any value. */
  function valueOf(text, free) {
    var fixed = {'undefined': undefined, 'false': false, 'true': true, 'null': null, "''": '', '': '', 'yes': 'yes', 'no': 'no', '[]': [], 'emptyArr': [], '{}': {}, 'emptyObj': {},
      'noopFunc': function () {}, 'trueFunc': function () { return true; }, 'falseFunc': function () { return false; }, 'emptyStr': '',
      'throwFunc': function () { throw ''; }, 'noopCallbackFunc': function () { return function () {}; },
      'noopPromiseResolve': function () { return Promise.resolve(new NativeResponse()); }, 'noopPromiseReject': function () { return Promise.reject(); }};
    if (Object.prototype.hasOwnProperty.call(fixed, text)) return {value: fixed[text]};
    if (/^-?\d+(\.\d+)?$/.test(text) && (free || Math.abs(+text) <= 32767)) return {value: +text};
    if (free) {
      if (/^json:/.test(text)) return {value: parse(text.slice(5))};
      if (/^\{.*\}$/.test(text)) try { var o = parse(text); return 'value' in o ? {value: o.value} : {value: o}; } catch (e) {}
      if (text === '$now$') return {value: Date.now()};
      if (text === '$currentDate$') return {value: String(new Date())};
      return {value: text};
    }
    return null;
  }

  /** Calls [arrive] with the owner and name of the last part of "a.b.c", as soon as there is an "a.b". */
  function reach(owner, chain, arrive) {
    var dot = chain.indexOf('.');
    if (dot < 0) return arrive(owner, chain);
    var name = chain.slice(0, dot), rest = chain.slice(dot + 1), now = owner[name];
    if (now !== null && (typeof now === 'object' || typeof now === 'function')) return reach(now, rest, arrive);
    var d = spot(owner, name);
    if (d && !d.configurable) return;
    var held = now;
    define(owner, name, {configurable: true, enumerable: true, get: like(nothing, function () { return held; }), set: like(nothing, function (f, self, args) {
      held = args[0];
      if (held !== null && (typeof held === 'object' || typeof held === 'function')) try { reach(held, rest, arrive); } catch (e) {}
    })});
  }
  function constant(chain, text, free) {
    var given = valueOf(text, free);
    if (!given || !chain) return;
    var value = given.value;
    function other(now) { return value !== undefined && value !== null && now !== undefined && now !== null && typeof now !== typeof value; }
    reach(window, chain, function (owner, name) {
      if (other(owner[name])) return;
      var d = spot(owner, name);
      if (d && !d.configurable) { if (d.writable) owner[name] = value; return; }
      define(owner, name, {configurable: true, enumerable: true, get: like(nothing, function () { return value; }), set: like(nothing, function (f, self, args) { if (other(args[0])) value = args[0]; })});
    });
  }
  programs['set'] = programs['set-constant'] = function (chain, text) { constant(chain, text === undefined ? '' : text, false); };
  programs['trusted-set'] = programs['trusted-set-constant'] = function (chain, text) { constant(chain, text === undefined ? '' : text, true); };

  programs['aopr'] = programs['abort-on-property-read'] = function (chain) {
    reach(window, chain, function (owner, name) {
      var d = spot(owner, name);
      if (d && !d.configurable) return;
      define(owner, name, {configurable: true, get: like(nothing, abort), set: like(nothing, nothing)});
    });
  };
  programs['aopw'] = programs['abort-on-property-write'] = function (chain) {
    reach(window, chain, function (owner, name) {
      try { delete owner[name]; } catch (e) {}
      define(owner, name, {configurable: true, get: like(nothing, nothing), set: like(nothing, abort)});
    });
  };
  programs['acs'] = programs['acis'] = programs['abort-current-script'] = programs['abort-current-inline-script'] = function (chain, needle, context) {
    var fits = matcher(needle), place = context ? matcher(context) : null;
    function check() {
      var script = document.currentScript;
      if (!script || script.localName !== 'script') return;
      if (place && !place(script.src || '')) return;
      var text = script.textContent;
      if (!text.trim() && /^data:/.test(script.src)) try {
        var cut = script.src.indexOf(','), body = script.src.slice(cut + 1);
        text = /base64$/.test(script.src.slice(0, cut)) ? atob(decodeURIComponent(body)) : decodeURIComponent(body);
      } catch (e) {}
      if (fits(text)) abort();
    }
    reach(window, chain, function (owner, name) {
      var holder = owner;
      while (holder && !spot(holder, name)) holder = Object.getPrototypeOf(holder);
      var d = holder && spot(holder, name), value = d && 'value' in d ? d.value : undefined;
      if (spot(owner, name) && !spot(owner, name).configurable) return;
      define(owner, name, {configurable: true, enumerable: d ? d.enumerable : true,
        get: like(nothing, function () { check(); return d && d.get ? apply(d.get, owner, []) : value; }),
        set: like(nothing, function (f, self, args) { check(); if (d && d.set) apply(d.set, owner, args); else value = args[0]; })});
    });
  };
  programs['aost'] = programs['abort-on-stack-trace'] = function (chain, needle) {
    var fits = matcher(needle), page = location.href.replace(/#.*/, '');
    function check() {
      var stack = String(new Error().stack).split('\n').slice(3).map(function (line) { return line.trim().split(page).join('inlineScript').replace(/<anonymous>/g, 'injectedScript'); }).join('\n');
      if (fits(stack)) abort();
    }
    reach(window, chain, function (owner, name) {
      var d = spot(owner, name), value = owner[name];
      if (d && !d.configurable) return;
      define(owner, name, {configurable: true, enumerable: true, get: like(nothing, function () { check(); return value; }), set: like(nothing, function (f, self, args) { check(); value = args[0]; })});
    });
  };

  // Timers and events
  function timer(name, needle, delay, change) {
    if (!needle && !delay) return;
    var fits = not(needle), no = /^!/.test(delay || ""), wait = String(delay || "").replace("!", "");
    replace(window, name, function (real, self, args) {
      if (fits(sourceOf(args[0])) && (!wait || (String(args[1] === undefined ? 0 : args[1]) === wait) !== no)) args = change(args);
      return apply(real, self, args);
    });
  }
  function silence(args) { args = slice(args); args[0] = nothing; return args; }
  programs['nostif'] = programs['no-setTimeout-if'] = programs['prevent-setTimeout'] = function (needle, delay) { timer('setTimeout', needle, delay, silence); };
  programs['nosiif'] = programs['no-setInterval-if'] = programs['prevent-setInterval'] = function (needle, delay) { timer('setInterval', needle, delay, silence); };
  programs['norafif'] = programs['prevent-requestAnimationFrame'] = function (needle) { timer('requestAnimationFrame', needle, '', silence); };
  function hurry(name) {
    return function (needle, delay, factor) {
      var fits = matcher(needle), wait = delay === '*' ? -1 : +(delay || 1000), by = Math.min(50, Math.max(0.001, +factor || 0.05));
      replace(window, name, function (real, self, args) {
        if ((wait === -1 || +args[1] === wait) && fits(sourceOf(args[0]))) { args = slice(args); args[1] = args[1] * by; }
        return apply(real, self, args);
      });
    };
  }
  programs['nano-stb'] = programs['adjust-setTimeout'] = hurry('setTimeout');
  programs['nano-sib'] = programs['adjust-setInterval'] = hurry('setInterval');
  programs['aeld'] = programs['addEventListener-defuser'] = programs['prevent-addEventListener'] = function (type, needle) {
    var types = matcher(type), fits = matcher(needle);
    replace(EventTarget.prototype, 'addEventListener', function (real, self, args) {
      if (types(String(args[0])) && fits(sourceOf(args[1]))) return undefined;
      return apply(real, self, args);
    });
  };

  // Requests
  function wanted(text) {
    var tests = [];
    String(text || '').split(/\s+/).forEach(function (part) {
      if (!part) return;
      var at = /^([a-z]+):(?!\/\/)/i.exec(part);
      tests.push(at ? [at[1], not(part.slice(at[0].length))] : ['url', not(part)]);
    });
    return function (url, method, more) {
      return tests.length > 0 && tests.every(function (t) { return t[1](String(t[0] === 'url' ? url : t[0] === 'method' ? method : more && more[t[0]] || '')); });
    };
  }
  function bodyFor(kind) {
    var length = /^length:(\d+)/.exec(kind || '');
    if (length) return new Array(Math.min(+length[1], 500000) + 1).join('x');
    return {'emptyObj': '{}', 'emptyArr': '[]', 'true': 'true', 'false': 'false', 'none': ''}[kind || ''] || '';
  }
  function answer(url, body, type) {
    var r = new NativeResponse(body, {status: 200, statusText: 'OK', headers: {'content-type': 'text/plain'}});
    try { define(r, 'url', {value: new URL(url, location.href).href}); if (type) define(r, 'type', {value: type}); } catch (e) {}
    return r;
  }
  programs['no-fetch-if'] = programs['prevent-fetch'] = programs['trusted-prevent-fetch'] = function (what, body, type) {
    var fits = wanted(what);
    beforeFetch.push(function (url, method, more) { return fits(url, method, more) ? answer(url, bodyFor(body), /^[a-z]+$/.test(type || '') ? type : more.mode === 'no-cors' ? 'basic' : '') : null; });
  };
  programs['no-xhr-if'] = programs['prevent-xhr'] = programs['trusted-prevent-xhr'] = function (what, body) {
    var fits = wanted(what);
    beforeSend.push(function (x, about) {
      if (!fits(about.url, about.method)) return false;
      var text = bodyFor(body), value = x.responseType === 'json' ? parse(text || '{}') : x.responseType === 'blob' ? new Blob([text]) : x.responseType === 'arraybuffer' ? new ArrayBuffer(text.length) : text;
      var facts = {readyState: 4, status: 200, statusText: 'OK', response: value, responseURL: new URL(about.url, location.href).href};
      if (x.responseType === '' || x.responseType === 'text') facts.responseText = text;
      Object.keys(facts).forEach(function (key) { define(x, key, {configurable: true, value: facts[key]}); });
      later(function () { ['readystatechange', 'load', 'loadend'].forEach(function (name) { x.dispatchEvent(name === 'readystatechange' ? new Event(name) : new ProgressEvent(name)); }); }, 1);
      return true;
    });
  };
  function changeAnswers(change, what) {
    var fits = what ? wanted(what) : function () { return true; };
    afterFetch.push(function (promise, url, method) {
      if (!fits(url, method)) return promise;
      return promise.then(function (r) {
        if (!r.ok || /^(opaque|error)/.test(r.type)) return r;
        return r.clone().text().then(function (text) {
          var next = change(text);
          if (next === text) return r;
          var copy = new NativeResponse(next, {status: r.status, statusText: r.statusText, headers: r.headers});
          try { ['url', 'type', 'redirected'].forEach(function (key) { define(copy, key, {value: r[key]}); }); } catch (e) {}
          return copy;
        }, function () { return r; });
      });
    });
  }
  function changeLoads(change, what) {
    var fits = what ? wanted(what) : function () { return true; }, done = new WeakMap(), body = spot(XMLHttpRequest.prototype, 'response'), plain = spot(XMLHttpRequest.prototype, 'responseText');
    function changedText(x) {
      var about = asked.get(x);
      if (x.readyState !== 4 || !about || !fits(about.url, about.method)) return null;
      if (done.has(x)) return done.get(x);
      var json = x.responseType === 'json', text = json ? write(apply(body.get, x, [])) : x.responseType === '' || x.responseType === 'text' ? apply(plain.get, x, []) : null;
      var next = typeof text === 'string' ? change(text) : null, result = next === null || next === text ? null : json ? parse(next) : next;
      done.set(x, result);
      return result;
    }
    ['response', 'responseText'].forEach(function (name) {
      replaceGet(XMLHttpRequest.prototype, name, function (real, self, args) {
        var value = apply(real, self, args), next = null;
        try { next = changedText(self); } catch (e) {}
        return next === null ? value : next;
      });
    });
    replace(XMLHttpRequest.prototype, 'open', function (real, self, args) { done.delete(self); return apply(real, self, args); });
  }
  function swapper(pattern, replacement) {
    var parts = /^\/([\s\S]+)\/([a-z]*)$/.exec(pattern || ''), what = parts ? new RegExp(parts[1], parts[2]) : pattern;
    if (pattern === '*' || !pattern) return function () { return replacement || ''; };
    return function (text) { return text.replace(what, parts ? replacement || '' : function () { return replacement || ''; }); };
  }
  programs['trusted-rpfr'] = programs['trusted-replace-fetch-response'] = function (pattern, replacement, what) { changeAnswers(swapper(pattern, replacement), what); };
  programs['trusted-replace-xhr-response'] = function (pattern, replacement, what) { changeLoads(swapper(pattern, replacement), what); };

  // Data
  /** Removes "a.b" from [value]. "[]" is every entry of a list, "[-]" removes entries that have the rest, "*" is any name. */
  function prune(value, path) {
    var done = false;
    (function walk(o, parts) {
      if (o === null || typeof o !== 'object') return;
      var name = parts[0], rest = parts.slice(1);
      if (name === '[]' || name === '*' || name === '{}') { Object.keys(o).forEach(function (key) { if (rest.length) walk(o[key], rest); else { delete o[key]; done = true; } }); return; }
      if (name === '[-]' || name === '{-}') { if (Array.isArray(o)) for (var i = o.length; i--;) if (has(o[i], rest)) { o.splice(i, 1); done = true; } return; }
      if (!Object.prototype.hasOwnProperty.call(o, name)) return;
      if (rest.length) walk(o[name], rest); else { delete o[name]; done = true; }
    })(value, path.split('.'));
    return done;
  }
  function has(value, parts) {
    if (!parts.length) return true;
    if (value === null || typeof value !== 'object') return false;
    if (/^(\[\]|\*|\{\})$/.test(parts[0])) return Object.keys(value).some(function (key) { return has(value[key], parts.slice(1)); });
    return Object.prototype.hasOwnProperty.call(value, parts[0]) && has(value[parts[0]], parts.slice(1));
  }
  function pruner(paths, needed) {
    var all = String(paths || '').split(/\s+/).filter(Boolean), must = String(needed || '').split(/\s+/).filter(Boolean);
    return function (value) {
      if (value === null || typeof value !== 'object' || !must.every(function (p) { return has(value, p.split('.')); })) return false;
      return all.map(function (p) { return prune(value, p); }).some(Boolean);
    };
  }
  programs['json-prune'] = function (paths, needed) {
    var work = pruner(paths, needed);
    replace(JSON, 'parse', function (real, self, args) { var value = apply(real, self, args); try { work(value); } catch (e) {} return value; });
    replace(NativeResponse.prototype, 'json', function (real, self, args) { return apply(real, self, args).then(function (value) { try { work(value); } catch (e) {} return value; }); });
  };
  function pruneText(paths, needed) {
    var work = pruner(paths, needed);
    return function (text) { try { var value = parse(text); return work(value) ? write(value) : text; } catch (e) { return text; } };
  }
  function option(args, name) { var at = args.indexOf(name); return at < 0 ? '' : args[at + 1]; }
  programs['json-prune-fetch-response'] = function (paths, needed) { changeAnswers(pruneText(paths, needed), option(slice(arguments), 'propsToMatch')); };
  programs['json-prune-xhr-response'] = function (paths, needed) { changeLoads(pruneText(paths, needed), option(slice(arguments), 'propsToMatch')); };
  /**
   * Reads "..items.*[?.kind=="ad"]" and the like: a way to parts of the data, which are removed,
   * or changed when "=value" or "+={...}" follows.
   */
  function editor(text) {
    text = String(text || '').trim().replace(/^v2:/, '');
    var at = 0;
    function name() {
      if (text[at] === '*') { at++; return function () { return true; }; }
      if (text[at] === '/') {
        var end = at + 1;
        while (end < text.length && (text[end] !== '/' || text[end - 1] === '\\')) end++;
        var expression = new RegExp(text.slice(at + 1, end));
        at = end + 1;
        return function (key) { return expression.test(key); };
      }
      var word = /^[\w$-]+/.exec(text.slice(at))[0];
      at += word.length;
      return function (key) { return key === word; };
    }
    function value() {
      var rest = text.slice(at), found = /^(?:"(?:[^"\\]|\\.)*"|'[^']*'|-?[\d.]+|true|false|null)/.exec(rest);
      if (!found) throw new Error();
      at += found[0].length;
      return found[0][0] === "'" ? found[0].slice(1, -1) : parse(found[0]);
    }
    function way() {
      var steps = [];
      for (;;) {
        var c = text[at];
        if (c === '$' && !steps.length) at++;
        else if (c === '.') { var deep = text[at + 1] === '.'; at += deep ? 2 : 1; if (text[at] !== '[') steps.push([deep ? 'deep' : 'name', name()]); }
        else if (c === '/' || c === '*' && text[at + 1] !== '=') steps.push(['name', name()]);
        else if (c === '[' && text[at + 1] === '?') {
          at += 2;
          var no = text[at] === '!'; if (no) at++;
          var inner = way(), sign = /^(==|!=|\*=|\^=|\$=|>=|<=|=(?=\/)|>|<)/.exec(text.slice(at)), wanted;
          if (sign) { at += sign[0].length; wanted = sign[0] === '=' ? name() : value(); }
          if (text[at++] !== ']') throw new Error();
          steps.push(['if', inner, sign && sign[0], wanted, no]);
        } else return steps;
      }
    }
    function compare(v, sign, wanted) {
      switch (sign) {
        case '==': return v === wanted; case '!=': return v !== wanted; case '=': return wanted(String(v));
        case '*=': return String(v).indexOf(wanted) >= 0; case '^=': return String(v).indexOf(wanted) === 0; case '$=': return String(v).slice(-String(wanted).length) === String(wanted);
        case '>': return v > wanted; case '<': return v < wanted; case '>=': return v >= wanted; case '<=': return v <= wanted;
      }
      return true;
    }
    function follow(steps, places) {
      steps.forEach(function (step) {
        var next = [];
        function children(o, fits) { if (o !== null && typeof o === 'object') Object.keys(o).forEach(function (key) { if (fits(key)) next.push([o, key]); }); }
        function deep(o, fits) { if (o === null || typeof o !== 'object') return; children(o, fits); Object.keys(o).forEach(function (key) { deep(o[key], fits); }); }
        places.forEach(function (p) {
          var v = p[0][p[1]];
          if (step[0] === 'name') children(v, step[1]);
          else if (step[0] === 'deep') deep(v, step[1]);
          else if (follow(step[1], [[{v: v}, 'v']]).some(function (q) { return compare(q[0][q[1]], step[2], step[3]); }) !== step[4]) next.push(p);
        });
        places = next;
      });
      return places;
    }
    var steps, change = null, swap = null, given;
    try {
      steps = way();
      var rest = text.slice(at), form = /^(\+?=)([\s\S]*)$/.exec(rest);
      if (form && /^repl\(/.test(form[2])) { swap = parse(form[2].slice(5, -1)); change = '='; }
      else if (form) { change = form[1]; given = form[2]; parse(given); }
      else if (rest) return null;
    } catch (e) { return null; }
    return function (data) {
      var holder = {data: data}, places = follow(steps, [[holder, 'data']]);
      for (var i = places.length; i--;) {
        var o = places[i][0], key = places[i][1];
        if (swap) o[key] = String(o[key]).replace(new RegExp(swap.regex || swap.pattern, swap.flags || ''), swap.replacement);
        else if (change === '=') o[key] = parse(given);
        else if (change) Object.assign(o[key], parse(given));
        else if (Array.isArray(o)) o.splice(+key, 1);
        else delete o[key];
      }
      return places.length > 0;
    };
  }
  function editText(path) {
    var work = editor(path);
    return function (text) { if (!work) return text; try { var value = parse(text); return work(value) ? write(value) : text; } catch (e) { return text; } };
  }
  ['', 'trusted-'].forEach(function (kind) {
    programs[kind + 'json-edit'] = function (path) {
      var work = editor(path), fits = matcher(option(slice(arguments), 'matches'));
      if (!work) return;
      replace(JSON, 'parse', function (real, self, args) { var value = apply(real, self, args); try { if (fits(String(args[0]))) work(value); } catch (e) {} return value; });
      replace(NativeResponse.prototype, 'json', function (real, self, args) { return apply(real, self, args).then(function (value) { try { if (fits(write(value))) work(value); } catch (e) {} return value; }); });
    };
    programs[kind + 'json-edit-fetch-response'] = function (path) { changeAnswers(editText(path), option(slice(arguments), 'propsToMatch')); };
    programs[kind + 'json-edit-xhr-response'] = function (path) { changeLoads(editText(path), option(slice(arguments), 'propsToMatch')); };
  });
  programs['edit-object-on-setter'] = function (chain, path) {
    var work = editor(path);
    if (work) reach(window, chain, function (owner, name) {
      var held = owner[name];
      define(owner, name, {configurable: true, enumerable: true, get: like(nothing, function () { return held; }), set: like(nothing, function (f, self, args) { held = args[0]; try { work(held); } catch (e) {} })});
    });
  };
  programs['xml-prune'] = function (selector, needed, where) {
    var way = /^xpath\(([\s\S]+)\)$/.exec(selector || '');
    function change(text) {
      if (!/^\s*</.test(text)) return text;
      try {
        var page = new DOMParser().parseFromString(text, 'text/xml'), gone = [];
        if (page.querySelector('parsererror') || needed && !page.querySelector(needed)) return text;
        if (way) { var all = page.evaluate(way[1], page, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null); for (var i = 0; i < all.snapshotLength; i++) gone.push(all.snapshotItem(i)); }
        else gone = Array.from(page.querySelectorAll(selector));
        gone.forEach(function (n) { if (n.nodeType === 2) n.ownerElement.removeAttribute(n.nodeName); else n.remove(); });
        return gone.length ? new XMLSerializer().serializeToString(page) : text;
      } catch (e) { return text; }
    }
    changeAnswers(change, where);
    changeLoads(change, where);
  };
  programs['m3u-prune'] = function (pattern, where) {
    var parts = /^\/([\s\S]+)\/([a-z]*)$/.exec(pattern || ''), whole = parts && /[gms]/.test(parts[2]) ? new RegExp(parts[1], parts[2]) : null, fits = matcher(pattern);
    function change(text) {
      if (text.indexOf('#EXTM3U') < 0) return text;
      if (whole) return text.replace(whole, '');
      // A piece of the video is described in the lines above its address.
      var out = [], about = [];
      text.split(/\r?\n/).forEach(function (line) {
        if (/^#(EXTINF|EXT-X-DISCONTINUITY$|EXT-X-BYTERANGE|EXT-X-PROGRAM-DATE-TIME)/.test(line)) { about.push(line); return; }
        if (line && line[0] !== '#' && fits(line)) { about = []; return; }
        out = out.concat(about, line); about = [];
      });
      return out.concat(about).join('\n');
    }
    changeAnswers(change, where);
    changeLoads(change, where);
  };
  programs['trusted-suppress-native-method'] = function (chain, signature, how) {
    var fits = String(signature || '').split(/\s+\|\s+/).map(function (one) {
      if (!one) return function () { return true; };
      if (/^".*"$/.test(one)) return function (v) { return String(v).indexOf(one.slice(1, -1)) >= 0; };
      return matcher(one);
    });
    reach(window, chain, function (owner, name) {
      replace(owner, name, function (real, self, args) {
        var is = args.length >= fits.length && fits.every(function (fit, i) { try { return fit(typeof args[i] === 'string' ? args[i] : String(args[i])); } catch (e) { return false; } });
        if (!is) return apply(real, self, args);
        if (how === 'prevent') return undefined;
        abort();
      });
    });
  };
  programs['trusted-replace-outbound-text'] = function (chain, pattern, replacement) {
    var swap = swapper(pattern, replacement === "''" ? '' : replacement), fits = matcher(option(slice(arguments), 'condition'));
    reach(window, chain, function (owner, name) {
      replace(owner, name, function (real, self, args) {
        var text = apply(real, self, args);
        return typeof text === 'string' && fits(text) ? swap(text) : text;
      });
    });
  };
  programs['prevent-innerHTML'] = function (selector, needle) {
    var fits = not(needle);
    replaceGet(Element.prototype, 'innerHTML', function (real, self, args) { return apply(real, self, args); }, function (real, self, args) {
      try { if ((!selector || self.matches(selector)) && fits(String(args[0]))) return undefined; } catch (e) {}
      return apply(real, self, args);
    });
  };
  programs['noeval'] = function () { replace(window, 'eval', nothing); };
  programs['noeval-if'] = programs['prevent-eval-if'] = function (needle) {
    var fits = matcher(needle);
    replace(window, 'eval', function (real, self, args) { return fits(String(args[0])) ? undefined : apply(real, self, args); });
  };
  programs['trusted-replace-argument'] = function (chain, position, text) {
    var args = slice(arguments), condition = matcher(option(args, 'condition')), swap = /^repl:\/(.+)\/(.*)\/([a-z]*)$/.exec(text || ''), given = swap ? null : valueOf(text, true), at = position === 'this' ? -1 : +position;
    reach(window, chain, function (owner, name) {
      replace(owner, name, function (real, self, given0) {
        var list = slice(given0), old = at < 0 ? self : list[at];
        if (condition(typeof old === 'string' ? old : sourceOf(old))) {
          var next = swap ? String(old).replace(new RegExp(swap[1], swap[3]), swap[2]) : given.value;
          if (at < 0) self = next; else list[at] = next;
        }
        return apply(real, self, list);
      });
    });
  };

  // Windows
  programs['nowoif'] = programs['no-window-open-if'] = programs['window.open-defuser'] = programs['prevent-window-open'] = function (pattern, delay) {
    var old = pattern === '0' || pattern === '1', fits = old ? (pattern === '1' ? matcher(delay) : function (s) { return !matcher(delay)(s); }) : not(pattern);
    replace(window, 'open', function (real, self, args) {
      if (!fits(slice(args).join(' '))) return apply(real, self, args);
      // A window that seems to have opened, because pages complain when they get none.
      var fake = {closed: false, opener: window, name: '', length: 0, location: {href: String(args[0] || 'about:blank')}, document: document.implementation.createHTMLDocument('')};
      ['focus', 'blur', 'postMessage', 'moveTo', 'resizeTo', 'print', 'stop'].forEach(function (name) { fake[name] = like(nothing, nothing); });
      fake.close = like(nothing, function () { fake.closed = true; });
      fake.window = fake.self = fake;
      return fake;
    });
  };
  programs['window-close-if'] = programs['close-window'] = function (path) { if (matcher(path)(location.pathname + location.search)) window.close(); };
  programs['disable-newtab-links'] = function () { listen(document, 'click', function (e) { var a = e.target.closest && e.target.closest('a[target="_blank"]'); if (a) e.preventDefault(); }, true); };
  programs['refresh-defuser'] = programs['prevent-refresh'] = function () {
    whenReady('', function () { findAll(document, 'meta[http-equiv="refresh" i][content]').forEach(function (m) { m.remove(); later(function () { window.stop(); }, 3000); }); });
  };
  programs['nowebrtc'] = function () {
    if (window.RTCPeerConnection) window.RTCPeerConnection = new NativeProxy(window.RTCPeerConnection, {construct: function () {
      var fake = {}; ['close', 'createDataChannel', 'createOffer', 'setRemoteDescription', 'addEventListener', 'setLocalDescription'].forEach(function (name) { fake[name] = function () { return name === 'createDataChannel' ? {close: nothing, send: nothing} : undefined; }; });
      return fake;
    }});
  };

  // Elements
  function whenReady(when, work) {
    function go() { try { work(); } catch (e) {} }
    if (/complete/.test(when || '')) { if (document.readyState === 'complete') go(); else listen(window, 'load', go); }
    else if (/asap/.test(when || '')) { go(); listen(document, 'DOMContentLoaded', go); }
    else if (document.readyState === 'loading') listen(document, 'DOMContentLoaded', go); else go();
    if (/stay/.test(when || '')) new MutationObserver(go).observe(document, {childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'id', 'style', 'href', 'src']});
  }
  programs['ra'] = programs['remove-attr'] = function (names, selector, when) {
    var list = String(names).split(/\s*\|\s*/), where = selector || list.map(function (n) { return '[' + n + ']'; }).join(',');
    whenReady(when, function () { findAll(document, where).forEach(function (n) { list.forEach(function (name) { if (n.hasAttribute(name)) n.removeAttribute(name); }); }); });
  };
  programs['rc'] = programs['remove-class'] = function (names, selector, when) {
    var list = String(names).split(/\s*\|\s*/), where = selector || list.map(function (n) { return '.' + CSS.escape(n); }).join(',');
    whenReady(when, function () { findAll(document, where).forEach(function (n) { list.forEach(function (name) { if (n.classList.contains(name)) n.classList.remove(name); }); }); });
  };
  programs['set-attr'] = programs['trusted-set-attr'] = function (selector, name, value) {
    whenReady('', function () { findAll(document, selector).forEach(function (n) { if (!/^on|^srcdoc$/i.test(name)) n.setAttribute(name, value || ''); }); });
  };
  function eachText(name, work) {
    var tag = matcher(/^\//.test(name) ? name : '/^' + name + '$/i');
    function visit(n) { if (n.nodeType !== 9 && tag(n.nodeName)) try { work(n); } catch (e) {} }
    new MutationObserver(function (records) {
      records.forEach(function (r) { r.addedNodes.forEach(function (n) { visit(n); if (n.nodeType === 1 && n.firstElementChild) n.querySelectorAll('*').forEach(visit); }); });
    }).observe(document, {childList: true, subtree: true});
  }
  function putText(n, text) {
    try { n.textContent = text; } catch (e) {
      // Pages may only allow script text that a policy has made.
      n.textContent = window.trustedTypes.createPolicy(secret + Math.random(), {createScript: function (s) { return s; }}).createScript(text);
    }
  }
  programs['rmnt'] = programs['remove-node-text'] = function (name, needle) {
    var fits = matcher(needle), also = matcher(option(slice(arguments), 'condition') || option(slice(arguments), 'includes'));
    eachText(name, function (n) { if (n.textContent && fits(n.textContent) && also(n.textContent)) putText(n, ''); });
  };
  programs['rpnt'] = programs['trusted-rpnt'] = programs['replace-node-text'] = programs['trusted-replace-node-text'] = function (name, pattern, replacement) {
    var swap = swapper(pattern, String(replacement || '').replace(/\$now\$/g, String(Date.now()))), condition = matcher(option(slice(arguments), 'condition') || option(slice(arguments), 'includes'));
    eachText(name, function (n) { var text = n.textContent; if (!text || !condition(text)) return; var next = swap(text); if (next !== text) putText(n, next); });
  };
  programs['href-sanitizer'] = programs['urlskip'] = function (selector, source) {
    function target(a) {
      if (!source || source === 'text') return a.textContent.trim().replace(/[^\x21-\x7e]+/g, '');
      if (/^\[.+\]$/.test(source)) return a.getAttribute(source.slice(1, -1)) || '';
      if (source[0] === '?') return new URL(a.href, location.href).searchParams.get(source.slice(1).split(/\s/)[0]) || '';
      return '';
    }
    whenReady('stay', function () { findAll(document, selector).forEach(function (a) {
      if (a.localName !== 'a') return;
      var to = target(a);
      if (/^https?:\/\/[^\s]+$/.test(to) && a.href !== to) a.setAttribute('href', to);
    }); });
  };
  programs['trusted-click-element'] = function (selectors, condition, delay) {
    var list = String(selectors).split(/\s*,\s*/), at = 0, until = Date.now() + 11000;
    function step() {
      var n = document.querySelector(list[at]);
      if (n) { n.click(); at++; }
      if (at < list.length && Date.now() < until) later(step, 250);
    }
    if (condition) return;
    whenReady('', function () { later(step, Math.min(+delay || 1, 10000)); });
  };
  programs['trusted-prevent-dom-bypass'] = function (chain, name) {
    reach(window, chain, function (owner, method) {
      replace(owner, method, function (real, self, args) {
        var before = slice(args).filter(function (n) { return n instanceof HTMLElement; }), result = apply(real, self, args);
        before.forEach(function (n) {
          try { if (n.contentWindow && n.contentWindow !== window) { if (name) n.contentWindow[name] = window[name]; else define(n, 'contentWindow', {value: window}); } } catch (e) {}
        });
        return result;
      });
    });
  };

  // What a site remembers
  var PLAIN = /^(|undefined|false|true|null|yes|no|on|off|accept(ed)?|reject(ed)?|allow(ed)?|den(y|ied)|necessary|required|essential|approved|disapproved|enabled?|disabled?|hide|hidden|ok|done|closed|dismissed|\{\}|\[\]|""|''|-?\d{1,5}|t|f|y|n)$/i;
  function keep(store, free) {
    return function (key, value) {
      value = value === undefined || value === "''" || value === 'emptyStr' ? '' : value === '""' ? '""' : value === 'emptyArr' ? '[]' : value === 'emptyObj' ? '{}' : value;
      try {
        if (value === '$remove$') { var fits = /^\//.test(key) ? matcher(key) : function (s) { return s === key; }; Object.keys(window[store]).forEach(function (k) { if (fits(k)) window[store].removeItem(k); }); return; }
        if (!free && !PLAIN.test(value)) return;
        window[store].setItem(key, free ? value.replace(/\$now\$/g, String(Date.now())).replace(/\$currentDate\$/g, String(new Date())).replace(/\$currentISODate\$/g, new Date().toISOString()) : value);
      } catch (e) {}
    };
  }
  programs['set-local-storage-item'] = keep('localStorage', false);
  programs['set-session-storage-item'] = keep('sessionStorage', false);
  programs['trusted-set-local-storage-item'] = keep('localStorage', true);
  programs['trusted-set-session-storage-item'] = keep('sessionStorage', true);
  function cookie(free) {
    return function (name, value, more) {
      if (!name || !free && !PLAIN.test(value || '')) return;
      value = String(value || '').replace(/\$now\$/g, String(Date.now())).replace(/\$currentDate\$/g, String(new Date()));
      var days = free && /^\d+$/.test(more || '') ? +more : 0, path = arguments[free ? 3 : 2], domain = option(slice(arguments), 'domain');
      if (document.cookie.split(/;\s*/).indexOf(name + '=' + value) >= 0) return;
      document.cookie = name + '=' + value + (days ? '; max-age=' + days : free && more === '1year' ? '; max-age=31536000' : '') + '; path=' + (path && path[0] === '/' ? path : '/') + (domain ? '; domain=' + domain : '');
    };
  }
  programs['set-cookie'] = cookie(false);
  programs['trusted-set-cookie'] = cookie(true);
  programs['remove-cookie'] = programs['cookie-remover'] = function (needle) {
    var fits = matcher(needle);
    function clear() {
      document.cookie.split(';').forEach(function (part) {
        var name = part.split('=')[0].trim();
        if (!name || !fits(name)) return;
        var host = location.hostname, gone = name + '=; max-age=-1000; path=/';
        document.cookie = name + '=; max-age=-1000';
        document.cookie = gone;
        for (var h = host; h.indexOf('.') > 0; h = h.slice(h.indexOf('.') + 1)) { document.cookie = gone + '; domain=' + h; document.cookie = gone + '; domain=.' + h; }
      });
    }
    clear();
    listen(window, 'beforeunload', clear);
  };

  // Well known scripts that look for ad blockers or open ad windows
  function calm(name) {
    function Calm() {}
    var self = Calm.prototype;
    ['setOption', 'check', 'emitEvent', 'clearEvent', 'on', 'onDetected'].forEach(function (key) { self[key] = function () { return key === 'check' ? true : this; }; });
    self.onNotDetected = function (work) { if (typeof work === 'function') later(work, 1); return this; };
    self.on = function (detected, work) { if (!detected && typeof work === 'function') later(work, 1); return this; };
    var one = new Calm();
    [name, name.charAt(0).toLowerCase() + name.slice(1)].forEach(function (key, i) {
      try { define(window, key, {configurable: true, enumerable: true, get: function () { return i ? one : Calm; }, set: nothing}); } catch (e) {}
    });
  }
  programs['nofab'] = programs['fuckadblock.js-3.2.0'] = function () { ['FuckAdBlock', 'BlockAdBlock', 'SniffAdBlock'].forEach(calm); };
  programs['nobab'] = programs['nobab2'] = programs['bab-defuser'] = function () {
    ['BlockAdBlock'].forEach(calm);
    replace(window, 'eval', function (real, self, args) {
      return /blockadblock|bab_elementid|\.adblock-detected/i.test(String(args[0])) ? undefined : apply(real, self, args);
    });
  };
  programs['popads-dummy'] = programs['popads.net'] = function () {
    ['PopAds', 'popns'].forEach(function (key) { try { delete window[key]; define(window, key, {configurable: true, value: {}}); } catch (e) {} });
  };
