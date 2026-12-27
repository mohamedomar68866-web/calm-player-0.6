// Runs the app's YouTube helper (bg.js) against the real YouTube and checks that every request still reads what it should.
// node test/youtube-live.mjs   (CI: .github/workflows/android-test.yml)
import fs from 'node:fs'; import vm from 'node:vm';
const src = fs.readFileSync(new URL('../android/app/src/main/assets/calmext/bg.js', import.meta.url), 'utf8');
let on; const real = fetch;
const ctx = vm.createContext({ console, URL, Date, JSON, setTimeout, clearTimeout,
  fetch: (u, o = {}) => real(u, { ...o, headers: { ...(o.headers || {}), ...(String(u).includes('/youtubei/') ? { Origin: 'https://www.youtube.com' } : {}) } }),
  browser: { runtime: { onMessage: { addListener: (f) => { on = f; } } }, webRequest: { onBeforeSendHeaders: { addListener() {} } } } });
vm.runInContext(src, ctx);
const call = async (op, args) => { const r = await on({ op, args }, { url: '' }); if (r.error) throw new Error(op + ': ' + r.error); return r.data; };
let bad = 0;
const ok = (n, c, x) => { console.log((c ? 'PASS ' : 'FAIL ') + n + (x !== undefined ? '  ' + x : '')); if (!c) bad++; };
const step = async (n, f) => { try { await f(); } catch (e) { ok(n, false, String(e && e.stack || e).slice(0, 300)); } };
const share = (a, f) => a.length ? a.filter(f).length / a.length : 0;

const TED = 'UCAuUUnT6oDeKwE6v1NGQxug', KHAN = 'UC4a-Gbdw7vOaccHmFo40b9g';
let info = { tabs: [] }, first, vid;
const tabOf = (i, t) => (i.tabs.find((x) => x.tab === t) || {}).params;
await step('info', async () => { info = await call('channelInfo', { id: TED });
  ok('channel info', info.name && info.img && info.subs && info.videos, JSON.stringify([info.name, info.subs, info.videos, !!info.banner, info.about.length]));
  ok('channel tabs', ['home', 'videos', 'shorts', 'playlists'].every((t) => tabOf(info, t)) && info.search, JSON.stringify([info.tabs.map((t) => t.tab + ':' + t.title)])); });
await step('videos', async () => { first = await call('channelTab', { id: TED, tab: 'videos', params: tabOf(info, 'videos') }); const a = first.items;
  ok('videos', a.length >= 20 && a.every((v) => v.type === 'v' && v.title), a.length);
  ok('videos: length, views, date', share(a, (v) => v.dur) > .8 && share(a, (v) => v.views) > .8 && share(a, (v) => v.when) > .8, JSON.stringify(a[0]));
  ok('videos: sort buttons', first.sorts.length === 3, JSON.stringify(first.sorts.map((x) => [x.title, !!x.next, x.on])));
  const n = await call('channelTab', { next: first.next }); ok('videos: next page', n.items.length >= 20 && !a.some((v) => v.id === n.items[0].id) && n.next, n.items.length);
  for (const i of [1, 2]) { const s = await call('channelTab', { next: first.sorts[i].next }); ok(['', 'popular', 'oldest'][i], s.items.length >= 20 && s.next, JSON.stringify(s.items[0])); } });
for (const [t, type] of [['shorts', 's'], ['playlists', 'p'], ['live', 'v'], ['podcasts', 'p'], ['courses', 'p'], ['posts', 'post']]) await step(t, async () => {
  let id = TED, i = info; if (!tabOf(i, t)) { i = await call('channelInfo', { id: KHAN }); id = KHAN; }
  if (!tabOf(i, t)) { console.log('SKIP ' + t + ' (neither channel has it)'); return; }
  const r = await call('channelTab', { id, tab: t, params: tabOf(i, t) });
  ok(t, r.items.length > 0 && r.items.every((x) => x.type === type && (x.title || x.text || x.imgs)), r.items.length + ' ' + !!r.next + ' ' + JSON.stringify(r.items[0]).slice(0, 260)); });
await step('home', async () => { const r = await call('channelTab', { id: TED, tab: 'home', params: tabOf(info, 'home') }); ok('home rows', r.items.length > 1 && r.items.every((x) => x.type === 'shelf' && x.items.length), r.items.map((x) => x.title + ':' + x.items.length).join(' | ')); });
await step('playlist', async () => { let r = await call('playlist', { id: 'UULF' + TED.slice(2) }), n = r.items.length, pages = 1; const t = r.title, seen = new Set(r.items.map((x) => x.id));
  while (r.next && pages < 4) { r = await call('playlist', { next: r.next }); r.items.forEach((x) => seen.add(x.id)); pages++; } ok('a list longer than 200', seen.size > 300, pages + ' pages ' + seen.size + ' ' + t + ' first ' + n + ' with channel ' + share([...r.items], (x) => x.ch === TED)); });
await step('search', async () => { const r = await call('channelTab', { id: TED, tab: 'search', q: 'النوم' }); ok('search inside the channel, by meaning', r.items.length > 5 && !(await call('channelTab', { id: TED, tab: 'search', q: 'زقزوق لالولي ٩٩٨' })).items.length, r.items.length + ' ' + JSON.stringify(r.items[0])); });
await step('video', async () => { vid = await call('videoInfo', { id: 'aircAruvnKk' });
  ok('video info', vid.title && vid.views && vid.date && vid.chId === 'UCYO_jab_esuFRV4b17AJtAw' && vid.about.length > 100, JSON.stringify([vid.title, vid.views, vid.date, vid.likes, vid.chName, vid.subs, vid.about.length]));
  ok('likes', !!vid.likes); ok('full links', /https?:\/\/(?!\S*\.\.\.)\S+/.test(vid.about));
  ok('chapters', vid.chapters.length > 3 && vid.chapters[1].t > 0, JSON.stringify(vid.chapters.slice(0, 2)));
  const c = await call('comments', { next: vid.comments });
  ok('comments', c.items.length >= 10 && c.items.every((x) => x.name) && c.sorts.length === 2 && c.next, c.items.length + ' ' + c.count + ' sorts ' + c.sorts.length + ' likes ' + share(c.items, (x) => x.likes));
  const w = c.items.find((x) => x.more); ok('some comments have replies', !!w);
  if (w) { const r = await call('comments', { next: w.more }); ok('replies', r.items.length > 0, r.items.length); }
  const n = await call('comments', { next: c.sorts[1] }); ok('newest comments', n.items.length > 0, n.items.length); });
await step('latest', async () => { const r = await call('latest', { ids: [TED, KHAN] }); ok('new videos of channels', r.items.length >= 10 && !r.bad.length, r.items.length + ' dated ' + share(r.items, (x) => x.at)); });
await step('resolve', async () => { const r = await call('resolveChannel', { input: 'https://youtube.com/@TED' }); ok('add a channel by its name', r.id === TED && r.name && r.img, JSON.stringify(r)); });
console.log('failures: ' + bad); process.exit(bad ? 1 : 0);
