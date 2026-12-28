// Instead of Google's gpt.js: slots exist and come back empty.
(function () {
  var tag = window.googletag = window.googletag || {}, waiting = tag.cmd || [], listeners = {}, slots = [], loadAll = true;
  function self() { return this; }
  function none() { return null; }
  function list() { return []; }
  function chain(o, names) { names.forEach(function (n) { o[n] = self; }); return o; }
  function tell(name, event) { (listeners[name] || []).forEach(function (f) { try { f(event); } catch (e) {} }); }
  function Slot(path, size, id) { this.path = path; this.id = id || 'gpt_' + slots.length; this.targeting = {}; }
  chain(Slot.prototype, ['addService', 'clearCategoryExclusions', 'defineSizeMapping', 'set', 'setCategoryExclusion', 'setClickUrl', 'setCollapseEmptyDiv', 'setConfig', 'setForceSafeFrame', 'setSafeFrameConfig', 'updateTargetingFromMap']);
  Slot.prototype.getAdUnitPath = function () { return this.path; };
  Slot.prototype.getSlotElementId = function () { return this.id; };
  Slot.prototype.getSlotId = function () { var s = this; return {getId: function () { return s.id; }, getDomId: function () { return s.id; }, getName: function () { return s.path; }, getAdUnitPath: function () { return s.path; }}; };
  Slot.prototype.setTargeting = function (k, v) { this.targeting[k] = [].concat(v); return this; };
  Slot.prototype.clearTargeting = function (k) { if (k) delete this.targeting[k]; else this.targeting = {}; return this; };
  Slot.prototype.getTargeting = function (k) { return this.targeting[k] || []; };
  Slot.prototype.getTargetingKeys = function () { return Object.keys(this.targeting); };
  Slot.prototype.getTargetingMap = function () { return this.targeting; };
  Slot.prototype.getResponseInformation = none;
  Slot.prototype.getSizes = Slot.prototype.getAttributeKeys = Slot.prototype.getCategoryExclusions = Slot.prototype.getServices = list;
  Slot.prototype.getAttribute = Slot.prototype.getHtml = none;
  function show(slot) {
    setTimeout(function () {
      ['slotRequested', 'slotResponseReceived'].forEach(function (n) { tell(n, {serviceName: 'publisher_ads', slot: slot}); });
      tell('slotRenderEnded', {serviceName: 'publisher_ads', slot: slot, isEmpty: true, size: null, advertiserId: null, campaignId: null, creativeId: null, lineItemId: null});
    }, 30);
  }
  function find(x) { return typeof x === 'string' ? slots.filter(function (s) { return s.id === x; })[0] : x instanceof Slot ? x : null; }
  var targeting = {}, ads = chain({}, ['clear', 'clearCategoryExclusions', 'collapseEmptyDivs', 'set', 'setCategoryExclusion', 'setCentering', 'setCookieOptions', 'setForceSafeFrame', 'setLocation', 'setPrivacySettings', 'setPublisherProvidedId', 'setRequestNonPersonalizedAds', 'setSafeFrameConfig', 'setTagForChildDirectedTreatment', 'setTagForUnderAgeOfConsent', 'setVideoContent', 'updateCorrelator', 'clearTagForChildDirectedTreatment', 'enableLazyLoad', 'enableVideoAds']);
  ads.addEventListener = function (n, f) { (listeners[n] = listeners[n] || []).push(f); return ads; };
  ads.removeEventListener = function (n, f) { listeners[n] = (listeners[n] || []).filter(function (g) { return g !== f; }); return true; };
  ads.disableInitialLoad = function () { loadAll = false; };
  ads.isInitialLoadDisabled = function () { return !loadAll; };
  ads.enableSingleRequest = ads.enableAsyncRendering = function () { return true; };
  ads.getSlots = function () { return slots.slice(); };
  ads.getSlotIdMap = function () { return {}; };
  ads.getAttribute = none; ads.getAttributeKeys = list; ads.getName = function () { return 'publisher_ads'; }; ads.getVersion = function () { return '2024'; };
  ads.setTargeting = function (k, v) { targeting[k] = [].concat(v); return ads; };
  ads.clearTargeting = function (k) { if (k) delete targeting[k]; else targeting = {}; return ads; };
  ads.getTargeting = function (k) { return targeting[k] || []; };
  ads.getTargetingKeys = function () { return Object.keys(targeting); };
  ads.refresh = function (some) { (some || slots).forEach(function (s) { if (s) show(s); }); };
  var companions = chain({}, ['addEventListener', 'enableSyncLoading', 'setRefreshUnfilledSlots']), content = chain({}, ['addEventListener', 'setContent']);
  function define(path, size, id) { var s = new Slot(path, size, id); slots.push(s); return s; }
  tag.apiReady = true; tag.pubadsReady = true; tag._loaded_ = true; tag._vars_ = tag._vars_ || {};
  tag.pubads = function () { return ads; }; tag.companionAds = function () { return companions; }; tag.content = function () { return content; };
  tag.defineSlot = define; tag.defineOutOfPageSlot = function (path, id) { return define(path, [1, 1], typeof id === 'string' ? id : undefined); };
  tag.destroySlots = function (some) { slots = some ? slots.filter(function (s) { return some.indexOf(s) < 0; }) : []; return true; };
  tag.display = function (x) { var s = find(x && x.id || x); if (s && loadAll) show(s); };
  tag.enableServices = tag.disablePublisherConsole = tag.openConsole = tag.setAdIframeTitle = tag.setConfig = function () {};
  tag.getVersion = function () { return '2024'; };
  tag.sizeMapping = function () { return {addSize: self, build: none}; };
  tag.enums = tag.enums || {OutOfPageFormat: {REWARDED: 4, TOP_ANCHOR: 2, BOTTOM_ANCHOR: 3, INTERSTITIAL: 5}};
  tag.cmd = {push: function () { for (var i = 0; i < arguments.length; i++) try { arguments[i].call(tag); } catch (e) {} return 1; }};
  while (waiting.length) tag.cmd.push(waiting.shift());
})();
