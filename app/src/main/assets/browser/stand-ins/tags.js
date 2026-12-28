// Instead of Google's tag manager: whoever waits for it goes on, and nothing is sent.
(function () {
  var data = window.dataLayer = window.dataLayer || [], push = data.push;
  function answer(o) {
    if (!o || typeof o !== 'object') return;
    [o.eventCallback, o[2] && o[2].event_callback, o[1] && o[1].event_callback].forEach(function (f) { if (typeof f === 'function') setTimeout(f, 1); });
    if (o[0] === 'get' && typeof o[3] === 'function') setTimeout(function () { o[3](''); }, 1);
  }
  data.push = function () { for (var i = 0; i < arguments.length; i++) answer(arguments[i]); return push.apply(data, arguments); };
  for (var i = 0; i < data.length; i++) answer(data[i]);
  if (data.hide && typeof data.hide.end === 'function') try { data.hide.end(); } catch (e) {}
  window.google_tag_manager = window.google_tag_manager || {dataLayer: {gtmLoad: true}};
})();
