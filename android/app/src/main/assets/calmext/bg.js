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

async function handle({ op, args }, page) {
  if (op === 'localList' || op === 'localStatus' || op === 'localPlay' || op === 'thumb' || op === 'dlStart' || op === 'dlStatus' || op === 'dlCancel' || op === 'dlOptions' || op === 'dlDone' || op === 'dlAck'
    || op === 'mode' || op === 'stateGet' || op === 'stateSave') {
    // handled by the app itself (phone files and the built-in player)
    if ((op === 'mode' || op === 'stateGet' || op === 'stateSave') && !page) throw new Error('denied');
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
