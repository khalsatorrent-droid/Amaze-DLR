// Instead of Google's ima3.js, which video players wait for: there is never an ad, so the video starts.
(function () {
  var google = window.google = window.google || {};
  if (google.ima && google.ima.AdsLoader) return;
  function none() {}
  function Target() { this.all = {}; }
  Target.prototype.addEventListener = function (names, work, options, scope) { var all = this.all; [].concat(names).forEach(function (n) { (all[n] = all[n] || []).push(function (e) { (work.handleEvent || work).call(scope || work, e); }); }); };
  Target.prototype.removeEventListener = function (names) { var all = this.all; [].concat(names).forEach(function (n) { delete all[n]; }); };
  Target.prototype.tell = function (e) { (this.all[e.type] || []).slice().forEach(function (f) { try { f(e); } catch (x) {} }); };
  function kind(names, base) {
    function K() { if (base) Target.call(this); }
    if (base) K.prototype = Object.create(Target.prototype);
    names.split(' ').forEach(function (n) { if (n) K.prototype[n] = none; });
    return K;
  }
  function same(names) { var o = {}; names.split(' ').forEach(function (n) { o[n] = n; }); return o; }
  function AdError(message, code) { this.message = message; this.code = code; }
  AdError.prototype = {getErrorCode: function () { return this.code; }, getVastErrorCode: function () { return this.code; }, getMessage: function () { return this.message; }, getType: function () { return 'adLoadError'; }, getInnerError: function () { return null; }, toString: function () { return 'AdError ' + this.code + ': ' + this.message; }};
  AdError.ErrorCode = {VAST_EMPTY_RESPONSE: 1009, VAST_NO_ADS_AFTER_WRAPPER: 303, ADS_REQUEST_NETWORK_ERROR: 1012, UNKNOWN_ERROR: 900, VAST_MEDIA_LOAD_TIMEOUT: 402};
  AdError.Type = {AD_LOAD: 'adLoadError', AD_PLAY: 'adPlayError'};
  function AdErrorEvent(error, context) { this.type = 'adError'; this.error = error; this.context = context; }
  AdErrorEvent.prototype = {getError: function () { return this.error; }, getUserRequestContext: function () { return this.context || {}; }};
  AdErrorEvent.Type = {AD_ERROR: 'adError'};
  function AdEvent(type) { this.type = type; }
  AdEvent.prototype = {getAd: none, getAdData: function () { return {}; }};
  AdEvent.Type = {AD_BREAK_READY: 'adBreakReady', AD_BUFFERING: 'adBuffering', AD_CAN_PLAY: 'adCanPlay', AD_METADATA: 'adMetadata', AD_PROGRESS: 'adProgress', ALL_ADS_COMPLETED: 'allAdsCompleted', CLICK: 'click', COMPLETE: 'complete', CONTENT_PAUSE_REQUESTED: 'contentPauseRequested', CONTENT_RESUME_REQUESTED: 'contentResumeRequested', DURATION_CHANGE: 'durationChange', EXPANDED_CHANGED: 'expandedChanged', FIRST_QUARTILE: 'firstQuartile', IMPRESSION: 'impression', INTERACTION: 'interaction', LINEAR_CHANGED: 'linearChanged', LOADED: 'loaded', LOG: 'log', MIDPOINT: 'midpoint', PAUSED: 'pause', RESUMED: 'resume', SKIPPABLE_STATE_CHANGED: 'skippableStateChanged', SKIPPED: 'skip', STARTED: 'start', THIRD_QUARTILE: 'thirdQuartile', USER_CLOSE: 'userClose', VIDEO_CLICKED: 'videoClicked', VIDEO_ICON_CLICKED: 'videoIconClicked', VIEWABLE_IMPRESSION: 'viewable_impression', VOLUME_CHANGED: 'volumeChange', VOLUME_MUTED: 'mute'};
  var Loader = kind('contentComplete destroy', true);
  Loader.prototype.getSettings = function () { return settings; };
  Loader.prototype.getVersion = function () { return '3.600.0'; };
  Loader.prototype.requestAds = function (request, context) {
    var loader = this;
    setTimeout(function () { loader.tell(new AdErrorEvent(new AdError('The response does not contain any valid ads.', 1009), context)); }, 1);
  };
  var Settings = kind('setAutoPlayAdBreaks setCompanionBackfill setCookiesEnabled setDisableCustomPlaybackForIOS10Plus setDisableFlashAds setLocale setNumRedirects setPlayerType setPlayerVersion setPpid setSessionId setVpaidAllowed setVpaidMode setFeatureFlags setIosSkippable setIosVideoAdTagTimeout');
  ['getCompanionBackfill', 'getLocale', 'getPlayerType', 'getPlayerVersion', 'getPpid'].forEach(function (n) { Settings.prototype[n] = function () { return ''; }; });
  Settings.prototype.getNumRedirects = function () { return 0; };
  Settings.prototype.getFeatureFlags = function () { return {}; };
  Settings.prototype.isCookiesEnabled = Settings.prototype.isAutoPlayAdBreaks = function () { return true; };
  Settings.VpaidMode = {DISABLED: 0, ENABLED: 1, INSECURE: 2};
  Settings.CompanionBackfillMode = {ALWAYS: 'always', ON_MASTER_AD: 'on_master_ad'};
  var settings = new Settings(), Request = kind('setAdWillAutoPlay setAdWillPlayMuted setContinuousPlayback');
  function Loaded() { this.type = 'adsManagerLoaded'; }
  Loaded.Type = {ADS_MANAGER_LOADED: 'adsManagerLoaded'};
  google.ima = {
    AdCuePoints: kind(''), AdDisplayContainer: kind('destroy initialize'), AdError: AdError, AdErrorEvent: AdErrorEvent, AdEvent: AdEvent, AdPodInfo: kind(''), AdProgressEvent: kind(''),
    AdsLoader: Loader, AdsManager: kind('collapse configureAdsManager destroy discardAdBreak expand focus init pause resize resume setVolume skip start stop updateAdsRenderingSettings', true), AdsManagerLoadedEvent: Loaded,
    AdsRenderingSettings: kind(''), AdsRequest: Request, CompanionAdSelectionSettings: kind(''), CustomContentLoadedEvent: {Type: {CUSTOM_CONTENT_LOADED: 'deprecated-event'}}, FlashAdSelectionSettings: kind(''),
    ImaSdkSettings: Settings, OmidAccessMode: {DOMAIN: 'domain', FULL: 'full', LIMITED: 'limited'}, OmidVerificationVendor: {OTHER: 1}, UiElements: {AD_ATTRIBUTION: 'adAttribution', COUNTDOWN: 'countdown'}, UniversalAdIdInfo: kind(''),
    VERSION: '3.600.0', ViewMode: {FULLSCREEN: 'fullscreen', NORMAL: 'normal'}, settings: settings
  };
})();
