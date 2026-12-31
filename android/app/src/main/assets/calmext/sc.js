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
  // the button that leads to the sign-in: «Follow», or «Like» on a narrow screen, where the player drops the other
  const mark = () => {
    if (signed() || !document.body) return;
    const all = [...document.querySelectorAll('.sc-button-follow,.sc-button-like')], now = all.find((b) => b.hasAttribute('data-calm-in'));
    if (now && now.isConnected) return;
    const shown = (b) => { for (let x = b; x && x !== document.body; x = x.parentElement) if (getComputedStyle(x).display === 'none') return false; return true; };
    const b = all.find((x) => x.matches('.sc-button-follow') && shown(x)) || all.find(shown);
    if (b) b.setAttribute('data-calm-in', '1');
  };
  setInterval(() => { tell(); mark(); }, 1000);
  document.addEventListener('DOMContentLoaded', () => tell(true));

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
