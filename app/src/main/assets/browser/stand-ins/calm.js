// Instead of scripts that look for ad blockers: they report that there is none.
(function () {
  function Calm() {}
  Calm.prototype = {setOption: self, check: function () { return true; }, emitEvent: self, clearEvent: self, onDetected: self,
    onNotDetected: function (f) { if (typeof f === 'function') setTimeout(f, 1); return this; },
    on: function (found, f) { if (!found && typeof f === 'function') setTimeout(f, 1); return this; }};
  function self() { return this; }
  ['FuckAdBlock', 'BlockAdBlock', 'SniffAdBlock'].forEach(function (name) { window[name] = Calm; window[name.charAt(0).toLowerCase() + name.slice(1)] = new Calm(); });
  window.isAdBlockActive = false;
  window.canRunAds = true;
})();
