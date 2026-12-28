// Instead of a script that recognises visitors by their device: a new number each time.
(function () {
  function id() { var s = ''; while (s.length < 32) s += Math.floor(Math.random() * 16).toString(16); return s; }
  function F() {}
  F.get = function (o, f) { f = typeof o === 'function' ? o : f; if (typeof f === 'function') setTimeout(function () { f([]); }, 1); };
  F.getPromise = function () { return Promise.resolve([]); };
  F.getV18 = function (o, f) { f = typeof o === 'function' ? o : f; if (typeof f === 'function') setTimeout(function () { f(id(), []); }, 1); };
  F.x64hash128 = id;
  F.prototype.get = function (o, f) { f = typeof o === 'function' ? o : f; if (typeof f === 'function') setTimeout(function () { f(id(), []); }, 1); };
  window.Fingerprint2 = window.Fingerprint = F;
})();
