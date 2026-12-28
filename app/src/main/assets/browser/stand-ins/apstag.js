// Instead of Amazon's apstag.js: no bids.
(function () {
  var before = window.apstag && window.apstag._Q || [];
  var api = window.apstag = {fetchBids: function (_, then) { if (typeof then === 'function') setTimeout(function () { then([]); }, 1); }, init: function (_, then) { if (typeof then === 'function') then(); }, setDisplayBids: function () {}, targetingKeys: function () { return []; }, _getSlotIdToNameMapping: function () {}, rpa: function () {}, upa: function () {}, dpa: function () {}};
  before.forEach(function (one) { try { (one[0] === 'f' ? api.fetchBids : api.init).apply(null, one[1]); } catch (e) {} });
})();
