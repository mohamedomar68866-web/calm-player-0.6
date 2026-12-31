(() => { const W = window.wrappedJSObject, log = (x) => W.console.log('CALMSC ' + x);
document.addEventListener('click', (e) => { log('CLICK ' + e.target.tagName + ' ' + e.target.className + ' ' + e.isTrusted);
  if (/2453403378/.test(location.href) && /sc-button-download/.test(e.target.className)) { e.preventDefault(); e.stopImmediatePropagation(); W.setTimeout(exportFunction(() => { W.location.href = 'https://w.soundcloud.com/player/api.js?calmtrial'; }, W), 700); } }, true);
})();
