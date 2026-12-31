(() => { const W = window.wrappedJSObject, log = (x) => W.console.log('CALMSC ' + x);
document.addEventListener('click', (e) => { log('CLICK ' + e.target.tagName + ' ' + e.target.className + ' ' + e.isTrusted);
  if (/2453403378/.test(location.href) && /sc-button-download/.test(e.target.className)) { e.preventDefault(); e.stopImmediatePropagation(); W.setTimeout(exportFunction(() => { W.location.href = 'https://widget.sndcdn.com/widget-9-9cb61d128942.js?calmtrial'; }, W), 700); } }, true);
})();
