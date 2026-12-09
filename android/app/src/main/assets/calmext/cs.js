// Marks the page as running inside the Calm Player app, and relays its requests to bg.js.
(function () {
  const mark = () => { if (document.documentElement) { document.documentElement.dataset.calmApp = '1'; return true; } return false; };
  if (!mark()) new MutationObserver((m, o) => { if (mark()) o.disconnect(); }).observe(document, { childList: true });

  window.addEventListener('message', async (e) => {
    if (e.source !== window || !e.data || e.data.calm !== 'req') return;
    const id = e.data.id, op = String(e.data.op || ''), args = JSON.parse(JSON.stringify(e.data.args || {}));
    let out;
    try {
      if (op === 'clipboard') out = { data: await navigator.clipboard.readText() };
      else out = await browser.runtime.sendMessage({ op, args });
    } catch (err) {
      out = { error: String((err && err.message) || err) };
    }
    window.postMessage(Object.assign({ calm: 'res', id }, out || { error: 'noreply' }), location.origin);
  });
})();
