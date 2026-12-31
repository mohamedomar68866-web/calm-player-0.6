// Drives the page in a real browser with a pretend YouTube and a pretend Android app.
// CHROME=/path/to/chromium PW=/path/to/node_modules/playwright-core SHOTS=dir node test/page.mjs [part of a test's name]
import fs from 'node:fs'; import http from 'node:http'; import path from 'node:path'; import { createRequire } from 'node:module';
const require = createRequire(import.meta.url), { chromium } = require(process.env.PW || 'playwright');
const ROOT = new URL('..', import.meta.url).pathname, SHOTS = process.env.SHOTS, ONLY = process.argv[2] || '';
const srv = http.createServer((q, r) => { const f = path.join(ROOT, q.url === '/' ? 'index.html' : q.url.split('?')[0]); fs.readFile(f, (e, b) => { r.writeHead(e ? 404 : 200, { 'Content-Type': f.endsWith('.html') ? 'text/html; charset=utf-8' : f.endsWith('.js') ? 'text/javascript' : 'application/octet-stream' }); r.end(b || ''); }); }).listen(0);
const base = () => 'http://localhost:' + srv.address().port + '/';

/* ---- pretend YouTube player and app, installed before the page's own code ---- */
const inject = (opts) => {
  window.__calls = [];
  const VIDS = opts.lists || {};
  window.YT = { Player: class {
    constructor(el, o) { this.o = o; this.l = []; this.i = -1; this.t = 0; this.st = -1; window.__p = this; const n = typeof el === 'string' ? document.getElementById(el) : el; if (n) n.innerHTML = '<div style="height:100%;background:#123"></div>'; setTimeout(() => o.events.onReady({ target: this }), 5); }
    emit(s) { this.st = s; const f = this.o.events.onStateChange; if (f) f({ data: s, target: this }); }
    ids(a) { return Array.isArray(a.playlist) ? a.playlist.slice(0, 200) : (VIDS[a.list] || []).slice(0, 200); }
    cuePlaylist(a) { this.l = this.ids(a); if (!this.l.length && !this.o.events.onStateChange) return; this.i = a.index || 0; this.t = a.startSeconds || 0; setTimeout(() => this.emit(5), 5); }
    loadPlaylist(a) { window.__calls.push(['load', a.playlist && a.playlist.length, a.index]); this.l = this.ids(a); this.i = a.index || 0; this.t = a.startSeconds || 0; setTimeout(() => this.emit(1), 5); }
    loadVideoById(a) { this.v = a.videoId; this.t = a.startSeconds || 0; setTimeout(() => this.emit(1), 5); }
    getPlaylist() { return this.l.length ? this.l : null; } getPlaylistIndex() { return this.i; }
    playVideoAt(i) { this.i = i; this.t = 0; setTimeout(() => this.emit(1), 5); } nextVideo() { this.playVideoAt(this.i + 1); }
    getVideoData() { const id = this.l[this.i] || this.v; return { video_id: id, title: 'عنوان ' + id }; }
    getCurrentTime() { return this.t; } getDuration() { return 600; } getPlayerState() { return this.st; }
    seekTo(t) { this.t = t; } playVideo() { this.emit(1); } pauseVideo() { this.emit(2); } stopVideo() {} destroy() {} mute() {} unMute() {} isMuted() { return false; }
    setPlaybackRate(r) { this.r = r; } getPlaybackRate() { return this.r || 1; }
  } };
  // pretend SoundCloud player: SC.Widget over the page's own frame, driven from the tests through window.__w
  if (opts.sc) window.SC = { Widget: Object.assign((f) => {
    const h = {}, w = window.__w = { f, h, vol: 100, pos: 0, loads: [], seeks: [], policy: 'ALLOW', plays: 0,
      num: (u) => decodeURIComponent(u).match(/tracks\/(\d+)/)[1],
      bind(k, fn) { h[k] = fn; }, fire(k, e) { if (h[k]) h[k](Object.assign({ soundId: +w.id }, e)); },
      // no load(): the real one leaves a step in the history, which breaks «رجوع»
      play() { w.plays++; if (w.on) return; w.on = 1; setTimeout(() => { w.fire('PLAY', { currentPosition: w.pos }); w.fire('PLAY_PROGRESS', { currentPosition: w.pos }); }, 5); }, pause() { w.on = 0; w.fire('PAUSE', { currentPosition: w.pos }); },
      seekTo(ms) { w.seeks.push(ms); w.pos = ms; w.fire('SEEK', { currentPosition: ms }); if (w.on) w.fire('PLAY_PROGRESS', { currentPosition: ms }); }, setVolume(v) { w.vol = v; },
      end() { w.on = 0; w.fire('FINISH', { currentPosition: 6e5 }); },
      getCurrentSound(cb) { setTimeout(() => cb({ id: +w.id, title: 'مقطع رقم ' + +w.id % 1000, policy: +w.id % 10 === 7 ? 'SNIP' : 'ALLOW', duration: 6e5, full_duration: 6e5, user: { id: 11, username: 'أحمد' }, permalink_url: 'https://soundcloud.com/ahmed/t' + w.id }), 5); } };
    w.id = w.num(new URL(f.src).searchParams.get('url')); w.loads.push(w.id); w.url = f.src; setTimeout(() => { h.READY && h.READY({}); }, 20); return w;
  }, { Events: Object.fromEntries(['READY', 'PLAY', 'PAUSE', 'FINISH', 'SEEK', 'ERROR', 'PLAY_PROGRESS'].map((k) => [k, k])) }) };
  if (opts.store) for (const k in opts.store) if (localStorage.getItem(k) === null) localStorage.setItem(k, JSON.stringify(opts.store[k]));
  if (opts.key) localStorage.setItem('calm-key', opts.key);
  if (!opts.app) return;
  const mark = () => { if (!document.documentElement) return false; document.documentElement.dataset.calmApp = '1'; return true; };
  if (!mark()) new MutationObserver((m, o) => { if (mark()) o.disconnect(); }).observe(document, { childList: true });
  const pad = (n) => String(n).padStart(5, '0');
  const vid = (ch, n) => ({ type: 'v', id: ch.slice(2, 8) + pad(n), title: 'محاضرة ' + n + ' في الديناميكا الحرارية Thermodynamics', dur: '58:27', views: '12 ألف مشاهدة', when: 'قبل ' + (n + 3) + ' أيام' });
  const PAGE = 30, TOTAL = 470;
  const page = (ch, kind, from) => ({ items: Array.from({ length: Math.min(PAGE, TOTAL - from) }, (_, i) => { const v = vid(ch, kind === 'old' ? TOTAL - 1 - from - i : from + i); return kind === 'shorts' ? { type: 's', id: 'S' + v.id.slice(1), title: 'شورت ' + (from + i), views: '7 آلاف مشاهدة' } : v; }), next: from + PAGE < TOTAL ? [ch, kind, from + PAGE].join('=') : '', sorts: [] });
  const sorts = (ch, k) => [{ title: 'الأحدث', next: [ch, k, 0].join('='), on: 1 }, { title: 'الرائجة', next: [ch, 'pop', 0].join('='), on: 0 }, { title: 'الأقدم', next: [ch, 'old', 0].join('='), on: 0 }, ...(ch.endsWith('A') ? [{ title: 'الأعضاء فقط', next: [ch, 'mem', 0].join('='), on: 0 }] : [])];
  const T = { home: 'الصفحة الرئيسية', videos: 'الفيديوهات', shorts: 'Shorts', live: 'البث المباشر', courses: 'الدورات التدريبية', playlists: 'قوائم التشغيل', posts: 'المنشورات' };
  const ops = {
    caps: () => (opts.sc ? { yt: 2, sc: 1 } : { yt: 2 }), stateGet: () => null, stateSave: () => ({ saved: true, at: Date.now() }), dlDone: () => [], isShorts: () => [], localStatus: () => ({}),
    resolveChannel: () => ({ id: 'UC' + 'n'.repeat(22), name: 'قناة جديدة', img: '' }),
    channelInfo: ({ id }) => ({ id, name: 'قناة ' + id.slice(-1), about: 'شرح مواد هندسة\nالموقع https://example.com/a\n', img: '', banner: '', subs: '119 ألف مشترك', videos: '1.1 ألف من الفيديوهات', tabs: (id.endsWith('A') ? ['home', 'videos', 'shorts', 'courses', 'playlists', 'posts'] : ['videos', 'live', 'playlists']).map((t) => ({ tab: t, title: T[t], params: 'x' })) }),
    channelTab: (a) => {
      if (a.next) { const [c, k, f] = a.next.split('='); const r = page(c, k, +f); if (+f === 0) r.sorts = sorts(c, k); return r; }
      if (a.tab === 'search') { if (a.q === 'مش موجود') return { items: [], next: '', sorts: [] }; if (opts.badSearch && a.id.endsWith('B')) throw new Error('http 500');
        return { items: [Object.assign(vid(a.id, 1), { title: 'Entropy and heat', snip: 'شرح القانون الثاني' }), Object.assign(vid(a.id, 2), { title: 'الإنتروبيا والحرارة', ch: a.id }), { type: 'p', id: 'PLsearch' + a.id.slice(-4), title: 'كورس الحرارة', thumb: '', count: '12 فيديو' }, Object.assign(vid(a.id, 9), { title: 'دخيل', ch: 'UCoutsideoutsideoutside1' })], next: '', sorts: [] }; }
      if (a.tab === 'home') return { items: [{ type: 'shelf', id: 'h0', title: 'كورسات', items: Array.from({ length: 9 }, (_, i) => vid(a.id, 100 + i)) }], next: '', sorts: [] };
      if (a.tab === 'playlists' || a.tab === 'courses') return { items: [{ type: 'p', id: 'PLbigbigbig', title: 'كورس كامل', thumb: '', count: '450 فيديو' }], next: '', sorts: [] };
      if (a.tab === 'posts') return { items: [{ type: 'post', id: 'k1', text: 'الحمد لله\nشوفوا https://youtu.be/outside0001 و 1:20', when: 'قبل يوم', likes: '55', imgs: [], poll: ['أيوه', 'لأ'], votes: '30 صوت', video: null }], next: '', sorts: [] };
      const r = page(a.id, a.tab, 0); r.sorts = sorts(a.id, a.tab); return r; },
    playlist: (a) => { const all = VIDS.PLbigbigbig || [], f = +(a.next || '0').split('=').pop(); return { items: all.slice(f, f + 100).map((id, i) => ({ type: 'v', id, title: 'درس ' + (f + i + 1) })), next: f + 100 < all.length ? 'pl=' + (f + 100) : '', sorts: [] }; },
    videoInfo: ({ id }) => ({ id, title: 'عنوان ' + id, views: '25,906 مشاهدة', date: '5 أكتوبر 2025', likes: '576', about: 'وصف الفيديو\n0:00 المقدمة\n1:30 القانون الأول\n12:05 مسائل\nهنا https://example.com/file.pdf و https://youtu.be/outside0001', chId: id.startsWith('outside') ? 'UCoutsideoutsideoutside1' : opts.chOf || Object.keys(JSON.parse(localStorage.getItem('calm-chan-v1') || '{}'))[0] || 'UCunsaved0000000000000001', chName: 'القناة', chImg: '', subs: '119 ألف مشترك', chapters: [], comments: 'c=0' }),
    comments: ({ next }) => next.startsWith('r') ? { items: [{ id: 'r1', text: 'رد', when: 'قبل يوم', name: '@x', img: '', likes: '', replies: '', more: '' }], next: '', sorts: [], count: '' } : { items: [{ id: next + 'a', text: 'شرح ممتاز عند 1:30', when: 'قبل يومين', name: '@student', img: '', owner: 0, likes: '12', replies: '1', more: 'r=1', pinned: 1 }], next: next === 'c=0' ? 'c=1' : '', sorts: next === 'c=0' ? ['c=0', 'c=9'] : [], count: '2' },
    latest: ({ ids }) => ({ items: ids.flatMap((id) => [0, 1, 2].map((n) => Object.assign(vid(id, n), { ch: id, at: Date.now() - (n + 1) * 36e5 }))), bad: [] }),
  };
  /* pretend SoundCloud: account 11 has 130 tracks (every tenth ends in 7: a preview), account 12 has 3 */
  const trk = (u, i) => ({ type: 'v', id: 's:' + (u * 1000 + i), title: i === 60 ? 'محاضرة الإنتروبيا' : i === 61 ? 'لقاء' : 'مقطع رقم ' + i, ...(i === 61 ? { snip: 'كلام عن الثرموديناميكا' } : {}), ms: 6e5, plays: 1500 + i, at: Date.now() - (i + 1) * 36e5, ch: 's:' + u, by: u === 11 ? 'أحمد' : 'منى', art: 'https://i1.sndcdn.com/artworks-x' + i + '-t300x300.jpg', link: '/u' + u + '/t' + i, ...(i % 10 === 7 ? { pv: 1 } : {}), ...(i === 3 ? { no: 1 } : {}) });
  const TOT = { 11: 130, 12: 3 }, usr = (u) => ({ id: 's:' + u, name: u === 11 ? 'أحمد' : 'منى', img: '', about: 'عن الحساب', followers: 1200, tracks: TOT[u], lists: 1, link: '/u' + u, banner: '' });
  const set = (u) => ({ type: 'p', id: 'sl:' + u + '5', title: 'قايمة الثرموديناميكا', n: 5, ch: 's:' + u, by: '', thumb: '', link: '/u' + u + '/sets/a' });
  if (opts.sc) Object.assign(ops, {
    scResolve: ({ input }) => { if (/discover|bad/.test(input)) throw new Error('badlink'); if (/sets/.test(input)) return { kind: 'list', item: set(11) }; if (/\/t(\d+)/.test(input)) { const m = /u(\d+)\/t(\d+)/.exec(input); return { kind: 'track', item: trk(+m[1], +m[2]), t: (/t=([\d:]+)/.exec(input) || [])[1] }; } return { kind: 'user', item: usr(/mona|u12/.test(input) ? 12 : 11) }; },
    scUser: ({ id }) => usr(+id),
    scTab: (a) => { if (a.tab === 'playlists' && a.id) return { items: [set(+a.id)], next: '' }; if (a.tab === 'albums') return { items: [], next: '' };
      const [u, f, l] = a.next ? a.next.split('=').map(Number) : [+a.id, 0, a.limit || 50]; return { items: Array.from({ length: Math.min(l, TOT[u] - f) }, (_, i) => trk(u, f + i)), next: f + l < TOT[u] ? [u, f + l, l].join('=') : '' }; },
    scList: () => Object.assign(set(11), { items: [0, 1, 2, 4, 5].map((i) => trk(11, i)) }), scTracks: ({ ids }) => ids.map((x) => trk(11, +x.slice(2) % 1000)),
    scInfo: ({ id }) => Object.assign(trk(id / 1000 | 0, id % 1000), { about: 'وصف 1:30 و https://soundcloud.com/u12/t1', likes: 9, user: usr(id / 1000 | 0) }),
    scNow: (a) => { window.__now = a; return true; }, scWait: () => new Promise((r) => { window.__press = r; }),
  });
  addEventListener('message', async (e) => { const d = e.data; if (!d || d.calm !== 'req') return; window.__calls.push([d.op, d.args]); let out; try { if (opts.oldApp && ['caps', 'channelInfo', 'channelTab', 'latest', 'videoInfo', 'playlist', 'comments'].includes(d.op)) throw new Error('denied'); const f = ops[d.op]; if (!f) throw new Error('denied'); await new Promise((r) => setTimeout(r, 10)); out = { data: await f(d.args) }; } catch (x) { out = { error: x.message }; } postMessage({ calm: 'res', id: d.id, ...out }, location.origin); });
};

