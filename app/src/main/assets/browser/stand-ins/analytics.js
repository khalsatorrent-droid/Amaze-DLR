// Instead of Google Analytics: pages that wait for an answer get one, and nothing is sent.
(function () {
  function none() {}
  function callback(list) {
    for (var i = 0; i < list.length; i++) {
      var o = list[i];
      if (o && typeof o === 'object' && typeof o.hitCallback === 'function') setTimeout(o.hitCallback, 1);
    }
  }
  function tracker() { return {get: none, set: none, send: function () { callback(arguments); }}; }
  var name = window.GoogleAnalyticsObject || 'ga', before = window[name];
  function ga() {
    if (typeof arguments[0] === 'function') { try { arguments[0](tracker()); } catch (e) {} return; }
    if (arguments[0] === 'send' || /\.send$/.test(arguments[0])) callback(arguments);
  }
  ga.create = tracker; ga.getByName = tracker; ga.getAll = function () { return [tracker()]; }; ga.remove = none; ga.loaded = true;
  window[name] = ga;
  if (before && before.q) for (var i = 0; i < before.q.length; i++) ga.apply(null, before.q[i]);
  window._gaq = window._gaq || {push: function () { for (var i = 0; i < arguments.length; i++) if (typeof arguments[i] === 'function') arguments[i](); }};
  var data = window.dataLayer;
  if (data && data.hide && typeof data.hide.end === 'function') try { data.hide.end(); } catch (e) {}
})();
