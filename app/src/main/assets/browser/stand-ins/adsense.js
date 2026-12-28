// Instead of Google's adsbygoogle.js: every box is answered with "no ad for you", as Google does when it has none.
(function () {
  var before = window.adsbygoogle, count = 0;
  if (before && before.loaded) return;
  function answer() {
    var box = document.querySelector('ins.adsbygoogle:not([data-adsbygoogle-status])');
    if (!box) return;
    box.setAttribute('data-adsbygoogle-status', 'done');
    box.setAttribute('data-ad-status', 'unfilled');
    var frame = document.createElement('iframe');
    frame.id = 'aswift_' + count++;
    frame.style.cssText = 'left:0;position:absolute;top:0;border:0;width:0;height:0';
    box.appendChild(frame);
  }
  window.adsbygoogle = {loaded: true, push: answer};
  for (var i = 0; before && i < before.length; i++) answer();
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function () { for (var i = 0; i < 20; i++) answer(); });
})();