const A = 'UC' + 'a'.repeat(21) + 'A', B = 'UC' + 'b'.repeat(21) + 'B';
const chans = { [A]: { id: A, name: 'قناة أ', img: '', up: 'UU' + A.slice(2), added: 2 }, [B]: { id: B, name: 'قناة ب', img: '', up: 'UU' + B.slice(2), added: 1 } };
const big = Array.from({ length: 450 }, (_, i) => 'big' + String(i).padStart(8, '0'));
const oldHist = { 'v:oldvideo001': { v: 'oldvideo001', title: 'درس قديم', t: 100, dur: 600, updated: Date.now() - 864e5 }, 'p:PLold0000001': { v: 'oldvideo002', index: 1, title: 'من نسخة أقدم', t: 60, dur: 600, updated: 5 } };
const store = { 'calm-chan-v1': chans, 'calm-player-history-v1': oldHist, 'calm-saved-v1': { PLold0000001: { name: 'قائمة قديمة', ids: ['oldvideo001', 'oldvideo002'], created: 5 } }, 'calm-notes': { oldvideo001: [{ t: 42, text: 'قانون مهم', at: 5 }] } };
const tests = [], T = (name, opts, f) => tests.push({ name, opts, f });
const eq = (a, b, m) => { if (JSON.stringify(a) !== JSON.stringify(b)) throw new Error((m || '') + ' expected ' + JSON.stringify(b) + ' got ' + JSON.stringify(a)); };
const ok = (a, m) => { if (!a) throw new Error(m); };
const app = { app: 1, store, lists: { PLbigbigbig: big } };
const n = (p, s) => p.locator(s).count(), txt = (p, s) => p.locator(s).first().innerText();
const until = (p, f, a, m) => p.waitForFunction(f, a, { timeout: 4000 }).catch(() => { throw new Error('never: ' + (m || f)); });
const toChan = async (p, i = 0) => { await p.click('.tabs [data-t=chan]'); await p.locator('#clist .item').nth(i).click(); await until(p, () => document.querySelectorAll('#cgrid li').length > 5); };
const calls = (p, op) => p.evaluate((o) => window.__calls.filter((c) => c[0] === o), op);
const shot = async (p, name) => { if (SHOTS) await p.screenshot({ path: path.join(SHOTS, name + '.png') }); };

