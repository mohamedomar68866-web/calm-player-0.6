// Reads public channel pages from YouTube (no API key). Only answers Calm Player's own content script.
browser.runtime.onMessage.addListener((msg, sender) =>
  handle(msg || {}, pageOf(sender)).then((data) => ({ data }), (e) => ({ error: String((e && e.message) || e) })));

// Which of the app's two pages sent this (the browser sets sender.url, the page can't fake it).
// The app itself only sees this helper as the sender, so it relies on this answer for the requests
// that switch modes or touch the shared data.
function pageOf(sender) {
  const u = String((sender && sender.url) || '');
  if (u.startsWith('https://mohamedomar68866-web.github.io/calm-player-0.6/')) return 'online';
  if (/^http:\/\/127\.0\.0\.1:4713[01]\//.test(u)) return 'offline';
  return '';
}

async function getText(url) {
  const r = await fetch(url, { credentials: 'include', headers: { 'Accept-Language': 'ar,en;q=0.8' } });
  if (!r.ok) throw new Error('http ' + r.status);
  return r.text();
}

function decode(s) {
  return String(s || '').replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>')
    .replace(/&#(\d+);/g, (m, n) => String.fromCharCode(+n)).replace(/\\u0026/g, '&');
}

function initialData(html) {
  // Desktop YouTube writes ytInitialData = {...}; mobile YouTube (m.youtube.com) writes an escaped JS string '\x7b...'
  const m = /(?:(?:var|let|const)\s+ytInitialData|window\[['"]ytInitialData['"]\])\s*=\s*/.exec(html);
  let i = m ? m.index + m[0].length : html.indexOf('ytInitialData');
  if (i < 0) throw new Error('nodata');
  if (!m) { const eq = html.indexOf('=', i); if (eq < 0) throw new Error('nodata'); i = eq + 1; }
  while (i < html.length && /\s/.test(html[i])) i++;
  const q = html[i];
  if (q === "'" || q === '"') {
    let j = i + 1;
    while (j < html.length) {
      const ch = html[j];
      if (ch === '\\') { j += 2; continue; }
      if (ch === q) break;
      j++;
    }
    if (j >= html.length) throw new Error('nodata');
    const raw = html.slice(i + 1, j).replace(/\\(x[0-9a-fA-F]{2}|u\{[0-9a-fA-F]+\}|u[0-9a-fA-F]{4}|.)/g, (_, e) => {
      if (e[0] === 'x') return String.fromCharCode(parseInt(e.slice(1), 16));
      if (e[0] === 'u') return e[1] === '{' ? String.fromCodePoint(parseInt(e.slice(2, -1), 16)) : String.fromCharCode(parseInt(e.slice(1), 16));
      return { n: '\n', r: '\r', t: '\t', b: '\b', f: '\f' }[e] || e;
    });
    return JSON.parse(raw);
  }
  const start = html.indexOf('{', i);
  if (start < 0) throw new Error('nodata');
  let depth = 0, inStr = false, esc = false;
  for (let j = start; j < html.length; j++) {
    const ch = html[j];
    if (inStr) { if (esc) esc = false; else if (ch === '\\') esc = true; else if (ch === '"') inStr = false; continue; }
    if (ch === '"') inStr = true;
    else if (ch === '{') depth++;
    else if (ch === '}') { depth--; if (depth === 0) return JSON.parse(html.slice(start, j + 1)); }
  }
  throw new Error('nodata');
}

function text(t) {
  if (!t) return '';
  if (typeof t === 'string') return t;
  if (t.simpleText) return t.simpleText;
  if (t.content) return t.content;
  if (Array.isArray(t.runs)) return t.runs.map((r) => r.text || '').join('');
  return '';
}

function firstImage(o, depth) {
  if (!o || typeof o !== 'object' || (depth || 0) > 8) return '';
  if (typeof o.url === 'string' && /ytimg|ggpht|googleusercontent/.test(o.url)) return o.url.startsWith('//') ? 'https:' + o.url : o.url;
  for (const k in o) { const r = firstImage(o[k], (depth || 0) + 1); if (r) return r; }
  return '';
}

function countText(o, depth) {
  if (!o || typeof o !== 'object' || (depth || 0) > 10) return '';
  for (const k in o) {
    const v = o[k];
    if (typeof v === 'string' && /\d/.test(v) && /(video|فيديو|مقطع)/i.test(v) && v.length < 40) return v;
    const r = countText(v, (depth || 0) + 1); if (r) return r;
  }
  return '';
}

function channelUrl(input) {
  const s = String(input || '').trim();
  let m = s.match(/(?:youtube\.com\/channel\/|^)(UC[\w-]{22})/);
  if (m) return 'https://www.youtube.com/channel/' + m[1];
  m = s.match(/(@[^\/?#\s]+)/);
  if (m) return 'https://www.youtube.com/' + m[1];
  m = s.match(/youtube\.com\/(c|user)\/([^\/?#\s]+)/);
  if (m) return 'https://www.youtube.com/' + m[1] + '/' + m[2];
  return null;
}

/* ---------- YouTube's own data service (the one youtube.com uses), for the user's saved channels ---------- */
const YT = 'https://www.youtube.com/youtubei/v1/';
let ytVer = '2.20261201.00.00', ytVerAt = 0;
/* YouTube refuses requests that say they come from an extension, so this helper's own calls name YouTube as the origin */
try {
  browser.webRequest.onBeforeSendHeaders.addListener((d) => {
    if (!String(d.originUrl || d.documentUrl || '').startsWith('moz-extension://')) return {};
    const h = d.requestHeaders.filter((x) => !/^(origin|referer)$/i.test(x.name));
    h.push({ name: 'Origin', value: 'https://www.youtube.com' });
    return { requestHeaders: h };
  }, { urls: [YT + '*'] }, ['blocking', 'requestHeaders']);
} catch (e) {}

async function yt(ep, body, hl) {
  const go = () => fetch(YT + ep + '?prettyPrint=false', {
    method: 'POST', credentials: 'omit',
    headers: { 'Content-Type': 'application/json', 'X-YouTube-Client-Name': '1', 'X-YouTube-Client-Version': ytVer },
    body: JSON.stringify(Object.assign({ context: { client: { clientName: 'WEB', clientVersion: ytVer, hl: hl || 'ar', gl: 'EG' } } }, body)),
  });
  let r = await go();
  if (r.status === 400 && Date.now() - ytVerAt > 6e5) {
    // the version above got too old: take today's from YouTube's page and try once more
    ytVerAt = Date.now();
    const v = (/"INNERTUBE_CLIENT_VERSION":"([\d.]+)"/.exec(await getText('https://www.youtube.com/')) || [])[1];
    if (v) { ytVer = v; r = await go(); }
  }
  if (!r.ok) throw new Error('http ' + r.status);
  return r.json();
}

const arr = (x) => (Array.isArray(x) ? x : []);
const dig = (o, path) => path.split('.').reduce((x, k) => (x == null ? x : x[k]), o);
const https = (u) => (typeof u !== 'string' ? '' : u.startsWith('//') ? 'https:' + u : u);
const bigImage = (t) => { const a = arr(t && (t.thumbnails || t.sources)); return a.length ? https(a[a.length - 1].url) : ''; };
/* walks everything under o; f returns true to stop going deeper there */
function walk(o, f, d) {
  if (!o || typeof o !== 'object' || (d || 0) > 45) return;
  if (Array.isArray(o)) { for (const x of o) walk(x, f, (d || 0) + 1); return; }
  if (f(o)) return;
  for (const k in o) walk(o[k], f, (d || 0) + 1);
}
const isTime = (s) => /^\d{1,2}(:\d{2}){1,2}$/.test(s);
const VID = /^[\w-]{11}$/;

/* turns one entry of a YouTube list into {type:'v'|'s'|'p', id, title, ...}; undefined = not an entry, null = skip it */
function readItem(o) {
  const v = o.videoRenderer || o.gridVideoRenderer || o.compactVideoRenderer || o.playlistVideoRenderer;
  if (v) {
    if (!VID.test(v.videoId || '')) return null;
    const styles = JSON.stringify([v.thumbnailOverlays, v.badges]);
    const it = { type: 'v', id: v.videoId, title: text(v.title), dur: text(v.lengthText), views: text(v.shortViewCountText) || text(v.viewCountText), when: text(v.publishedTimeText) };
    const sn = text(v.descriptionSnippet) || arr(v.detailedMetadataSnippets).map((x) => text(x && x.snippetText)).join(' … '); if (sn) it.snip = sn.slice(0, 300);
    const by = dig(v, 'ownerText.runs.0.navigationEndpoint.browseEndpoint.browseId') || dig(v, 'longBylineText.runs.0.navigationEndpoint.browseEndpoint.browseId') || dig(v, 'shortBylineText.runs.0.navigationEndpoint.browseEndpoint.browseId'); if (by) it.ch = by;
    walk(v.thumbnailOverlays, (x) => { const t = x.thumbnailOverlayTimeStatusRenderer; if (t && !it.dur && isTime(text(t.text).trim())) it.dur = text(t.text).trim(); });
    if (/"LIVE"|BADGE_STYLE_TYPE_LIVE_NOW/.test(styles)) it.live = 1;
    if (/"UPCOMING"/.test(styles) || v.upcomingEventData) it.soon = 1;
    if (/MEMBERS_ONLY/.test(styles)) it.members = 1;
    return it;
  }
  const l = o.lockupViewModel;
  if (l) {
    const md = dig(l, 'metadata.lockupMetadataViewModel') || {}, kind = l.contentType || '';
    if (/PLAYLIST|PODCAST|COURSE|ALBUM/.test(kind)) {
      return /^[\w-]{10,}$/.test(l.contentId || '') ? { type: 'p', id: l.contentId, title: text(md.title), thumb: firstImage(l.contentImage), count: countText(l.contentImage) } : null;
    }
    if (!/VIDEO/.test(kind)) return null;
    if (!VID.test(l.contentId || '')) return null;
    const it = { type: 'v', id: l.contentId, title: text(md.title), dur: '', views: '', when: '' };
    const parts = [];
    walk(md.metadata, (x) => { if (Array.isArray(x.metadataParts)) x.metadataParts.forEach((q) => { const t = text(q && q.text); if (t) parts.push(t); }); });
    parts.forEach((t) => {
      if (!it.when && /ago|قبل|منذ|مضت|Streamed|Premiered|تم بث/i.test(t)) it.when = t;
      else if (!it.views && /\d/.test(t) && /view|مشاهد|watching|يشاهد/i.test(t)) it.views = t;
    });
    walk(l.contentImage, (x) => {
      const b = x.thumbnailBadgeViewModel; if (!b) return;
      const t = text(b.text).trim();
      if (isTime(t)) it.dur = t;
      else if (/LIVE/.test(b.badgeStyle || '')) it.live = 1;
    });
    walk(md.metadata, (x) => { const b = dig(x, 'browseEndpoint.browseId'); if (!it.ch && /^UC/.test(b || '')) it.ch = b; return !!it.ch; });
    const raw = JSON.stringify([md.metadata, l.contentImage]);
    if (/BADGE_MEMBERS_ONLY|MEMBERS_ONLY/.test(raw)) it.members = 1;
    if (!it.dur && !it.live && /UPCOMING/.test(raw)) it.soon = 1;
    return it;
  }
  const s = o.shortsLockupViewModel;
  if (s) {
    const id = dig(s, 'onTap.innertubeCommand.reelWatchEndpoint.videoId') || String(s.entityId || '').replace(/^shorts-shelf-item-/, '');
    if (!VID.test(id)) return null;
    return { type: 's', id, title: text(dig(s, 'overlayMetadata.primaryText')) || String(s.accessibilityText || '').split(/[,،]/)[0],
      views: text(dig(s, 'overlayMetadata.secondaryText')) || (/[,،]\s*([^,،]*\d[^,،]*(?:مشاهد|view)\S*)/.exec(String(s.accessibilityText || '')) || [])[1] || '' };
  }
  if (o.reelItemRenderer) {
    const r = o.reelItemRenderer;
    return VID.test(r.videoId || '') ? { type: 's', id: r.videoId, title: text(r.headline), views: text(r.viewCountText) } : null;
  }
  const p = o.playlistRenderer || o.gridPlaylistRenderer || o.compactStationRenderer;
  if (p) {
    return /^[\w-]{10,}$/.test(p.playlistId || '') ? { type: 'p', id: p.playlistId, title: text(p.title), thumb: firstImage(p.thumbnail || p.thumbnails || p.thumbnailRenderer),
      count: text(p.videoCountText) || text(p.videoCountShortText) || (p.videoCount ? p.videoCount + ' فيديو' : '') } : null;
  }
  const w = o.gridShowRenderer;
  if (w) {
    const id = String(dig(w, 'navigationEndpoint.browseEndpoint.browseId') || '').replace(/^VL/, '');
    return /^[\w-]{10,}$/.test(id) ? { type: 'p', id, title: text(w.title), thumb: firstImage(w.thumbnailRenderer), count: text(dig(w, 'thumbnailOverlays.0.thumbnailOverlayBottomPanelRenderer.text')) } : null;
  }
  const b = o.backstagePostRenderer;
  if (b) {
    const it = { type: 'post', id: String(b.postId || ''), text: text(b.contentText), when: text(b.publishedTimeText), likes: text(b.voteCount), imgs: [], poll: [], video: null };
    walk(b.backstageAttachment, (x) => {
      if (x.backstageImageRenderer) { const u = bigImage(x.backstageImageRenderer.image); if (u) it.imgs.push(u); return true; }
      if (x.pollRenderer) { it.votes = text(x.pollRenderer.totalVotes); arr(x.pollRenderer.choices).forEach((c) => it.poll.push(text(c.text))); return true; }
      if (x.videoRenderer) { const q = readItem(x); if (q) it.video = { id: q.id, title: q.title, dur: q.dur }; return true; }
      return false;
    });
    return it;
  }
  return undefined;
}

const tokenOf = (c) => { let t = ''; walk(c, (o) => { if (!t && dig(o, 'continuationCommand.token')) t = o.continuationCommand.token; return !!t; }); return t; };

/* reads a page of a list: its entries, the token of the next page, and the sort buttons */
function readList(root) {
  const items = [], seen = new Set(), sorts = [];
  let next = '';
  walk(root, (o) => {
    const chip = o.chipCloudChipRenderer || o.chipViewModel;
    if (chip) {
      // channels with members get «الأحدث» as a small menu, with the orders inside it
      const menu = [];
      walk(chip.tapCommand, (x) => { const l = x.listItemViewModel; if (!l) return false; menu.push({ title: text(l.title), next: tokenOf(l), on: chip.selected && l.isSelected ? 1 : 0 }); return true; });
      if (menu.length) { if (!menu.some((m) => m.on)) menu[0].on = 1; sorts.push(...menu); return true; }
      // «الأحدث / الأشهر / الأقدم», as YouTube shows them for this channel
      const t = tokenOf(chip), title = text(chip.text); if (title) sorts.push({ title, next: t, on: chip.isSelected || chip.selected ? 1 : 0 });
      return true;
    }
    const more = o.continuationItemRenderer || o.continuationItemViewModel;
    if (more) { next = tokenOf(more) || next; return true; }
    const it = readItem(o);
    if (it === undefined) return false;
    if (it && it.id && !seen.has(it.type + it.id)) { seen.add(it.type + it.id); items.push(it); }
    return true;
  });
  return { items, next, sorts };
}

const TABS = { featured: 'home', videos: 'videos', shorts: 'shorts', streams: 'live', courses: 'courses', playlists: 'playlists', podcasts: 'podcasts', releases: 'releases', posts: 'posts', community: 'posts', search: 'search' };
// other tabs YouTube may give a channel (e.g. shows) keep YouTube's own name; the shop and the membership page only lead outside
const tabName = (t) => { const u = String(dig(t, 'endpoint.commandMetadata.webCommandMetadata.url') || '').split('?')[0].split('/').pop(); return TABS[u] || (/^[a-z]{3,20}$/.test(u) && !/^(store|membership|about|channels)$/.test(u) ? u : ''); };
const tabsOf = (j) => arr(dig(j, 'contents.twoColumnBrowseResultsRenderer.tabs') || dig(j, 'contents.singleColumnBrowseResultsRenderer.tabs')).map((t) => t.tabRenderer || t.expandableTabRenderer).filter(Boolean);
const VIDEOS_TAB = 'EgZ2aWRlb3PyBgQKAjoA', SEARCH_TAB = 'EgZzZWFyY2jyBgQKAloA';
const goodId = (id) => { if (!/^UC[\w-]{22}$/.test(id || '')) throw new Error('badid'); return id; };
const goodToken = (t) => { if (typeof t !== 'string' || !/^[\w%=-]{10,8000}$/.test(t)) throw new Error('badtoken'); return t; };

async function channelInfo(id) {
  const j = await yt('browse', { browseId: goodId(id) });
  const md = dig(j, 'metadata.channelMetadataRenderer') || {}, hd = j.header || {};
  const out = { id, name: md.title || '', about: md.description || '', img: bigImage(md.avatar), banner: '', subs: '', videos: '', tabs: [], search: '' };
  walk(hd, (o) => {
    if (o.imageBannerViewModel && !out.banner) out.banner = bigImage(o.imageBannerViewModel.image);
    if (o.banner && o.banner.thumbnails && !out.banner) out.banner = bigImage(o.banner);
    if (Array.isArray(o.metadataParts)) o.metadataParts.forEach((p) => {
      const t = text(p && p.text);
      if (!out.subs && /subscriber|مشترك/i.test(t)) out.subs = t; else if (!out.videos && /\d/.test(t) && /video|فيديو|مقطع/i.test(t)) out.videos = t;
    });
    if (o.subscriberCountText && !out.subs) out.subs = text(o.subscriberCountText);
    return false;
  });
  tabsOf(j).forEach((t) => { const n = tabName(t), p = dig(t, 'endpoint.browseEndpoint.params'); if (!p || !n) return; if (n === 'search') out.search = p; else out.tabs.push({ tab: n, title: String(t.title || ''), params: p }); });
  return out;
}

async function channelTab(a) {
  if (a.next) {
    const j = await yt('browse', { continuation: goodToken(a.next) });
    // a sort button answers with the new list too, so read all of what came back
    return readList([j.onResponseReceivedActions, j.onResponseReceivedEndpoints]);
  }
  const body = { browseId: goodId(a.id), params: goodToken(String(a.params || (a.tab === 'search' ? SEARCH_TAB : VIDEOS_TAB))) };
  if (a.q) body.query = String(a.q).slice(0, 200);
  const j = await yt('browse', body);
  const sel = tabsOf(j).find((t) => t.selected);
  // YouTube answers with the home tab when a channel doesn't have the one asked for
  if (!sel || (a.tab && tabName(sel) !== a.tab)) return { items: [], next: '', sorts: [] };
  if (a.tab === 'home') return homeShelves(sel.content, a.id);
  const r = readList(sel.content);
  // searching inside a channel: only this channel's own videos, whatever YouTube adds
  if (a.tab === 'search') r.items = r.items.filter((x) => !x.ch || x.ch === a.id);
  return r;
}

/* the channel's own front page, row by row; anything on it that belongs to another channel is left out */
function homeShelves(root, id) {
  const out = [];
  const foreign = (o) => { let f = false; walk(o, (x) => { const b = dig(x, 'browseEndpoint.browseId'); if (/^UC/.test(b || '') && b !== id) f = true; return f; }); return f; };
  const read = (o) => {
    const items = [], seen = new Set();
    walk(o, (x) => {
      const it = readItem(x); if (it === undefined) return false;
      if (it && it.id && !seen.has(it.id) && !foreign(x)) { seen.add(it.id); items.push(it); }
      return true;
    });
    return items;
  };
  walk(root, (o) => {
    const v = o.channelVideoPlayerRenderer;
    if (v && VID.test(v.videoId || '')) { out.push({ type: 'shelf', id: 'h' + out.length, title: '', items: [{ type: 'v', id: v.videoId, title: text(v.title), dur: '', views: text(v.viewCountText), when: text(v.publishedTimeText) }] }); return true; }
    const s = o.shelfRenderer || o.reelShelfRenderer || o.richShelfRenderer;
    if (s) { const items = read(s.content || s.items || s.contents); if (items.length) out.push({ type: 'shelf', id: 'h' + out.length, title: text(s.title), items }); return true; }
    return false;
  });
  return { items: out, next: '', sorts: [] };
}

/* a whole playlist, 100 videos at a time */
async function playlist(a) {
  if (a.next) { const j = await yt('browse', { continuation: goodToken(a.next) }); return readList([j.onResponseReceivedActions, j.onResponseReceivedEndpoints]); }
  if (!/^[\w-]{10,80}$/.test(a.id || '')) throw new Error('badid');
  const j = await yt('browse', { browseId: 'VL' + a.id });
  const r = readList(j.contents);
  r.title = text(dig(j, 'metadata.playlistMetadataRenderer.title')) || text(dig(j, 'header.playlistHeaderRenderer.title')) || text(dig(j, 'header.pageHeaderRenderer.pageTitle'));
  r.items = r.items.filter((x) => x.type === 'v');
  return r;
}

/* description text with every shortened link written in full */
function fullText(d) {
  let t = String((d && d.content) || '');
  arr(d && d.commandRuns).slice().sort((x, y) => (y.startIndex || 0) - (x.startIndex || 0)).forEach((r) => {
    const c = dig(r, 'onTap.innertubeCommand') || {}, i = r.startIndex || 0, part = t.substr(i, r.length || 0);
    let u = dig(c, 'urlEndpoint.url') || '';
    if (u) { try { const x = new URL(u, 'https://www.youtube.com'); u = x.pathname === '/redirect' && x.searchParams.get('q') ? x.searchParams.get('q') : x.href; } catch (e) { u = ''; } }
    else if (dig(c, 'watchEndpoint.videoId') && !isTime(part.trim())) u = 'https://www.youtube.com/watch?v=' + c.watchEndpoint.videoId + (c.watchEndpoint.startTimeSeconds ? '&t=' + c.watchEndpoint.startTimeSeconds : '');
    if (u) t = t.slice(0, i) + ' ' + u + ' ' + t.slice(i + (r.length || 0));
  });
  return t;
}

async function videoInfo(id) {
  if (!VID.test(id || '')) throw new Error('badid');
  const j = await yt('next', { videoId: id });
  const out = { id, title: '', views: '', date: '', likes: '', about: '', chId: '', chName: '', chImg: '', subs: '', chapters: [], comments: '' };
  arr(dig(j, 'contents.twoColumnWatchNextResults.results.results.contents')).forEach((c) => {
    const p = c.videoPrimaryInfoRenderer, s = c.videoSecondaryInfoRenderer, i = c.itemSectionRenderer;
    if (p) {
      out.title = text(p.title);
      const vc = dig(p, 'viewCount.videoViewCountRenderer') || {};
      out.views = text(vc.viewCount) || text(vc.originalViewCount) || text(vc.shortViewCount);
      out.date = text(p.dateText) || text(p.relativeDateText);
      walk(p.videoActions, (o) => {
        const b = o.likeButtonViewModel && dig(o, 'likeButtonViewModel.toggleButtonViewModel.toggleButtonViewModel.defaultButtonViewModel.buttonViewModel');
        if (b && !out.likes && /\d/.test(b.title || '')) out.likes = b.title;
        return !!out.likes;
      });
    }
    if (s) {
      const w = dig(s, 'owner.videoOwnerRenderer') || {};
      out.chName = text(w.title); out.chImg = bigImage(w.thumbnail); out.subs = text(w.subscriberCountText);
      out.chId = dig(w, 'navigationEndpoint.browseEndpoint.browseId') || dig(w, 'title.runs.0.navigationEndpoint.browseEndpoint.browseId') || '';
      if (!out.chId) walk(s.owner, (o) => { const b = dig(o, 'browseEndpoint.browseId'); if (b && !out.chId && /^UC/.test(b)) { out.chId = b; } return !!out.chId; });
      out.about = s.attributedDescription ? fullText(s.attributedDescription) : text(s.description);
    }
    if (i && /comment/.test(i.sectionIdentifier || '')) walk(i, (o) => { if (o.continuationItemRenderer) { out.comments = tokenOf(o.continuationItemRenderer); return true; } return false; });
  });
  const lists = {};
  arr(j.engagementPanels).forEach((e) => {
    const p = e.engagementPanelSectionListRenderer || {}, id2 = String(p.panelIdentifier || p.targetId || '');
    if (!/macro-markers/.test(id2)) return;
    const a = [];
    walk(p.content, (o) => {
      const m = o.macroMarkersListItemRenderer; if (!m) return false;
      const t = dig(m, 'onTap.watchEndpoint.startTimeSeconds');
      if (text(m.title)) a.push({ t: +t || 0, title: text(m.title) });
      return true;
    });
    if (a.length) lists[/description/.test(id2) ? 'a' : 'b'] = a;
  });
  out.chapters = (lists.a || lists.b || []).slice(0, 300);
  return out;
}

async function comments(token) {
  const j = await yt('next', { continuation: goodToken(token) });
  const ent = {};
  arr(dig(j, 'frameworkUpdates.entityBatchUpdate.mutations')).forEach((m) => { const c = dig(m, 'payload.commentEntityPayload'); if (c && c.key) ent[c.key] = c; });
  const out = { items: [], next: '', count: '', sorts: [] };
  const add = (vm, replies) => {
    const c = ent[vm && vm.commentKey]; if (!c) return;
    const a = c.author || {}, p = c.properties || {}, t = c.toolbar || {};
    const it = { id: p.commentId || '', text: text(p.content), when: p.publishedTime || '', name: a.displayName || '', img: https(a.avatarThumbnailUrl), owner: a.isCreator ? 1 : 0,
      likes: String(t.likeCountNotliked || '').trim(), replies: String(t.replyCount || '').trim(), pinned: vm.pinnedText ? 1 : 0, more: '' };
    walk(replies, (o) => { if (o.continuationItemRenderer) { it.more = it.more || tokenOf(o.continuationItemRenderer); return true; } return false; });
    out.items.push(it);
  };
  walk([j.onResponseReceivedEndpoints, j.onResponseReceivedActions], (o) => {
    if (o.commentsHeaderRenderer) {
      const h = o.commentsHeaderRenderer;
      out.count = text(h.countText) || text(h.commentsCount);
      arr(dig(h, 'sortMenu.sortFilterSubMenuRenderer.subMenuItems')).forEach((x) => { const t = dig(x, 'serviceEndpoint.continuationCommand.token'); if (t) out.sorts.push(t); });
      return true;
    }
    if (o.commentThreadRenderer) { const c = o.commentThreadRenderer; add(dig(c, 'commentViewModel.commentViewModel'), c.replies); return true; }
    if (o.commentViewModel) { add(o.commentViewModel.commentViewModel || o.commentViewModel, null); return true; }
    if (o.continuationItemRenderer) { out.next = tokenOf(o.continuationItemRenderer) || out.next; return true; }
    return false;
  });
  return out;
}

/* the newest long videos of a channel: its small public feed (exact dates), or its videos tab when the feed is down */
async function latest(id) {
  goodId(id);
  try {
    const x = await getText('https://www.youtube.com/feeds/videos.xml?playlist_id=UULF' + id.slice(2));
    const a = x.split('<entry>').slice(1).map((e) => {
      const g = (r) => decode((r.exec(e) || [])[1]);
      return { type: 'v', id: g(/<yt:videoId>([\w-]{11})</), title: g(/<title>([^<]*)</), at: Date.parse(g(/<published>([^<]*)</)) || 0, ch: id };
    }).filter((v) => v.id);
    if (a.length) return a;
  } catch (e) {}
  return (await channelTab({ id, tab: 'videos' })).items.slice(0, 15).map((v) => Object.assign(v, { ch: id }));
}

/* The embedded SoundCloud player offers its sign-in only behind its «Follow» and «Like» buttons, which would also follow or
   like. Calm Player uses them for the sign-in alone (see sc.js), so the follow or like itself never leaves the phone. */
try {
  browser.webRequest.onBeforeRequest.addListener((d) => ({ cancel: !/^(GET|HEAD|OPTIONS)$/.test(d.method) && /\/(followings|track_likes|playlist_likes)\b/.test(new URL(d.url).pathname) }),
    { urls: ['https://api-widget.soundcloud.com/*', 'https://api-v2.soundcloud.com/*'] }, ['blocking']);
} catch (e) {}

/* ---------- SoundCloud: public pages of the accounts the user saved ----------
   The same service soundcloud.com uses for its own pages. No account is used here and no sound is read:
   SoundCloud's own embedded player does all the playing. */
const SC = 'https://api-v2.soundcloud.com';
let scKey = '', scKeyP = null;
async function scFindKey() {
  const KEY = /["']?client_?id["']?\s*[:=]\s*["']([0-9a-zA-Z]{32})["']/i;
  const text = async (u) => (await fetch(u, { credentials: 'omit' })).text();
  // the site itself (phones get its smaller edition, which writes the key differently), then its embedded player
  for (const page of ['https://soundcloud.com/', 'https://m.soundcloud.com/', 'https://w.soundcloud.com/player/']) {
    try {
      const html = await text(page), own = /"hydratable"\s*:\s*"apiClient"\s*,\s*"data"\s*:\s*\{\s*"id"\s*:\s*"([0-9a-zA-Z]{32})"/.exec(html) || KEY.exec(html);
      if (own) return own[1];
      const files = [...html.matchAll(/<script[^>]+src=["']([^"']+\.js)[^"']*["']/g)].map((m) => new URL(m[1], page)).filter((u) => /(^|\.)(sndcdn|soundcloud)\.com$/.test(u.hostname)).reverse();
      for (const f of files.slice(0, 25)) { try { const m = KEY.exec(await text(f.href)); if (m) return m[1]; } catch (e) {} }
    } catch (e) {}
  }
  throw new Error('nokey');
}
const scGetKey = () => (scKey ? Promise.resolve(scKey) : (scKeyP = scKeyP || scFindKey().then((k) => { scKey = k; scKeyP = null; return k; }, (e) => { scKeyP = null; throw e; })));
/* path: '/users/1/tracks', or a full next-page address SoundCloud gave */
async function sc(path, params) {
  const u = new URL(path, SC);
  if (u.origin !== SC) throw new Error('badlink');
  for (const k in params || {}) if (params[k] !== undefined && params[k] !== '') u.searchParams.set(k, params[k]);
  for (let i = 0; ; i++) {
    const key = await scGetKey();
    u.searchParams.set('client_id', key);
    const r = await fetch(u.href, { credentials: 'omit' });
    if (r.ok) return r.json();
    if ((r.status === 401 || r.status === 403) && !i) { if (scKey === key) scKey = ''; continue; } // the key changes now and then
    throw new Error(r.status === 404 ? 'notfound' : r.status === 429 ? 'busy' : 'http ' + r.status);
  }
}
const scNum = (x) => { if (!/^\d{1,20}$/.test(String(x || ''))) throw new Error('badid'); return String(x); };
const scSec = (x) => (/^s-[\w-]{3,60}$/.test(x || '') ? x : '');
const scArt = (u) => (/^https:\/\/[\w-]+\.sndcdn\.com\/[\w./-]+$/.test(u || '') ? u.replace(/-large(\.\w+)$/, '-t300x300$1') : '');
const scPath = (u) => { try { const x = new URL(u); return /(^|\.)soundcloud\.com$/.test(x.hostname) ? x.pathname : ''; } catch (e) { return ''; } };
/* pv: only a 30-second preview without Go+; no: can't be played here at all */
function scTrack(t) {
  if (!t || !t.id || !t.title) return null;
  const u = t.user || {}, it = { type: 'v', id: 's:' + t.id, title: String(t.title), ms: t.full_duration || t.duration || 0, plays: t.playback_count || 0,
    at: Date.parse(t.display_date || t.created_at) || 0, ch: 's:' + (u.id || t.user_id || ''), by: u.username || '', art: scArt(t.artwork_url) || scArt(u.avatar_url), link: scPath(t.permalink_url) };
  const snip = [t.description, t.genre, t.tag_list].filter(Boolean).join(' · ').replace(/\s+/g, ' ').slice(0, 400);
  if (snip) it.snip = snip;
  const s = scSec(t.secret_token); if (s && t.sharing === 'private') it.sec = s;
  if (t.policy === 'SNIP') it.pv = 1;
  if (t.policy === 'BLOCK' || t.streamable === false) it.no = 1;
  return it;
}
function scSet(p) {
  if (!p || !p.id || !p.title) return null;
  const u = p.user || {}, first = arr(p.tracks).find((t) => t && t.artwork_url), it = { type: 'p', id: 'sl:' + p.id, title: String(p.title), n: p.track_count || 0, ch: 's:' + (u.id || p.user_id || ''), by: u.username || '',
    thumb: scArt(p.artwork_url) || scArt(first && first.artwork_url) || scArt(u.avatar_url), link: scPath(p.permalink_url) };
  const s = scSec(p.secret_token); if (s && p.sharing === 'private') it.sec = s;
  return it;
}
function scUser(u) {
  if (!u || !u.id) throw new Error('notfound');
  return { id: 's:' + u.id, name: u.username || u.permalink || '', img: scArt(u.avatar_url), about: u.description || '', followers: u.followers_count || 0, tracks: u.track_count || 0,
    lists: u.playlist_count || 0, link: scPath(u.permalink_url), banner: https(dig(u, 'visuals.visuals.0.visual_url')) };
}
const scPage = (j, f) => ({ items: arr(j.collection).map(f).filter(Boolean), next: typeof j.next_href === 'string' && j.next_href.startsWith(SC + '/') ? j.next_href : '' });

/* a pasted link: https://soundcloud.com/…, its phone and short forms (on.soundcloud.com), private links with their secret part */
async function scResolve(input) {
  let m = /https?:\/\/(?:[\w-]+\.)*soundcloud\.com\/[^\s<>"]*/i.exec(String(input || ''));
  if (!m) { m = /(?:^|\s)((?:[\w-]+\.)*soundcloud\.com\/[^\s<>"]+)/i.exec(String(input || '')); if (m) m = ['https://' + m[1]]; }
  if (!m) throw new Error('badlink');
  let u = new URL(m[0].replace(/^http:/i, 'https:'));
  if (/^(on|snd)\./i.test(u.hostname) || u.hostname === 'soundcloud.app.goo.gl') {
    // a short link only says where the real one is
    const r = await fetch(u.href, { credentials: 'omit' });
    u = new URL(r.url);
    if (!/(^|\.)soundcloud\.com$/.test(u.hostname) || /^on\./.test(u.hostname)) throw new Error('badlink');
  }
  if (/^(w|player)\./i.test(u.hostname) && u.searchParams.get('url')) {
    const inner = new URL(u.searchParams.get('url')), id = /^\/(tracks|playlists|users)\/(?:soundcloud(?:%3A|:)\w+(?:%3A|:))?(\d+)$/i.exec(inner.pathname);
    if (/^api(-v2)?\.soundcloud\.com$/.test(inner.hostname) && id) {
      const j = await sc('/' + id[1].toLowerCase() + '/' + id[2], { secret_token: scSec(inner.searchParams.get('secret_token')) });
      return scKind(j, id[1] === 'users' ? 'user' : '');
    }
    u = inner;
  }
  if (!/^((www|m)\.)?soundcloud\.com$/i.test(u.hostname)) throw new Error('badlink');
  const parts = u.pathname.split('/').filter(Boolean);
  // SoundCloud's own pages (search, charts, feed …) and an account's likes, reposts and followers stay shut
  if (!parts.length || /^(discover|search|charts|stream|you|upload|settings|messages|notifications|pages|feed|library|people|tags|terms-of-use|signin|login|logout|connect|jobs|imprint|popular|mobile|go|artists|creators|getstarted|stations|for-artists)$/i.test(parts[0])) throw new Error('badlink');
  const tab = parts.length === 2 && /^(tracks|popular-tracks|albums|sets|reposts|likes|followers|following|comments|spotlight|toptracks)$/i.test(parts[1]);
  const path = tab ? '/' + parts[0] : '/' + parts.join('/');
  const j = await sc('/resolve', { url: 'https://soundcloud.com' + path });
  const out = scKind(j, '');
  const at = /(?:^#|&)t=([\dhms:%A]+)/i.exec(u.hash) || [];
  if (out.kind === 'track' && at[1]) out.t = decodeURIComponent(at[1]);
  const s = parts.map(scSec).find(Boolean);
  if (s && out.item && !out.item.sec) out.item.sec = s;
  return out;
}
function scKind(j, k) {
  const kind = k || j.kind;
  if (kind === 'track') return { kind: 'track', item: scTrack(j) };
  if (kind === 'playlist' || kind === 'system-playlist') { const item = scSet(j); if (!item || !/^sl:\d+$/.test(item.id)) throw new Error('badlink'); return { kind: 'list', item }; }
  if (kind === 'user') return { kind: 'user', item: scUser(j) };
  throw new Error('badlink');
}
const SC_TABS = { videos: 'tracks', popular: 'toptracks', playlists: 'playlists_without_albums', albums: 'albums' };
async function scTab(a) {
  const list = a.tab === 'playlists' || a.tab === 'albums';
  if (a.next) return scPage(await sc(String(a.next)), list ? scSet : scTrack);
  if (!SC_TABS[a.tab]) throw new Error('badid');
  return scPage(await sc('/users/' + scNum(a.id) + '/' + SC_TABS[a.tab], { limit: Math.min(200, +a.limit || 50), linked_partitioning: 1 }), list ? scSet : scTrack);
}
/* a whole playlist in its own order: SoundCloud sends the first few tracks in full and only the numbers of the rest */
async function scList(a) {
  const id = scNum(a.id), sec = scSec(a.sec), p = await sc('/playlists/' + id, { representation: 'full', secret_token: sec });
  const all = arr(p.tracks), got = new Map(), miss = [];
  all.forEach((t) => { const x = scTrack(t); if (x) got.set(t.id, x); else if (t && t.id) miss.push(t.id); });
  const parts = []; for (let i = 0; i < miss.length; i += 50) parts.push(miss.slice(i, i + 50));
  let k = 0;
  const worker = async () => { while (k < parts.length) { const b = parts[k++]; arr(await sc('/tracks', { ids: b.join(','), playlistId: sec ? id : '', playlistSecretToken: sec })).forEach((t) => { const x = scTrack(t); if (x) got.set(t.id, x); }); } };
  await Promise.all([worker(), worker(), worker()]);
  return Object.assign(scSet(p) || {}, { items: all.map((t) => t && got.get(t.id)).filter(Boolean) });
}
async function scTracks(ids) {
  const a = arr(ids).slice(0, 50).map((x) => scNum(String(x).replace(/^s:/, '')));
  return a.length ? arr(await sc('/tracks', { ids: a.join(',') })).map(scTrack).filter(Boolean) : [];
}
async function scInfo(a) {
  const t = await sc('/tracks/' + scNum(a.id), { secret_token: scSec(a.sec) }), it = scTrack(t);
  if (!it) throw new Error('notfound');
  return Object.assign(it, { about: t.description || '', likes: t.likes_count || 0, user: scUser(t.user) });
}

async function handle({ op, args }, page) {
  if (op === 'localList' || op === 'localStatus' || op === 'localPlay' || op === 'thumb' || op === 'dlStart' || op === 'dlStatus' || op === 'dlCancel' || op === 'dlOptions' || op === 'dlDone' || op === 'dlAck'
    || op === 'mode' || op === 'stateGet' || op === 'stateSave' || op === 'scNow' || op === 'scWait') {
    // handled by the app itself (phone files and the built-in player)
    if ((op === 'mode' || op === 'stateGet' || op === 'stateSave' || op === 'scNow' || op === 'scWait') && !page) throw new Error('denied');
    const r = await browser.runtime.sendNativeMessage('calm', { op, args: args || {}, page });
    if (typeof r === 'string' && (op === 'localList' || op === 'localStatus' || op === 'dlStatus' || op === 'dlOptions' || op === 'dlDone' || op === 'stateGet' || op === 'stateSave')) return JSON.parse(r);
    return r;
  }

  if (op === 'resolveChannel') {
    const url = channelUrl(args.input);
    if (!url) throw new Error('badlink');
    const html = await getText(url);
    const id = (html.match(/<meta itemprop="identifier" content="(UC[\w-]{22})"/) ||
      html.match(/"externalId":"(UC[\w-]{22})"/) ||
      html.match(/<link rel="canonical" href="https:\/\/www\.youtube\.com\/channel\/(UC[\w-]{22})"/) ||
      html.match(/"channelId":"(UC[\w-]{22})"/) || [])[1];
    if (!id) throw new Error('notfound');
    const name = decode((html.match(/<meta property="og:title" content="([^"]*)"/) || [])[1]);
    const img = decode((html.match(/<meta property="og:image" content="([^"]*)"/) || [])[1]);
    return { id, name, img };
  }

  if (op === 'channelPlaylists' || op === 'channelCourses') {
    // the channel's «قوائم التشغيل» or «الدورات التدريبية» tab (courses are playlists too)
    if (!/^UC[\w-]{22}$/.test(args.id || '')) throw new Error('badid');
    const tab = op === 'channelCourses' ? '/courses' : '/playlists';
    let html;
    try { html = await getText('https://www.youtube.com/channel/' + args.id + tab); }
    catch (e) { if (op === 'channelCourses') return []; throw e; }
    const data = initialData(html);
    const tabs = data.contents && (data.contents.singleColumnBrowseResultsRenderer || data.contents.twoColumnBrowseResultsRenderer);
    const sel = tabs && Array.isArray(tabs.tabs) && tabs.tabs.find((t) => t && t.tabRenderer && t.tabRenderer.selected);
    const selUrl = sel && sel.tabRenderer && sel.tabRenderer.endpoint && sel.tabRenderer.endpoint.commandMetadata && sel.tabRenderer.endpoint.commandMetadata.webCommandMetadata && sel.tabRenderer.endpoint.commandMetadata.webCommandMetadata.url;
    if (selUrl && !new RegExp(tab + '(?:[?#]|$)').test(selUrl)) return [];
    const root = (sel && sel.tabRenderer && sel.tabRenderer.content) || data;
    const out = [], seen = new Set();
    const add = (id, title, thumb, count) => {
      if (id && /^[\w-]{10,}$/.test(id) && !seen.has(id)) { seen.add(id); out.push({ id, title: title || '', thumb: thumb || '', count: count || '' }); }
    };
    (function walk(o, d) {
      if (!o || typeof o !== 'object' || d > 40) return;
      if (Array.isArray(o)) { o.forEach((x) => walk(x, d + 1)); return; }
      const l = o.lockupViewModel;
      if (l && /PLAYLIST|PODCAST|COURSE/.test(l.contentType || '')) {
        const md = l.metadata && l.metadata.lockupMetadataViewModel;
        add(l.contentId, text(md && md.title), firstImage(l.contentImage), countText(l.contentImage));
      } else if (typeof o.playlistId === 'string' && (o.title || o.shortBylineText) && !o.videoId) {
        const n = text(o.videoCountText) || text(o.videoCountShortText) || (o.videoCount ? o.videoCount + ' فيديو' : '');
        add(o.playlistId, text(o.title), firstImage(o.thumbnail || o.thumbnails || o.thumbnailRenderer), n);
      }
      for (const k in o) walk(o[k], d + 1);
    })(root, 0);
    return out;
  }

  // what this version of the app can do: the page asks first, and keeps to the older requests when this one is missing
  if (op === 'caps') return { yt: 2, sc: 1 };
  if (op === 'scResolve') return scResolve(args.input);
  if (op === 'scUser') return scUser(await sc('/users/' + scNum(args.id)));
  if (op === 'scTab') return scTab(args);
  if (op === 'scList') return scList(args);
  if (op === 'scTracks') return scTracks(args.ids);
  if (op === 'scInfo') return scInfo(args);
  if (op === 'channelInfo') return channelInfo(args.id);
  if (op === 'channelTab') return channelTab(args);
  if (op === 'playlist') return playlist(args);
  if (op === 'videoInfo') return videoInfo(args.id);
  if (op === 'comments') return comments(args.next);
  if (op === 'latest') {
    const ids = arr(args.ids).slice(0, 60), out = [], bad = [];
    let k = 0;
    const worker = async () => { while (k < ids.length) { const id = ids[k++]; try { out.push(...await latest(id)); } catch (e) { bad.push(id); } } };
    await Promise.all([worker(), worker(), worker(), worker(), worker()]);
    return { items: out, bad };
  }

  if (op === 'isShorts') {
    // youtube.com/shorts/ID answers directly for a Short, and redirects to /watch for a normal video
    const ids = (Array.isArray(args.ids) ? args.ids : []).filter((x) => /^[\w-]{11}$/.test(x)).slice(0, 50);
    const found = [];
    let k = 0;
    const worker = async () => {
      while (k < ids.length) {
        const id = ids[k++];
        try {
          const r = await fetch('https://www.youtube.com/shorts/' + id, { method: 'HEAD', redirect: 'manual' });
          if (r.status === 200 && r.type !== 'opaqueredirect') found.push(id);
        } catch (e) {}
      }
    };
    await Promise.all([worker(), worker(), worker(), worker(), worker(), worker()]);
    return found;
  }

  throw new Error('unknown');
}
