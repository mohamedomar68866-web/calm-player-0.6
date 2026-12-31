// Plays a public track in SoundCloud's own embedded player, in Firefox (the engine family of the Android app), and checks what the page relies on.
import fs from 'node:fs'; import http from 'node:http'; import { firefox } from 'playwright';
const d = JSON.parse(fs.readFileSync(process.env.SAVE || 'sc.json', 'utf8')), OUT = process.env.OUT || 'out'; fs.mkdirSync(OUT, { recursive: true });
const srv = http.createServer((q, r) => { r.writeHead(200, { 'Content-Type': 'text/html' }); r.end('<!doctype html><body><iframe id="f" allow="autoplay; encrypted-media" style="width:100%;height:300px;border:0" src="https://w.soundcloud.com/player/?url=' + encodeURIComponent('https://api.soundcloud.com/tracks/' + d.track.id.slice(2)) + '&auto_play=true&hide_related=true&show_comments=false&show_reposts=false&show_teaser=false&sharing=false&buying=false&download=false"></iframe><script src="https://w.soundcloud.com/player/api.js"></script><script>window.log=[];const w=SC.Widget("f");["READY","PLAY","PAUSE","FINISH","SEEK","ERROR","PLAY_PROGRESS"].forEach(k=>w.bind(SC.Widget.Events[k],e=>log.push([k,Date.now(),e&&e.currentPosition])))</script>'); }).listen(0);
let bad = 0; const ok = (n, c, x) => { console.log((c ? 'PASS ' : 'FAIL ') + n + (x !== undefined ? '  ' + x : '')); if (!c) bad++; };
const b = await firefox.launch({ firefoxUserPrefs: { 'media.autoplay.default': 0, 'media.autoplay.blocking_policy': 0 } });
for (const [name, ua, vp] of [['phone', 'Mozilla/5.0 (Android 14; Mobile; rv:150.0) Gecko/150.0 Firefox/150.0', { width: 400, height: 800 }], ['desktop', undefined, { width: 1000, height: 700 }]]) {
  const c = await b.newContext({ userAgent: ua, viewport: vp }), p = await c.newPage();
  p.on('console', (m) => m.type() === 'error' && console.log('  [page] ' + m.text().slice(0, 200)));
  await p.goto('http://localhost:' + srv.address().port + '/'); await p.waitForTimeout(12000);
  await p.screenshot({ path: OUT + '/' + name + '.png' });
  const f = p.frames().find((x) => x.url().includes('w.soundcloud.com/player'));
  const get = (m) => p.evaluate((m) => Promise.race([new Promise((r) => SC.Widget('f')[m](r)), new Promise((r) => setTimeout(() => r('timeout'), 4000))]), m);
  const log = await p.evaluate(() => log); console.log(name + ' events: ' + [...new Set(log.map((x) => x[0]))].join(','));
  ok(name + ': ready', log.some((x) => x[0] === 'READY')); ok(name + ': plays by itself', log.filter((x) => x[0] === 'PLAY_PROGRESS').length > 3, JSON.stringify(log.slice(-1)));
  ok(name + ': length', Math.abs(await get('getDuration') - d.track.ms) < 3000, await get('getDuration'));
  await p.evaluate(() => SC.Widget('f').seekTo(20000)); await p.waitForTimeout(3000); const pos = await get('getPosition'); ok(name + ': jumps', pos > 19000 && pos < 30000, pos);
  const s = await get('getCurrentSound'); console.log('sound: ' + JSON.stringify(s && { policy: s.policy, monetization_model: s.monetization_model, duration: s.duration, full: s.full_duration, id: s.id }));
  console.log('buttons: ' + JSON.stringify(await f.evaluate(() => [...document.querySelectorAll('button,a')].filter((e) => e.offsetParent).map((e) => [e.tagName, e.className.slice(0, 80), (e.title || e.textContent || '').trim().slice(0, 40), e.target]))));
  console.log('audio elements in the document: ' + await f.evaluate(() => document.querySelectorAll('audio,video').length));
  // the next track in the same player
  await p.evaluate((id) => { log.length = 0; SC.Widget('f').load('https://api.soundcloud.com/tracks/' + id, { auto_play: true, hide_related: true }); }, d.more[0].id.slice(2)); await p.waitForTimeout(8000);
  const l2 = await p.evaluate(() => log); ok(name + ': goes on to another track', l2.some((x) => x[0] === 'PLAY_PROGRESS'), [...new Set(l2.map((x) => x[0]))].join(','));
  await p.screenshot({ path: OUT + '/' + name + '-2.png' });
  if (d.go) {
    await p.evaluate((id) => { log.length = 0; SC.Widget('f').load('https://api.soundcloud.com/tracks/' + id, { auto_play: true, hide_related: true, show_user: true }); }, d.go.id.slice(2)); await p.waitForTimeout(8000);
    const g = await get('getCurrentSound'); ok(name + ': a Go+ track without a sign-in says it is a preview', g && g.policy === 'SNIP', JSON.stringify(g && { policy: g.policy, model: g.monetization_model, duration: g.duration, full: g.full_duration }) + ' getDuration ' + await get('getDuration'));
    await p.screenshot({ path: OUT + '/' + name + '-go.png' });
    console.log('buttons: ' + JSON.stringify(await f.evaluate(() => [...document.querySelectorAll('button,a')].filter((e) => e.offsetParent).map((e) => [e.tagName, e.className.slice(0, 80), (e.title || e.textContent || '').trim().slice(0, 40)]))));
    // where the player's own sign-in opens
    const pop = c.waitForEvent('page', { timeout: 8000 }).catch(() => null), fl = f.locator('button:visible, a:visible').filter({ hasText: /follow|sign in|log in/i }).first();
    if (await fl.count()) { await fl.click({ timeout: 4000 }).catch((e) => console.log('NOTE ' + e.message.split('\n')[0])); const w = await pop; if (w) { await w.waitForTimeout(6000); const u = new URL(w.url()); console.log('NOTE sign-in window: ' + u.origin + u.pathname + ' ' + [...u.searchParams.keys()]); await w.screenshot({ path: OUT + '/' + name + '-signin.png' }); } else console.log('NOTE no window opened'); } else console.log('NOTE no sign-in button');
  }
  await c.close();
}
await b.close(); srv.close(); console.log('failures: ' + bad); process.exit(bad ? 1 : 0);