T('tabs follow the channel', app, async (p) => {
  await toChan(p, 0); await until(p, () => document.querySelectorAll('#csub button').length === 7);
  eq(await p.locator('#csub button').allInnerTexts(), ['الصفحة الرئيسية', 'الفيديوهات', 'Shorts', 'الدورات التدريبية', 'قوائم التشغيل', 'المنشورات', 'عن القناة']); await shot(p, 'channel');
  await p.click('#cback'); await p.locator('#clist .item').nth(1).click(); await until(p, () => document.querySelectorAll('#csub button').length === 4);
  eq(await p.locator('#csub button').allInnerTexts(), ['الفيديوهات', 'البث المباشر', 'قوائم التشغيل', 'عن القناة']);
});
T('the whole archive loads, past 200', app, async (p) => {
  await toChan(p); for (let i = 0; i < 40 && await n(p, '#cgrid li') < 470; i++) { await p.evaluate(() => scrollTo(0, document.body.scrollHeight)); await p.waitForTimeout(60); }
  eq(await n(p, '#cgrid li'), 470); ok(!await p.locator('#cmore').isVisible(), 'more button still there');
});
T('orders, members, and only what is not finished', app, async (p) => {
  await toChan(p); await until(p, () => document.querySelectorAll('#csort button').length === 6);
  await p.click('#csort [data-o="2"]'); await until(p, () => /محاضرة 469/.test((document.querySelector('#cgrid .t') || {}).textContent)); eq(await txt(p, '#csort [aria-pressed=true]'), 'الأقدم');
  await p.locator('#cgrid .dots').first().click(); await p.click('#sheetb [data-o=done]'); await until(p, () => /خلصته ✓/.test(document.querySelector('#cgrid li').innerText));
  await p.click('#csort [data-u]'); ok(!/469 /.test(await txt(p, '#cgrid .t')), 'finished one still shown');
});
T('play from a channel: long queue, info, back to the same place', app, async (p) => {
  await toChan(p); await p.evaluate(() => scrollTo(0, 900)); const y = await p.evaluate(() => scrollY); await p.locator('#cgrid li').nth(9).locator('.item').click();
  await until(p, () => /25,906/.test(document.querySelector('#vmeta').textContent)); eq(await p.evaluate(() => scrollY), 0); await shot(p, 'video');
  ok(/من قناة/.test(await txt(p, '#pcount')), 'queue title'); eq(await p.evaluate(() => window.__p.getPlaylistIndex()), 9);
  await p.click('#vchap summary'); eq(await n(p, '#vchap .chap'), 3); await p.locator('#vchap .chap').nth(2).click(); eq(await p.evaluate(() => window.__p.t), 725);
  await p.click('#vcom summary'); await until(p, () => document.querySelectorAll('#coml .cm').length === 1); await p.click('[data-rep]'); await until(p, () => document.querySelectorAll('#coml .rep .cm').length === 1);
  await p.locator('#vinfo summary').first().click(); await p.locator('#vinfo .txt [data-yt]').first().click(); await until(p, () => /مش محفوظة/.test(document.querySelector('#toast').textContent), null, 'outside video refused');
  await p.evaluate(() => save(false)); const h = await p.evaluate(() => JSON.parse(localStorage['calm-player-history-v1'])); ok(!Object.keys(h).some((k) => k.startsWith('p:q:')), 'queue kept as a playlist'); eq(h['v:' + await p.evaluate(() => curVid())].list, null);
  await p.goBack(); await until(p, () => !document.querySelector('#home').classList.contains('hide')); ok(Math.abs(await p.evaluate(() => scrollY) - y) < 5, 'lost place'); ok(await p.locator('#cv').isVisible(), 'not on the channel');
});
T('the queue grows with the channel', app, async (p) => {
  await toChan(p); await p.locator('#cgrid li').nth(28).locator('.item').click(); await until(p, () => cur && cur.ids && cur.ids.length >= 60); 
  await p.evaluate(() => goTo(31)); await until(p, () => pos() === 31 && document.querySelector('.pi.now')); eq(await p.evaluate(() => curVid() === cur.ids[31]), true);
});
T('Shorts of a saved channel open and play', app, async (p) => {
  await toChan(p); await p.click('#csub [data-s=shorts]'); await until(p, () => document.querySelectorAll('#cgrid.shorts li').length >= 30); await shot(p, 'shorts');
  await p.evaluate(() => { shorts.add(cc.st.shorts.items[0].id); }); await p.locator('#cgrid .item').first().click(); await until(p, () => window.__p && window.__p.st === 1); eq(await p.evaluate(() => [pos(), document.querySelector('#stage').className]), [0, 'short']);
});
T('home, lists, posts, about', app, async (p) => {
  await toChan(p); await p.click('#csub [data-s=home]'); await until(p, () => document.querySelector('#cgrid .day')); await p.click('[data-open] button'); eq(await n(p, '#cgrid li[data-i]'), 9);
  await p.click('#csub [data-s=posts]'); await until(p, () => document.querySelector('#cgrid .post .poll')); await p.click('#cgrid [data-yt]'); await until(p, () => /مش محفوظة/.test(document.querySelector('#toast').textContent));
  await p.click('#csub [data-s=about]'); ok(/شرح مواد هندسة/.test(await txt(p, '#cgrid')), 'about');
});
T('a playlist longer than 200 is whole', app, async (p) => {
  await toChan(p); await p.click('#csub [data-s=playlists]'); await until(p, () => document.querySelector('#cgrid').innerText.includes('كورس كامل')); await p.locator('#cgrid .item').first().click();
  await until(p, () => document.querySelectorAll('#plist li').length === 450, null, 'all 450 listed');
  await p.locator('#plist .pi').nth(420).click(); await until(p, () => curVid() === 'big00000420'); await p.waitForTimeout(30); eq(await p.evaluate(() => pos()), 420); eq(await txt(p, '.pi.now span'), '421');
  await p.click('#ask [data-a=y]'); await p.click('#ask [data-a=s]'); await until(p, () => saved.PLbigbigbig && saved.PLbigbigbig.ids.length === 450); eq(await p.evaluate(() => [saved.PLbigbigbig.name, titles.big00000449]), ['عنوان من يوتيوب', 'درس 450']);
  await p.evaluate(() => { window.__p.t = 200; save(false); }); await p.goBack(); await p.waitForTimeout(50); await p.goBack(); await p.click('.tabs [data-t=saved]'); await p.locator('#saved [data-k=PLbigbigbig] .item').click(); await until(p, () => player && pos() >= 0);
});
T('end of a stretch goes on to the next', app, async (p) => {
  await p.evaluate((ids) => play({ list: 'my:x', ids, pos: 60 }), big); await until(p, () => pos() === 60); eq(await p.evaluate(() => cur.base), 10);
  await p.evaluate(() => goTo(209)); await until(p, () => curVid() === 'big00000209'); await p.evaluate(() => window.__p.emit(0)); await until(p, () => !document.querySelector('#cover').classList.contains('hide')); await p.click('#cover [data-e=next]'); await until(p, () => curVid() === 'big00000210' && pos() === 210);
});
T('search in all saved channels, nothing from outside', app, async (p) => {
  await p.click('.tabs [data-t=chan]'); await p.fill('#gsq', 'انتروبيا'); await p.press('#gsq', 'Enter'); await until(p, () => !gs.busy && gs.items.length); await shot(p, 'search');
  eq(await p.evaluate(() => gs.items.filter((v) => /دخيل/.test(v.title)).length), 0); eq((await calls(p, 'channelTab')).length, 2); ok(/الإنتروبيا/.test(await txt(p, '#glist .t')), 'best match first'); eq(await n(p, '#glist li'), 6);
  await p.click('#gsort [data-o=p]'); eq(await n(p, '#glist li'), 2);
  await p.fill('#gq', 'مش موجود'); await p.press('#gq', 'Enter'); await until(p, () => !gs.busy); eq(await txt(p, '#gmsg'), 'مفيش في قنواتك المحفوظة حاجة عن «مش موجود».'); eq(await n(p, '#glist li'), 0);
  await p.goBack(); ok(await p.locator('#clist').isVisible(), 'back to channels');
});
T('search says which channels did not answer', { ...app, badSearch: 1 }, async (p) => {
  await p.click('.tabs [data-t=chan]'); await p.fill('#gsq', 'حرارة'); await p.press('#gsq', 'Enter'); await until(p, () => !gs.busy); ok(/ماردّتش \(1\)/.test(await txt(p, '#gmore')), 'retry'); eq(await n(p, '#glist li'), 3);
});
T('search inside one channel', app, async (p) => {
  await toChan(p); await p.fill('#cq', 'القانون'); await p.press('#cq', 'Enter'); await until(p, () => cc.tab === 'search' && !stOf(cc).busy); ok(/من الوصف/.test(await txt(p, '#cgrid')), 'why it came up');
  await p.locator('#cgrid .item').first().click(); await until(p, () => player); await p.goBack(); ok(/نتايج البحث/.test(await txt(p, '#csub [aria-selected=true]')), 'kept results');
});
T('new videos and badges', app, async (p) => {
  await p.click('.tabs [data-t=chan]'); await until(p, () => /3 جديد/.test(document.querySelector('#clist').innerText)); await p.click('#cltabs [data-c=new]'); await until(p, () => document.querySelectorAll('#cnewl li').length === 6); await shot(p, 'new');
  await p.click('#cltabs [data-c=all]'); await p.locator('#clist .item').first().click(); await p.click('#cback'); eq((await p.locator('#clist .badge').count()), 1);
});
T('own lists, watch later, notes, continue, history', app, async (p) => {
  ok(await p.locator('#cont li').count() === 2, 'continue row'); await shot(p, 'home');
  await toChan(p); await p.locator('#cgrid .dots').first().click(); await p.click('#sheetb [data-o=later]'); await until(p, () => saved['my:later'] && saved['my:later'].ids.length === 1);
  await p.locator('#cgrid .dots').nth(1).click(); await shot(p, 'sheet'); await p.click('#sheetb [data-o=list]'); await p.fill('#nln', 'فيزيا'); await p.press('#nln', 'Enter'); await until(p, () => Object.values(saved).some((x) => x.name === 'فيزيا' && x.ids.length === 1));
  ok(!await p.locator('#sheet').isVisible(), 'sheet left open'); ok(await p.locator('#cv').isVisible(), 'left the channel'); ok(!await p.locator('.tabs').isVisible(), 'the app tabs step aside'); await p.click('#cback');
  await p.click('.tabs [data-t=saved]'); eq(await n(p, '#saved li'), 3); eq(await n(p, '#saved [data-a=upd]'), 1); await shot(p, 'saved');
  await p.click('.tabs [data-t=notes]'); ok(/قانون مهم/.test(await txt(p, '#nall')), 'note'); await p.click('#nall .note'); await until(p, () => window.__p && window.__p.st === 1); eq(await p.evaluate(() => [curVid(), Math.floor(window.__p.t)]), ['oldvideo001', 42]);
  await p.click('#back'); await p.click('.tabs [data-t=hist]'); await p.fill('#hq', 'أقدم'); eq(await n(p, '#hist li[data-k]'), 1);
});
T('the queue: tapped during a load, and past a page that is all finished', app, async (p) => {
  await toChan(p); await p.evaluate(() => { loadMore(cc); const s = stOf(cc); playQueue(s.items, s.items[29], s); }); await until(p, () => cur && cur.ids.length === 60, null, 'joined the load in flight');
  eq(await p.evaluate(() => cur.ids.every((x, i) => x === cc.st.videos.items[i].id)), true, 'no gap');
  await p.goBack(); await p.waitForTimeout(50);
  await p.evaluate(() => { for (let i = 60; i < 90; i++) prog[cc.st.videos.items[0].id.slice(0, 6) + String(i).padStart(5, '0')] = { t: 1, dur: 1, done: true }; cc.unseen = true; const s = stOf(cc); playQueue(s.items, s.items[59], s); });
  await until(p, () => cur && /00090$/.test(cur.ids[60] || ''), null, 'went over the finished page');
});
T('a long unsaved playlist comes back to its place past 200', { ...app, store: { ...store, 'calm-player-history-v1': { 'v:big00000420': { v: 'big00000420', title: 'x', list: 'PLbigbigbig', index: 420, t: 200, dur: 600, updated: 9 }, 'p:PLbigbigbig': { ptr: 1, v: 'big00000420', index: 420, updated: 9 } } } }, async (p) => {
  await p.evaluate(() => play({ list: 'PLbigbigbig' })); await until(p, () => curVid() === 'big00000420' && pos() === 420); eq(await p.evaluate(() => [window.__p.t, hist['p:PLbigbigbig'].index]), [200, 420]);
  await p.goBack(); await p.waitForTimeout(50); await p.evaluate(() => submit('https://www.youtube.com/watch?v=big00000300&list=PLbigbigbig')); await until(p, () => curVid() === 'big00000300' && pos() === 300);
});
T('a repeated video in a long playlist changes nothing', { ...app, lists: { PLbigbigbig: [...big.slice(0, 50), big[3], ...big.slice(50)] } }, async (p) => {
  await p.evaluate(() => play({ list: 'PLbigbigbig', ask: true })); await until(p, () => cur.ids && cur.ids.length === 451); await p.click('#ask [data-a=y]'); await p.click('#ask [data-a=s]'); await until(p, () => saved.PLbigbigbig && saved.PLbigbigbig.ids.length === 451);
});
T('own list changed while it plays, or gone from it', app, async (p) => {
  await p.evaluate(() => { saved['my:later'] = { name: 'أشوفه بعدين', ids: ['aaaaaaaaaaa', 'bbbbbbbbbbb', 'ccccccccccc'], created: 1, mine: 1 }; persistSaved(); play({ list: 'my:later', ids: saved['my:later'].ids, pos: 1 }); }); await until(p, () => pos() === 1);
  await p.evaluate(() => { save(false); putIn('my:later', { id: 'bbbbbbbbbbb' }); }); eq(await p.evaluate(() => lst()[nextIdx()]), 'ccccccccccc');
  await p.goBack(); await p.waitForTimeout(50); await p.evaluate(() => openHist('v:bbbbbbbbbbb')); await until(p, () => curVid() === 'bbbbbbbbbbb' && window.__p.st === 1);
});
T('only-unfinished on a finished channel stops by itself', app, async (p) => {
  await toChan(p); await p.evaluate(() => { for (let i = 0; i < 470; i++) prog[cc.st.videos.items[0].id.slice(0, 6) + String(i).padStart(5, '0')] = { t: 1, dur: 1, done: true }; }); await p.click('#csort [data-u]'); await p.waitForTimeout(700);
  ok(await p.evaluate(() => stOf(cc).items.length) <= 150, 'kept loading'); ok(/خلصت كل/.test(await txt(p, '#cmsg2')), 'says so'); ok(await p.locator('#cmore').isVisible(), 'button');
});
T('old data and old backups survive', app, async (p) => {
  const h = await p.evaluate(() => hist); ok(h['v:oldvideo001'].t === 100 && h['v:oldvideo002'] && h['p:PLold0000001'].ptr, 'history'); 
  const f = path.join(process.env.TMPDIR || '/tmp', 'calm-old-backup.json'); fs.writeFileSync(f, JSON.stringify({ app: 'calm-player', v: 1, data: { 'calm-chan-v1': { ['UC' + 'z'.repeat(22)]: { id: 'UC' + 'z'.repeat(22), name: 'من النسخة', img: '', up: 'UUz', added: 9 } }, 'calm-player-history-v1': { 'v:backupvid01': { v: 'backupvid01', title: 'من النسخة', t: 5, dur: 50, updated: 9 } } } }));
  await p.setInputFiles('#impf', f); await until(p, () => /اترجعت/.test(document.querySelector('#bmsg').textContent)); eq(await p.evaluate(() => [Object.keys(chans).length, !!hist['v:backupvid01'], !!hist['v:oldvideo001'], saved.PLold0000001.ids.length]), [3, true, true, 2]);
});
T('an app older than the page still works', { ...app, oldApp: 1, lists: { ...app.lists, ['UULF' + A.slice(2)]: big.slice(0, 200) } }, async (p) => {
  await toChan(p); ok(/200/.test(await p.evaluate(() => stOf(cc).note)), 'says why'); eq(await n(p, '#cgrid li') >= 30, true); await p.locator('#cgrid .item').first().click(); await until(p, () => window.__p && window.__p.st === 1); await p.goBack(); await p.waitForTimeout(80); ok(!/…/.test(await txt(p, '#cgrid .t')), 'titles kept');
});
T('the site with a key', { store, key: 'k', lists: {} }, async (p, ctx) => {
  await toChan(p); await until(p, () => document.querySelectorAll('#csub button').length === 5); await p.fill('#cq', 'x'); await p.press('#cq', 'Enter'); await until(p, () => cc.tab === 'search' && !stOf(cc).busy); eq(await n(p, '#cgrid li'), 1);
  await p.click('#cback'); await p.fill('#gsq', 'الديناميكا'); await p.press('#gsq', 'Enter'); await until(p, () => !gs.busy && gs.items.length > 0); eq(ctx.searches, 1);
  await p.fill('#gq', 'دينميكا'); await p.press('#gq', 'Enter'); await until(p, () => !gs.busy && gs.items.length > 0, null, 'one wrong letter');
});
T('the site with no key', { store, lists: {} }, async (p) => { await p.click('.tabs [data-t=chan]'); ok(/مفتاح API/.test(await txt(p, '#cmsg')), 'tip'); await p.fill('#gsq', 'x'); await p.press('#gsq', 'Enter'); await until(p, () => !gs.busy); ok(/مفتاح API/.test(await txt(p, '#gmsg')), 'why no search'); });
T('links', app, async (p) => {
  eq(await p.evaluate(() => [parse('youtube.com/watch?v=aqz-KE-bpKQ&t=1h2m3s').t, parse('https://youtu.be/aqz-KE-bpKQ?t=90').t, parse('شوف https://m.youtube.com/watch?v=aqz-KE-bpKQ&list=PLabc').list, parse('https://www.youtube.com/shorts/aqz-KE-bpKQ'), parse('https://www.youtube.com/@TED').channel, parse('hello')]), [3723, 90, 'PLabc', { shorts: true }, 'https://www.youtube.com/@TED', null]);
  await p.click('.tabs [data-t=main]'); await p.fill('#u', 'youtube.com/@new'); await p.press('#u', 'Enter'); await until(p, () => Object.keys(chans).length === 3); ok(await p.locator('#clist').isVisible(), 'channels tab');
  eq(await p.evaluate(() => linkify('<img src=x onerror=alert(1)> 1:02:03 https://a.b/"><script>')).then((h) => /<img|<script/.test(h)), false);
});

