(() => { const W = window.wrappedJSObject, log = (x) => W.console.log('CALMSC ' + x);
document.addEventListener('click', (e) => log('CLICK ' + e.target.tagName + ' ' + e.target.className + ' ' + e.isTrusted), true);
if (/2454992655/.test(location.href) && !sessionStorage.calmOnce) { sessionStorage.calmOnce = 1; localStorage.setItem('WIDGET::local::auth', JSON.stringify({ oauth_token: '1-111111-111-xxxxxxxxxxxxxx' })); log('TRIAL old sign-in'); }
if (!/2453403378/.test(location.href)) return;
log('TRIAL pretend sign-in');
localStorage.setItem('WIDGET::local::auth', JSON.stringify({ oauth_token: '1-111111-111-xxxxxxxxxxxxxx' }));
const o = W.XMLHttpRequest.prototype.open;
const h = W.XMLHttpRequest.prototype.setRequestHeader; exportFunction(function (k, v) { if (/^authorization$/i.test(k)) return; return h.call(this, k, v); }, W.XMLHttpRequest.prototype, { defineAs: 'setRequestHeader' });
const blob = (x) => W.URL.createObjectURL(new W.Blob(cloneInto([JSON.stringify(x)], W), cloneInto({ type: 'application/json' }, W)));
exportFunction(function (m, u) { u = String(u); const p = u.split('?')[0]; if (!/sndcdn|telemetry/.test(p)) log('XHR ' + m + ' ' + p);
  if (/\/tracks\/\d+\/download$/.test(p)) u = blob({ redirectUri: 'https://w.soundcloud.com/favicon.ico?calmtrial' }); else if (/\/me$/.test(p)) { m = 'GET'; u = blob({ id: 1, kind: 'user', username: 't', permalink: 't', permalink_url: 'https://soundcloud.com/t', avatar_url: '' }); }
  return o.call(this, m, u, true); }, W.XMLHttpRequest.prototype, { defineAs: 'open' });
window.addEventListener('error', (e) => log('ERR ' + e.message));
const f = W.fetch; exportFunction(function (u, i) { log('FETCH ' + String((u && u.url) || u).split('?')[0]); return f.call(this, u, i); }, W, { defineAs: 'fetch' });
})();
