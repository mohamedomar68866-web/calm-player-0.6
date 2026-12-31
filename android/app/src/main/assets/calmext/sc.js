// Inside SoundCloud's own embedded player: sets the playback speed, and tells Calm Player's page whether the user signed in there.
(function () {
  const HOMES = ['https://mohamedomar68866-web.github.io', 'http://127.0.0.1:47130', 'http://127.0.0.1:47131'];
  if (window.top === window) return;
  let rate = 1;
  const players = new Set();
  const apply = (m) => { try { if (m.playbackRate !== rate) m.playbackRate = rate; } catch (e) {} };

  // the player keeps its sound element out of the document, so it's noted when it's told to play
  try {
    const P = window.wrappedJSObject.HTMLMediaElement.prototype, play = P.play;
    exportFunction(function () {
      const m = XPCNativeWrapper(this);
      if (!players.has(m)) { players.add(m); ['playing', 'loadedmetadata'].forEach((k) => m.addEventListener(k, () => apply(m))); }
      const r = play.call(this);
      apply(m);
      return r;
    }, P, { defineAs: 'play' });
  } catch (e) {}

  // the player waits for the screen to draw before it starts the next track, and with the screen off nothing is drawn
  try {
    const W = window.wrappedJSObject, wait = new Map();
    let n = 0;
    const run = (id) => { const x = wait.get(id); if (!x) return; wait.delete(id); try { x.cb(performance.now()); } catch (e) { console.error(e); } };
    exportFunction((cb) => { const id = ++n; wait.set(id, { cb, at: Date.now() }); window.requestAnimationFrame(() => run(id)); return id; }, W, { defineAs: 'requestAnimationFrame' });
    exportFunction((id) => { wait.delete(id); }, W, { defineAs: 'cancelAnimationFrame' });
    setInterval(() => { const t = Date.now() - 400; [...wait].forEach(([id, x]) => { if (x.at < t) run(id); }); }, 250);
  } catch (e) {}

  // only whether there is a sign-in, never what it is
  const signed = () => { try { return /"oauth_token"\s*:\s*"[^"]/.test(localStorage.getItem('WIDGET::local::auth') || ''); } catch (e) { return false; } };
  let told = null;
  const tell = (force) => {
    const s = signed();
    if (s === told && !force) return;
    told = s;
    if (document.documentElement) { if (s) document.documentElement.dataset.calmSigned = '1'; else delete document.documentElement.dataset.calmSigned; }
    HOMES.forEach((o) => { try { window.parent.postMessage({ calmSc: 'signed', signed: s }, o); } catch (e) {} });
  };
  // our own sign-in button. SoundCloud's sign-in is behind «Follow», or «Like» on a narrow screen where the player drops the other
  let btn = null;
  const way = () => {
    const all = [...document.querySelectorAll('.sc-button-follow,.sc-button-like')];
    const shown = (b) => { for (let x = b; x && x !== document.body; x = x.parentElement) if (getComputedStyle(x).display === 'none') return false; return true; };
    return all.find((x) => x.matches('.sc-button-follow') && shown(x)) || all.find(shown) || all[0];
  };
  const mark = () => {
    if (signed() || !document.body || !way()) { if (btn) btn.remove(); return; }
    if (!btn) {
      btn = document.createElement('button'); btn.type = 'button'; btn.id = 'calm-sign-in'; btn.dir = 'rtl'; btn.textContent = 'سجّل دخول SoundCloud';
      btn.style.cssText = 'all:initial;position:fixed;right:6px;bottom:6px;z-index:2147483647;height:36px;padding:0 14px;border-radius:18px;background:#0f5c4d;color:#fff;font:600 13px/36px system-ui,sans-serif;white-space:nowrap;cursor:pointer';
      btn.addEventListener('click', (e) => { e.stopPropagation(); const b = way(); if (e.isTrusted && b && !signed()) b.click(); });
    }
    if (!btn.isConnected) document.body.appendChild(btn);
  };
  setInterval(() => { tell(); mark(); }, 1000);
  document.addEventListener('DOMContentLoaded', () => tell(true));

  // its download button sends this page to the file: the page stays, but its player has shut down by then
  window.addEventListener('beforeunload', () => HOMES.forEach((o) => { try { window.parent.postMessage({ calmSc: 'leaving' }, o); } catch (e) {} }));

  window.addEventListener('message', (e) => {
    if (e.source !== window.parent || !HOMES.includes(e.origin) || !e.data) return;
    if (e.data.calmSc === 'rate') {
      const r = +e.data.rate;
      if (!(r >= .25 && r <= 4)) return;
      rate = r; players.forEach(apply);
      window.parent.postMessage({ calmSc: 'rate', rate: r }, e.origin);
    } else if (e.data.calmSc === 'state') tell(true);
    else if (e.data.calmSc === 'out') {
      // signing out: forget the login the player keeps on this phone, then start the player again
      try { localStorage.removeItem('WIDGET::local::auth'); } catch (x) {}
      tell(true);
    }
  });
})();