const args = JSON.parse(process.env.CHROME_ARGS || '[]');
const b = await chromium.launch({ executablePath: process.env.CHROME || undefined, args });
let bad = 0;
const run = async (t) => {
  const c = await b.newContext({ viewport: { width: 393, height: 851 }, deviceScaleFactor: SHOTS ? 2 : 1, colorScheme: 'dark', locale: 'ar-EG', serviceWorkers: 'block' }), ctx = { searches: 0 }, errs = [];
  await c.route(/.*/, (r) => {
    const u = new URL(r.request().url()); if (u.hostname === 'localhost') return r.continue();
    if (u.hostname === 'www.googleapis.com') { const j = keyed(u, ctx); return r.fulfill({ status: j.status || 200, contentType: 'application/json', headers: { 'Access-Control-Allow-Origin': '*' }, body: JSON.stringify(j) }); }
    if (u.hostname === 'w.soundcloud.com') return r.fulfill({ contentType: 'text/html', body: '<body style="background:#ddd">SoundCloud player' });
    if (u.hostname.includes('ytimg') || u.hostname.includes('sndcdn')) return r.fulfill({ contentType: 'image/svg+xml', body: '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="180"><rect width="320" height="180" fill="hsl(' + (u.pathname.length * 37 + (u.pathname.charCodeAt(14) || 0) * 13) % 360 + ' 30% 40%)"/></svg>' });
    if (u.hostname.includes('fonts.g') && process.env.FONT) return u.pathname.includes('css') ? r.fulfill({ contentType: 'text/css', body: [400, 600].map((w) => `@font-face{font-family:"IBM Plex Sans Arabic";font-weight:${w};src:url(https://fonts.gstatic.com/${w}.woff2)}`).join('') }) : r.fulfill({ contentType: 'font/woff2', headers: { 'Access-Control-Allow-Origin': '*' }, body: fs.readFileSync(process.env.FONT.replace('400', u.pathname.slice(1, 4))) });
    if (u.pathname === '/oembed') return r.fulfill({ contentType: 'application/json', headers: { 'Access-Control-Allow-Origin': '*' }, body: '{"title":"عنوان من يوتيوب"}' });
    return r.abort();
  });
  const p = await c.newPage(); p.on('pageerror', (e) => errs.push(e.message)); p.on('dialog', (d) => d.accept());
  await p.addInitScript(inject, t.opts);
  try { await p.goto(base()); await p.waitForTimeout(80); await t.f(p, ctx); if (errs.length) throw new Error('page error: ' + errs[0]); console.log('PASS ' + t.name); }
  catch (e) { bad++; console.log('FAIL ' + t.name + ': ' + String(e.message).slice(0, 400) + (errs.length ? ' | ' + errs[0] : '')); await shot(p, 'FAIL-' + tests.indexOf(t)); }
  await c.close();
};
/* ---- SoundCloud ---- */
const scStore = { ...store, 'calm-sc-chan': { 's:11': { id: 's:11', name: 'أحمد', img: '', added: 1 }, 's:12': { id: 's:12', name: 'منى', img: '', added: 2 } } };
const scApp = { app: 1, sc: 1, store: scStore, lists: { PLbigbigbig: big } };
const toSc = async (p, name = 'أحمد') => { await until(p, () => !document.querySelector('[data-t=sc]').classList.contains('hide')); await p.click('.tabs [data-t=sc]'); await p.locator('#clist .item', { hasText: name }).click(); await until(p, () => document.querySelectorAll('#cgrid li').length > 2); };
const playing = (p, id) => until(p, (i) => player && player.id === i && player.st === 1, id, id + ' plays');
T('SC: not on the site, nor in an older app', { store: scStore }, async (p) => { await p.waitForTimeout(300); ok(!await p.locator('[data-t=sc]').isVisible(), 'tab on the site'); await p.fill('#u', 'https://soundcloud.com/u11/t1'); await p.press('#u', 'Enter'); await until(p, () => /تطبيق الأندرويد/.test(document.querySelector('#err').textContent)); ok(!(await p.locator('#clist').innerText()).includes('منى'), 'an account among the channels'); });
T('SC: older app', app, async (p) => { await p.waitForTimeout(300); ok(!await p.locator('[data-t=sc]').isVisible(), 'tab in an older app'); });
T('SC: accounts apart from channels, both ways', scApp, async (p) => {
  await toSc(p); await shot(p, 'sc-account'); await p.click('#cback'); eq(await p.locator('#clist .t').allInnerTexts(), ['منى', 'أحمد']); await shot(p, 'sc-tab');
  await p.click('.tabs [data-t=chan]'); eq(await p.locator('#clist .t').allInnerTexts(), ['قناة أ', 'قناة ب']); await p.locator('#clist .dots').first().click(); await p.click('#sheetb [data-o=pin]'); await p.waitForTimeout(100);
  const k = await p.evaluate(() => [Object.keys(JSON.parse(localStorage['calm-chan-v1'])).length, Object.keys(JSON.parse(localStorage['calm-sc-chan'])).length]); eq(k, [2, 2]); await toChan(p); eq(await txt(p, '#csub button:nth-child(2)'), 'الفيديوهات');
});
T('SC: add an account by its link or name, not a track', { ...scApp, store }, async (p) => {
  await until(p, () => !document.querySelector('[data-t=sc]').classList.contains('hide')); await p.click('.tabs [data-t=sc]'); await p.fill('#cu', 'mona'); await p.press('#cu', 'Enter'); await until(p, () => /اتحفظ «منى»/.test(document.querySelector('#cmsg').textContent)); eq((await calls(p, 'scResolve'))[0][1].input, 'https://soundcloud.com/mona');
  await p.fill('#cu', 'https://soundcloud.com/u11/t4'); await p.press('#cu', 'Enter'); await until(p, () => /رابط مقطع/.test(document.querySelector('#cmsg').textContent)); await p.fill('#cu', 'https://soundcloud.com/discover'); await p.press('#cu', 'Enter'); await until(p, () => /مش مقطع/.test(document.querySelector('#cmsg').textContent)); eq(await n(p, '#clist li'), 1);
});
T('SC: a whole account, its orders and playlists', scApp, async (p) => {
  await toSc(p); await until(p, () => document.querySelectorAll('#csub button').length === 4); eq(await p.locator('#csub button').allInnerTexts(), ['المقاطع', 'القوائم', 'الألبومات', 'عن الحساب']);
  for (let i = 0; i < 20 && await n(p, '#cgrid li') < 130; i++) { await p.evaluate(() => scrollTo(0, document.body.scrollHeight)); await p.waitForTimeout(60); } eq(await n(p, '#cgrid li'), 130);
  await p.click('#csort [data-o="2"]'); await until(p, () => /رقم 129/.test((document.querySelector('#cgrid .t') || {}).textContent)); ok(/معاينة/.test(await p.locator('#cgrid li', { hasText: 'رقم 127' }).innerText()), 'preview mark');
  await p.click('#csub [data-s=playlists]'); await until(p, () => /5 مقطع/.test(document.querySelector('#cgrid').innerText)); await p.locator('#cgrid .item').first().click(); await playing(p, 's:11000'); eq(await n(p, '#plist li'), 5); ok(await p.locator('#ask').isVisible(), 'offer to save');
  await p.click('#ask [data-a=y]'); await p.click('#ask [data-a=s]'); await until(p, () => /اتحفظت/.test(document.querySelector('#ask').textContent)); await p.goBack(); await p.waitForTimeout(100); await p.click('#cback'); await p.click('.tabs [data-t=saved]'); ok(/قايمة الثرموديناميكا[\s\S]*SoundCloud[\s\S]*مقطع/.test(await txt(p, '#saved')), await txt(p, '#saved'));
  const calls2 = (await calls(p, 'isShorts')).flatMap((c) => c[1].ids); ok(!calls2.some((x) => /^s:/.test(x)), 'asked YouTube about tracks');
});
T('SC: search inside one account and in all, by title, description and playlist', scApp, async (p) => {
  await toSc(p); await p.fill('#cq', 'انتروبيا'); await p.press('#cq', 'Enter'); await until(p, () => /الإنتروبيا/.test(document.querySelector('#cgrid').innerText)); await p.fill('#cq', 'زقزوق لالولي'); await p.press('#cq', 'Enter'); await until(p, () => /مفيش في الحساب ده/.test(document.querySelector('#cmsg2').textContent)); await p.click('#cback');
  await p.fill('#gsq', 'ثرموديناميكا'); await p.press('#gsq', 'Enter'); await until(p, () => /من الوصف/.test(document.querySelector('#glist').innerText)); ok(/قايمة الثرموديناميكا/.test(await txt(p, '#glist')), 'playlist found'); await shot(p, 'sc-search');
  ok(!(await calls(p, 'channelTab')).length, 'YouTube was asked'); await p.locator('#glist .item', { hasText: 'لقاء' }).first().click(); await playing(p, 's:11061');
});
T('SC: plays on by itself, resumes, and keeps its place in history', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); await shot(p, 'sc-player'); eq(await p.evaluate(() => [document.querySelector('#stage').className, getComputedStyle(document.querySelector('.dl')).display !== 'none']), ['snd', false]);
  ok(!(await p.evaluate(() => cur.ids)).includes('s:11003'), 'a closed track in the queue'); await until(p, () => /استماع/.test(document.querySelector('#vmeta').textContent));
  await p.evaluate(() => { __w.fire('PLAY_PROGRESS', { currentPosition: 95000 }); save(false); }); let h = await p.evaluate(() => hist['v:s:11001']); eq([h.t, h.dur, h.chan, h.title], [95, 600, 's:11', 'مقطع رقم 1']);
  await p.evaluate(() => __w.fire('PLAY_PROGRESS', { currentPosition: 3000, soundId: 999 })); eq(await p.evaluate(() => player.getCurrentTime()), 95, 'an old track moved it');
  await p.evaluate(() => __w.end()); await playing(p, 's:11002'); ok(await p.evaluate(() => progOf('s:11001').done), 'not marked finished'); ok(!await p.locator('#cover').isVisible(), 'end screen between tracks');
  await p.evaluate(() => { __w.fire('PLAY_PROGRESS', { currentPosition: 200000 }); }); await p.goBack(); await p.waitForTimeout(150); ok(await p.locator('#cv').isVisible(), 'not on the account'); eq(await p.evaluate(() => window.__now.state), 'stop');
  await p.click('#cback'); await p.click('.tabs [data-t=main]'); ok(/مقطع رقم 2/.test(await txt(p, '#cont')), 'continue row'); await p.locator('#cont .item').first().click(); await playing(p, 's:11002'); await until(p, () => __w.seeks.includes(200000) && player.getCurrentTime() === 200); await p.goBack();
  await p.click('.tabs [data-t=hist]'); await until(p, () => /SoundCloud/.test(document.querySelector('#hist').innerText)); await shot(p, 'sc-hist');
});
T('SC: a preview leaves no ✓ and no place, and says why', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(7).click(); await playing(p, 's:11007'); await until(p, () => /30 ثانية/.test(document.querySelector('#scnote').textContent)); await shot(p, 'sc-preview');
  await p.evaluate(() => { __w.fire('PLAY_PROGRESS', { currentPosition: 25000 }); __w.end(); }); await playing(p, 's:11008'); eq(await p.evaluate(() => [progOf('s:11007').done, hist['v:s:11007'].t, hist['v:s:11007'].done, document.querySelector('#scnote').classList.contains('hide')]), [false, 0, false, true]);
});
T('SC: after moving to another track, back leaves the player', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); const n = await p.evaluate(() => history.length);
  await p.evaluate(() => goTo(nextIdx())); await playing(p, 's:11002'); eq(await p.evaluate(() => [document.querySelectorAll('#stage iframe').length, history.length]), [1, n]);
  await p.evaluate(() => { window.oldW = __w; goTo(nextIdx()); }); await playing(p, 's:11004'); await p.evaluate(() => { oldW.fire('PLAY_PROGRESS', { currentPosition: 77000 }); oldW.fire('FINISH'); }); eq(await p.evaluate(() => [player.id, player.st, player.getCurrentTime() < 10]), ['s:11004', 1, true]);
  await p.goBack(); await p.waitForTimeout(150); ok(await p.locator('#cv').isVisible(), 'not back on the account');
});
T('SC: a preview in a list with autoplay off ends with the usual screen; a late word after leaving does no harm', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(7).click(); await playing(p, 's:11007'); await until(p, () => player.pv); await p.evaluate(() => { set.auto = false; __w.end(); }); ok(await p.locator('#cover').isVisible(), 'no end screen'); await until(p, () => window.__now.state === 'pause');
  await p.goBack(); await p.waitForTimeout(150); await p.evaluate(() => { onState({ data: 1 }); onState({ data: 0 }); });
});
T('SC: the network back before the player gave up opens the track again', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); await p.evaluate(() => { goTo(2); __w.h.READY = null; window.deadW = __w; }); await p.waitForTimeout(200); eq(await p.evaluate(() => player.st), 3); await p.evaluate(() => dispatchEvent(new Event('online'))); await playing(p, 's:11002'); ok(await p.evaluate(() => __w !== deadW), 'same dead frame');
});
T('SC: a preview played alone keeps the player on screen when it ends, for its sign-in', scApp, async (p) => {
  await toSc(p); await p.evaluate(() => { play({ v: 's:11007', chan: 's:11' }); }); await playing(p, 's:11007'); await until(p, () => player.pv);
  await p.evaluate(() => __w.end()); await p.waitForTimeout(100); ok(await p.locator('#stage').isVisible(), 'the player went away'); ok(!await p.locator('#cover').isVisible(), 'end screen over a preview'); eq(await p.evaluate(() => player.st), 0);
});
T('SC: speed, notes, lists of its own, break and errors', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(4).click(); await playing(p, 's:11004'); await p.click('#spd'); await p.click('#sheetb [data-o="1.5"]'); await until(p, () => player.getPlaybackRate() === 1.5);
  await p.evaluate(() => __w.fire('PLAY_PROGRESS', { currentPosition: 61000 })); await p.click('#nbtn'); await p.fill('#ntext', 'فكرة'); await p.press('#ntext', 'Enter'); await until(p, () => /1:01/.test(document.querySelector('#notes').innerText));
  await p.click('#svb'); ok(/أسمعه بعدين/.test(await txt(p, '#sheetb')) && !/أشوفه بعدين/.test(await txt(p, '#sheetb')), 'its own later list'); await p.click('#sheetb [data-o="my:sc-later"]'); await until(p, () => saved['my:sc-later'] && saved['my:sc-later'].sc === 1); await p.goBack(); await p.waitForTimeout(80);
  await p.evaluate(() => __w.fire('ERROR')); await until(p, () => /مقفول في بلدك/.test(document.querySelector('#msg').textContent)); await p.goBack(); await p.waitForTimeout(80); await p.click('#cback'); await p.click('.tabs [data-t=notes]'); ok(/مقطع رقم 4[\s\S]*فكرة/.test(await txt(p, '#nall')), 'note');
  await p.locator('#nall .note', { hasText: 'فكرة' }).click(); await playing(p, 's:11004'); await until(p, () => __w.seeks.includes(61000)); await p.goBack(); await p.click('.tabs [data-t=saved]'); await p.locator('#saved .item', { hasText: 'أسمعه' }).click(); await playing(p, 's:11004');
});
T('SC: links, YouTube to SoundCloud and back', scApp, async (p) => {
  await until(p, () => !document.querySelector('[data-t=sc]').classList.contains('hide')); await p.fill('#u', 'Listen to this on #SoundCloud https://on.soundcloud.com/u11/t9?t=1:05'); await p.press('#u', 'Enter'); await playing(p, 's:11009'); await until(p, () => __w.seeks.includes(65000));
  await until(p, () => document.querySelector('#vinfo [data-scl]')); await p.locator('#vinfo summary').first().click(); await p.click('#vinfo [data-scl]'); await playing(p, 's:12001'); await p.goBack(); await until(p, () => !document.querySelector('#home').classList.contains('hide'));
  await p.fill('#u', 'https://youtu.be/oldvideo001'); await p.press('#u', 'Enter'); await until(p, () => window.__p && window.__p.st === 1); eq(await p.evaluate(() => [document.querySelector('#stage').className, window.__now.state, player instanceof ScPlayer]), ['', 'stop', false]); await p.goBack();
  await p.fill('#u', 'https://soundcloud.com/u11/sets/a'); await p.press('#u', 'Enter'); await playing(p, 's:11000'); await p.goBack(); await p.fill('#u', 'https://soundcloud.com/discover'); await p.press('#u', 'Enter'); await until(p, () => /مش مقطع/.test(document.querySelector('#err').textContent));
});
T('SC: a preview keeps the place and ✓ from before, and signing in goes back to it', { ...scApp, store: { ...scStore, 'calm-player-history-v1': { 'v:s:11007': { v: 's:11007', title: 'مقطع رقم 7', t: 300, dur: 600, chan: 's:11', updated: 9 }, 'v:s:11017': { v: 's:11017', title: 'مقطع رقم 17', t: 0, dur: 600, done: true, chan: 's:11', updated: 8 } } } }, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(7).click(); await playing(p, 's:11007'); await until(p, () => player.pv); await p.evaluate(() => { __w.fire('PLAY_PROGRESS', { currentPosition: 9000 }); save(false); }); eq(await p.evaluate(() => [hist['v:s:11007'].t, hist['v:s:11007'].done, player.back()]), [300, false, 300]);
  await p.goBack(); await p.waitForTimeout(80); await p.locator('#cgrid .item').nth(17).click(); await playing(p, 's:11017'); await until(p, () => player.pv); await p.evaluate(() => save(false)); eq(await p.evaluate(() => hist['v:s:11017'].done), true);
});
T("SC: SoundCloud's own download button is on; signing in for it doesn't stop the track, a preview starts over", scApp, async (p) => {
  const say = (on) => p.evaluate((signed) => dispatchEvent(new MessageEvent('message', { origin: 'https://w.soundcloud.com', source: player.f.contentWindow, data: { calmSc: 'signed', signed } })), on);
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); eq(await p.evaluate(() => new URL(player.f.src).searchParams.get('download')), 'true');
  await p.evaluate(() => { window.f1 = player.f; }); await say(true); await p.waitForTimeout(80); eq(await p.evaluate(() => [scSigned, player.f === f1, player.st]), [true, true, 1]);
  await say(false); await p.goBack(); await p.waitForTimeout(80); await p.locator('#cgrid .item').nth(7).click(); await playing(p, 's:11007'); await until(p, () => player.pv); await p.evaluate(() => { window.f1 = player.f; }); await say(true); await p.waitForTimeout(80); ok(await p.evaluate(() => player.f !== f1), 'the preview was not opened again');
});
T('SC: after a download starts, the track goes on from its place', scApp, async (p) => {
  const leave = () => p.evaluate(() => dispatchEvent(new MessageEvent('message', { origin: 'https://w.soundcloud.com', source: player.f.contentWindow, data: { calmSc: 'leaving' } })));
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); await p.evaluate(() => __w.fire('PLAY_PROGRESS', { currentPosition: 95000 }));
  await leave(); await p.evaluate(() => { __w.on = 0; __w.fire('PAUSE', { currentPosition: 0 }); window.f1 = player.f; __press('again'); }); await until(p, () => player.f !== f1); await playing(p, 's:11001'); await until(p, () => __w.seeks.includes(95000));
  await p.evaluate(() => player.pauseVideo()); await until(p, () => player.st === 2); await leave(); await p.evaluate(() => { window.f1 = player.f; __press('again'); }); await until(p, () => player.f !== f1); await p.waitForTimeout(150); ok(await p.evaluate(() => player.st !== 1 && !__w.on), 'started by itself');
  await p.evaluate(() => player.playVideo()); await playing(p, 's:11001'); await p.evaluate(() => __w.fire('PLAY_PROGRESS', { currentPosition: 200000 })); await leave(); await p.evaluate(() => { __w.on = 0; __w.fire('PAUSE', { currentPosition: 0 }); }); eq(await p.evaluate(() => [player.st, Math.round(hist['v:s:11001'].t)]), [2, 200], 'the place was lost');
  await p.evaluate(() => { player.pauseVideo(); window.f1 = player.f; }); await p.evaluate(() => { __press('again'); }); await until(p, () => player.f !== f1); await p.waitForTimeout(150); ok(await p.evaluate(() => player.st !== 1), 'a pause meanwhile was lost');
  await leave(); await p.evaluate(() => { window.f1 = player.f; player.playVideo(); }); await until(p, () => player.f !== f1); await playing(p, 's:11001');
});
T('SC: a pause while it loads holds, and play starts it', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); await p.evaluate(() => { goTo(2); player.pauseVideo(); }); await p.waitForTimeout(300); eq(await p.evaluate(() => [player.id, player.st, __w.on]), ['s:11002', 2, 0]); await p.evaluate(() => player.playVideo()); await playing(p, 's:11002');
});
T('SC: a track that never starts is not called playing, and starts when the network is back', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); await p.evaluate(() => { goTo(2); __w.realPlay = __w.play; __w.play = () => {}; player.stuck(player.n); }); await until(p, () => window.__now.state === 'pause'); await p.evaluate(() => { dispatchEvent(new Event('online')); }); await playing(p, 's:11002');
});
T('SC: a closed track does not stop the list; a track gone from its list plays alone', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); await p.evaluate(() => __w.fire('ERROR')); await playing(p, 's:11002');
  await p.evaluate(() => play({ list: 'sl:115', v: 's:11060', t: 50 })); await playing(p, 's:11060'); eq(await p.evaluate(() => cur.list), undefined);
});
T('SC: play on the lock screen after a single track ended', scApp, async (p) => {
  await until(p, () => scOn); await p.fill('#u', 'https://soundcloud.com/u11/t9'); await p.press('#u', 'Enter'); await playing(p, 's:11009'); await until(p, () => window.__press); await p.evaluate(() => __w.end()); await until(p, () => hold); await p.evaluate(() => { const f = window.__press; window.__press = null; f('play'); }); await playing(p, 's:11009');
});
T('SC: buttons of the notification', scApp, async (p) => {
  await toSc(p); await p.locator('#cgrid .item').nth(1).click(); await playing(p, 's:11001'); await until(p, () => window.__now && window.__now.state === 'play' && window.__press); eq(await p.evaluate(() => [__now.title, __now.artist, __now.next, __now.prev]), ['مقطع رقم 1', 'أحمد', true, true]);
  const press = async (c) => { await until(p, () => window.__press); await p.evaluate((x) => { const f = window.__press; window.__press = null; f(x); }, c); };
  await press('pause'); await until(p, () => player.st === 2 && window.__now.state === 'pause'); await press('play'); await until(p, () => player.st === 1); await press('next'); await playing(p, 's:11002'); await press('seek:120000'); await until(p, () => __w.seeks.includes(120000)); await press('prev'); await until(p, () => __w.seeks.includes(0)); await press('prev'); await playing(p, 's:11001');
});
T('SC: new tracks, and a backup keeps it all', scApp, async (p) => {
  await until(p, () => !document.querySelector('[data-t=sc]').classList.contains('hide')); await p.click('.tabs [data-t=sc]'); await until(p, () => document.querySelector('#clist .badge')); await p.click('#cltabs [data-c=new]'); await until(p, () => document.querySelectorAll('#cnewl li').length === 18); ok(/أحمد/.test(await txt(p, '#cnewl')) && !/قناة/.test(await txt(p, '#cnewl')), 'whose'); ok((await p.evaluate(() => BK)).includes('calm-sc-chan') && (await p.evaluate(() => SYNC)).includes('calm-sc-meta'), 'backup');
});

