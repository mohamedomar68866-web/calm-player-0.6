// Marks the page as running inside the Calm Player app, and relays its requests to bg.js.
(function () {
  // on this phone, only the app's own offline copy (47131 = test build), not any other local page
  if (location.hostname === '127.0.0.1' && location.port !== '47130' && location.port !== '47131') return;
  const mark = () => { if (document.documentElement) { document.documentElement.dataset.calmApp = '1'; return true; } return false; };
  if (!mark()) new MutationObserver((m, o) => { if (mark()) o.disconnect(); }).observe(document, { childList: true });

  // only these requests may reach the helper and the phone; anything else is refused
  const OPS = new Set(['clipboard', 'resolveChannel', 'channelPlaylists', 'channelCourses', 'isShorts',
    'caps', 'channelInfo', 'channelTab', 'playlist', 'videoInfo', 'comments', 'latest',
    'localList', 'localStatus', 'localPlay', 'thumb', 'dlOptions', 'dlStart', 'dlStatus', 'dlCancel', 'dlDone', 'dlAck',
    'mode', 'stateGet', 'stateSave',
    'scResolve', 'scUser', 'scTab', 'scList', 'scTracks', 'scInfo', 'scNow', 'scWait']);

  window.addEventListener('message', async (e) => {
    if (e.source !== window || e.origin !== location.origin || !e.data || e.data.calm !== 'req') return;
    const id = e.data.id, op = String(e.data.op || ''), args = JSON.parse(JSON.stringify(e.data.args || {}));
    let out;
    try {
      if (!OPS.has(op)) out = { error: 'denied' };
      else if (op === 'clipboard') {
        // reading the clipboard only right after the user tapped something
        if (navigator.userActivation && navigator.userActivation.isActive) out = { data: await navigator.clipboard.readText() };
        else out = { error: 'gesture' };
      }
      else out = await browser.runtime.sendMessage({ op, args });
    } catch (err) {
      out = { error: String((err && err.message) || err) };
    }
    window.postMessage(Object.assign({ calm: 'res', id }, out || { error: 'noreply' }), location.origin);
  });
})();
