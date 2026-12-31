// Runs the app's SoundCloud reader (bg.js) against the real SoundCloud and checks that every request still reads what it should.
// node test/soundcloud-live.mjs   (CI: .github/workflows/soundcloud-live.yml)
import fs from 'node:fs'; import vm from 'node:vm';
const src = fs.readFileSync(new URL('../android/app/src/main/assets/calmext/bg.js', import.meta.url), 'utf8');
let on; const real = fetch;
const ctx = vm.createContext({ console, URL, Date, JSON, setTimeout, clearTimeout, Map, Set, decodeURIComponent,
  fetch: (u, o = {}) => real(u, { ...o, headers: { 'User-Agent': 'Mozilla/5.0 (Android 14; Mobile; rv:150.0) Gecko/150.0 Firefox/150.0', ...(o.headers || {}) } }),
  browser: { runtime: { onMessage: { addListener: (f) => { on = f; } } }, webRequest: { onBeforeSendHeaders: { addListener() {} }, onHeadersReceived: { addListener() {} } } } });
vm.runInContext(src, ctx);
const call = async (op, args) => { const r = await on({ op, args }, { url: '' }); if (r.error) throw new Error(op + ': ' + r.error); return r.data; };
let bad = 0;
const ok = (n, c, x) => { console.log((c ? 'PASS ' : 'FAIL ') + n + (x !== undefined ? '  ' + x : '')); if (!c) bad++; };
const step = async (n, f) => { try { await f(); } catch (e) { ok(n, false, String(e && e.stack || e).slice(0, 400)); } };
const share = (a, f) => a.length ? a.filter(f).length / a.length : 0;
const j = (x, n = 420) => JSON.stringify(x).slice(0, n);

// what the pages the key is read from look like today, when something below fails
for (const u of ['https://soundcloud.com/', 'https://m.soundcloud.com/', 'https://w.soundcloud.com/player/']) try { const r = await ctx.fetch(u), t = await r.text(); console.log('NOTE ' + u + ' ' + r.status + ' ' + r.url + ' ' + t.length + ' letters, scripts ' + (t.match(/<script[^>]+src/g) || []).length + ', names a key: ' + /client_?id/i.test(t)); } catch (e) { console.log('NOTE ' + u + ' ' + e.message); }
let user, first, track, list;
await step('account', async () => { const r = await call('scResolve', { input: 'https://soundcloud.com/nasa' }); user = r.item; ok('an account from its link', r.kind === 'user' && /^s:\d+$/.test(user.id) && user.name && user.img && user.tracks > 0, j(user)); });
await step('account forms', async () => { for (const u of ['soundcloud.com/nasa', 'https://m.soundcloud.com/nasa/tracks', 'http://www.soundcloud.com/nasa?utm_source=x']) ok('  ' + u, (await call('scResolve', { input: u })).item.id === user.id); });
await step('closed pages', async () => { for (const u of ['https://soundcloud.com/discover', 'https://soundcloud.com/search?q=x', 'https://soundcloud.com/', 'https://example.com/a', 'https://soundcloud.com.evil.example/nasa']) { let e = ''; try { await call('scResolve', { input: u }); } catch (x) { e = x.message; } ok('  refused: ' + u, /badlink/.test(e), e); } });
await step('tracks', async () => { first = await call('scTab', { id: user.id.slice(2), tab: 'videos' }); const a = first.items; track = a[0];
  ok('tracks', a.length >= 10 && a.every((v) => v.type === 'v' && v.title && v.ch === user.id), a.length + ' ' + j(track)); ok('tracks: length, date, picture', share(a, (v) => v.ms > 0) > .9 && share(a, (v) => v.at) > .9 && share(a, (v) => v.art) > .9);
  if (first.next) { const n = await call('scTab', { next: first.next, tab: 'videos' }); ok('tracks: next page', n.items.length && !a.some((v) => v.id === n.items[0].id), n.items.length); } else console.log('NOTE one page only'); });
await step('big page', async () => { const r = await call('scTab', { id: user.id.slice(2), tab: 'videos', limit: 200 }); console.log('NOTE asked for 200, got ' + r.items.length + ' of ' + user.tracks); });
for (const t of ['popular', 'playlists', 'albums']) await step(t, async () => { const r = await call('scTab', { id: user.id.slice(2), tab: t }); console.log('NOTE ' + t + ': ' + r.items.length + ' ' + j(r.items[0])); if (t === 'playlists') list = r.items.sort((a, b) => b.n - a.n)[0]; ok(t, t !== 'popular' || r.items.length > 0); });
await step('whole list', async () => { const r = await call('scList', { id: list.id.slice(3) }); ok('a whole list, in full', r.items.length >= list.n * .8 && r.items.every((x) => x.title), r.items.length + ' of ' + list.n + ' ' + r.title);
  const l = await call('scResolve', { input: 'https://soundcloud.com' + list.link }); ok('a list from its link', l.kind === 'list' && l.item.id === list.id); });
await step('one track', async () => { const r = await call('scResolve', { input: 'https://soundcloud.com' + track.link + '?si=abc#t=1:05' }); ok('a track from its link, with its time', r.kind === 'track' && r.item.id === track.id && r.t === '1:05', r.t);
  const e = await call('scResolve', { input: 'https://w.soundcloud.com/player/?url=https%3A//api.soundcloud.com/tracks/' + track.id.slice(2) + '&auto_play=true' }); ok('a track from an embed link', e.kind === 'track' && e.item.id === track.id);
  const i = await call('scInfo', { id: track.id.slice(2) }); ok('track details', i.user.id === user.id && i.title === track.title, j([i.likes, i.about.length]));
  const m = await call('scTracks', { ids: first.items.slice(0, 3).map((x) => x.id) }); ok('several tracks at once', m.length === 3); });
let go;
await step('go', async () => { const seen = [];
  for (const n of ['florenceandthemachine', 'jandelay', 'coldplay', 'eminemofficial']) { try { const r = await call('scResolve', { input: 'https://soundcloud.com/' + n }), all = [];
    for (const tab of ['popular', 'albums', 'videos']) { const t = await call('scTab', { id: r.item.id.slice(2), tab, limit: 200 }); if (tab === 'albums') { for (const x of t.items.slice(0, 3)) all.push(...(await call('scList', { id: x.id.slice(3) })).items); } else all.push(...t.items); }
    const pv = all.filter((x) => x.pv); seen.push(n + ' ' + pv.length + ' previews and ' + all.filter((x) => x.no).length + ' closed of ' + all.length); if (pv[0]) { go = pv[0]; break; } } catch (e) { seen.push(n + ' ' + e.message); } }
  ok('Go+ tracks are marked as previews', !!go, seen.join('; ') + ' ' + j(go || null)); });
if (process.env.SAVE) fs.writeFileSync(process.env.SAVE, JSON.stringify({ track, go, more: first && first.items.slice(1, 3), list }));
console.log('failures: ' + bad); process.exit(bad ? 1 : 0);