/* the Data API, for the site with a key */
function keyed(u, ctx) {
  const q = u.searchParams, path = u.pathname.split('/').pop(), v = (i) => ({ snippet: { title: 'الديناميكا الحرارية ' + i, description: 'وصف', publishedAt: '2026-01-01T00:00:00Z', channelId: q.get('channelId') }, contentDetails: { videoId: 'key' + String(i).padStart(8, '0'), videoPublishedAt: '2026-01-01T00:00:00Z' }, id: { videoId: 'key' + String(i).padStart(8, '0') } });
  if (path === 'channels') return { items: [{ id: q.get('id'), snippet: { title: 'قناة أ', description: 'عن', thumbnails: {} }, statistics: { subscriberCount: '1200', videoCount: '400' } }] };
  if (path === 'playlistItems') { const f = +(q.get('pageToken') || 0); return { items: Array.from({ length: Math.min(50, 400 - f) }, (_, i) => v(f + i)), nextPageToken: f + 50 < 400 ? String(f + 50) : undefined }; }
  if (path === 'videos') return { items: (q.get('id') || '').split(',').map((id) => ({ id, snippet: { title: id, channelId: 'UCx', liveBroadcastContent: 'none', publishedAt: '2026-01-01T00:00:00Z' }, contentDetails: { duration: 'PT1H2M3S' }, statistics: { viewCount: '12345' } })) };
  if (path === 'search') { ctx.searches++; return { items: [v(1)] }; }
  return { items: [] };
}
const todo = tests.filter((t) => t.name.includes(ONLY)); let k = 0;
await Promise.all([1, 2, 3, 4].map(async () => { while (k < todo.length) await run(todo[k++]); }));
await b.close(); srv.close(); console.log('failures: ' + bad); process.exit(bad ? 1 : 0);
