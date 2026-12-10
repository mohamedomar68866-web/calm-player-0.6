package io.github.calmplayer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException;
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException;
import org.schabi.newpipe.extractor.exceptions.PaidContentException;
import org.schabi.newpipe.extractor.exceptions.PrivateContentException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Downloads public YouTube videos (audio or video) to the phone with NewPipe Extractor,
 * so they show up in «ملفاتي». No account is used, so members-only / paid videos can't be downloaded.
 */
public class Dl {
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";
    static final long CHUNK = 4L * 1024 * 1024;

    static class Job {
        volatile String state = "run", err = "", mediaId = "", title = "";
        volatile long got, total;
        volatile boolean cancel, refreshed;
        volatile String id = "", vid = "", kind = "";
        volatile Opt opt; // replaced once with fresh links if YouTube's expire mid-download
    }

    static final Map<String, Job> jobs = new ConcurrentHashMap<>();
    static boolean ready;

    /** HTTP for the extractor itself (page and API requests). */
    static class Net extends Downloader {
        @Override
        public Response execute(Request r) throws IOException, ReCaptchaException {
            HttpURLConnection c = (HttpURLConnection) new URL(r.url()).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setRequestMethod(r.httpMethod());
            c.setRequestProperty("User-Agent", UA);
            for (Map.Entry<String, List<String>> h : r.headers().entrySet())
                for (String v : h.getValue()) c.addRequestProperty(h.getKey(), v);
            byte[] body = r.dataToSend();
            if (body != null) {
                c.setDoOutput(true);
                try (OutputStream o = c.getOutputStream()) { o.write(body); }
            }
            int code = c.getResponseCode();
            if (code == 429) throw new ReCaptchaException("reCaptcha", r.url());
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = "";
            if (in != null) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                in.close();
                text = b.toString("UTF-8");
            }
            String last = c.getURL().toString(), msg = c.getResponseMessage();
            Map<String, List<String>> headers = new java.util.HashMap<>();
            for (Map.Entry<String, List<String>> h : c.getHeaderFields().entrySet())
                if (h.getKey() != null) headers.put(h.getKey(), h.getValue()); // the status line has no name
            c.disconnect();
            return new Response(code, msg, headers, text, last);
        }
    }

    static synchronized void init() {
        if (!ready) { NewPipe.init(new Net()); ready = true; }
    }

    /** One download choice shown to the user: a quality with its size. */
    static class Opt {
        String key, kind, label, url, audioUrl, mime, ext;
        long size;
        int rank;
    }

    static final Map<String, List<Opt>> optCache = new ConcurrentHashMap<>();
    static final Map<String, String> nameCache = new ConcurrentHashMap<>();
    static final Map<String, Long> optTime = new ConcurrentHashMap<>(); // YouTube links expire after a few hours

    /** All qualities for a video, with sizes (JSON text for the page). Blocks on the network: call off the UI thread. */
    static String options(String videoId) throws Exception {
        List<Opt> list = listOptions(videoId);
        org.json.JSONArray arr = new org.json.JSONArray();
        for (Opt o : list) {
            JSONObject x = new JSONObject();
            x.put("key", o.key); x.put("kind", o.kind); x.put("label", o.label); x.put("size", o.size);
            arr.put(x);
        }
        JSONObject out = new JSONObject();
        out.put("title", nameCache.containsKey(videoId) ? nameCache.get(videoId) : "");
        out.put("opts", arr);
        return out.toString();
    }

    static List<Opt> listOptions(String videoId) throws Exception {
        if (videoId == null || !videoId.matches("[\\w-]{11}")) throw new Fail("link");
        List<Opt> cached = optCache.get(videoId);
        Long at = optTime.get(videoId);
        if (cached != null && at != null && System.currentTimeMillis() - at < 60 * 60 * 1000) return cached;
        init();
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=" + videoId);
        if (info.getStreamType() == StreamType.LIVE_STREAM || info.getStreamType() == StreamType.AUDIO_LIVE_STREAM)
            throw new Fail("live");
        nameCache.put(videoId, info.getName());
        long dur = info.getDuration();
        List<Opt> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();

        // sound only
        for (AudioStream s : info.getAudioStreams()) {
            if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl()) continue;
            String t = String.valueOf(s.getAudioTrackType());
            if (t.equals("DUBBED") || t.equals("DESCRIPTIVE")) continue;
            boolean m4a = s.getFormat() == MediaFormat.M4A;
            int kbps = Math.max(1, s.getAverageBitrate());
            String label = kbps + " kbps " + (m4a ? "M4A" : "WEBM");
            if (!seen.add("a" + label)) continue;
            Opt o = new Opt();
            o.kind = "audio"; o.label = label; o.url = s.getContent();
            o.mime = m4a ? "audio/mp4" : "audio/webm"; o.ext = m4a ? ".m4a" : ".webm";
            o.size = size(s, dur, kbps * 1000L);
            o.rank = kbps + (m4a ? 1 : 0);
            out.add(o);
        }

        // picture + sound: ready-made files, then H.264 picture joined with the best M4A sound
        AudioStream snd = bestM4a(info);
        long sndSize = snd == null ? 0 : size(snd, dur, Math.max(1, snd.getAverageBitrate()) * 1000L);
        for (VideoStream s : info.getVideoStreams()) {
            if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl() || s.getFormat() != MediaFormat.MPEG_4) continue;
            String label = s.getResolution();
            if (!seen.add("v" + label)) continue;
            Opt o = new Opt();
            o.kind = "video"; o.label = label; o.url = s.getContent(); o.mime = "video/mp4"; o.ext = ".mp4";
            o.size = size(s, dur, s.getBitrate());
            o.rank = height(s) * 10;
            out.add(o);
        }
        if (snd != null) {
            for (VideoStream s : info.getVideoOnlyStreams()) {
                if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl() || s.getFormat() != MediaFormat.MPEG_4) continue;
                if (!String.valueOf(s.getCodec()).toLowerCase().startsWith("avc")) continue; // the phone's muxer needs H.264
                String label = s.getResolution();
                if (!seen.add("v" + label)) continue;
                Opt o = new Opt();
                o.kind = "video"; o.label = label; o.url = s.getContent(); o.audioUrl = snd.getContent();
                o.mime = "video/mp4"; o.ext = ".mp4";
                o.size = size(s, dur, s.getBitrate()) + sndSize;
                o.rank = height(s) * 10 + 1;
                out.add(o);
            }
        }
        out.sort((x, y) -> x.kind.equals(y.kind) ? Integer.compare(x.rank, y.rank) : x.kind.compareTo(y.kind));
        for (int i = 0; i < out.size(); i++) out.get(i).key = videoId + ":" + i;
        if (out.isEmpty()) throw new Fail("nostream");
        optCache.put(videoId, out);
        optTime.put(videoId, System.currentTimeMillis());
        return out;
    }

    /** File size: from YouTube's own data, else ask the server, else estimate from bitrate x length. */
    static long size(org.schabi.newpipe.extractor.stream.Stream s, long durSec, long bitsPerSec) {
        try {
            org.schabi.newpipe.extractor.services.youtube.ItagItem it = s.getItagItem();
            if (it != null && it.getContentLength() > 0) return it.getContentLength();
        } catch (Throwable ignored) {}
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(s.getContent()).openConnection();
            c.setRequestMethod("HEAD");
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", UA);
            long n = c.getContentLengthLong();
            c.disconnect();
            if (n > 0) return n;
        } catch (Throwable ignored) {}
        return bitsPerSec > 0 && durSec > 0 ? bitsPerSec * durSec / 8 : 0;
    }

    /** key = one of the choices from options(); kind alone ("audio"/"video") picks a sensible default. */
    static String start(Context ctx, String videoId, String key, String kind, String title) {
        String job = UUID.randomUUID().toString().substring(0, 12);
        Job j = new Job();
        j.id = job;
        j.vid = videoId == null ? "" : videoId;
        j.title = title == null ? "" : title;
        jobs.put(job, j);
        Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                List<Opt> list = listOptions(videoId);
                Opt pick = null;
                for (Opt o : list) if (o.key.equals(key)) pick = o;
                if (pick == null) { // default: best sound, or video up to 720p
                    for (Opt o : list) {
                        if (!o.kind.equals("audio".equals(kind) ? "audio" : "video")) continue;
                        if (o.kind.equals("video") && o.rank > 7201) continue;
                        if (pick == null || o.rank > pick.rank) pick = o;
                    }
                }
                if (pick == null) throw new Fail("nostream");
                if (j.title.isEmpty() && nameCache.containsKey(videoId)) j.title = nameCache.get(videoId);
                j.opt = pick;
                j.kind = pick.kind;
                run(app, j);
            } catch (Throwable e) {
                j.err = reason(e);
                j.state = "err";
                android.util.Log.w("CalmDl", "download failed", e);
            }
        }, "calm-dl").start();
        DownloadService.kick(app); // keeps the app alive (and shows progress) while the screen is off
        return job;
    }

    static JSONObject status(String job) throws Exception {
        Job j = jobs.get(job);
        JSONObject o = new JSONObject();
        if (j == null) { o.put("state", "err"); o.put("err", "nojob"); return o; }
        o.put("state", j.state);
        o.put("err", j.err);
        o.put("got", j.got);
        o.put("total", j.total);
        o.put("id", j.mediaId);
        o.put("title", j.title);
        return o;
    }

    static void cancel(String job) { Job j = jobs.get(job); if (j != null) j.cancel = true; }

    static void run(Context ctx, Job j) {
        Uri item = null;
        File legacy = null, tmpV = null, tmpA = null;
        try {
            Opt opt = j.opt;
            boolean audio = opt.kind.equals("audio"), joined = opt.audioUrl != null;
            String mime = opt.mime, ext = opt.ext;
            checkSpace(ctx, opt.size, joined);
            ContentResolver cr = ctx.getContentResolver();
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe(j.title) + ext);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, (audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES) + "/Calm Player");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri coll = audio ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                item = cr.insert(coll, v);
                if (item == null) throw new Fail("save");
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES), "Calm Player");
                dir.mkdirs();
                legacy = unique(dir, safe(j.title), ext);
            }
            if (!joined) {
                try (OutputStream o = item != null ? cr.openOutputStream(item) : new FileOutputStream(legacy)) {
                    if (o == null) throw new Fail("save");
                    fetch(j, false, o, 0, 0);
                }
            } else {
                File tmp = new File(ctx.getCacheDir(), "dl");
                tmp.mkdirs();
                tmpV = new File(tmp, "v-" + System.nanoTime() + ".mp4");
                tmpA = new File(tmp, "a-" + System.nanoTime() + ".m4a");
                long vLen;
                try (OutputStream o = new FileOutputStream(tmpV)) { vLen = fetch(j, false, o, 0, 0); }
                try (OutputStream o = new FileOutputStream(tmpA)) { fetch(j, true, o, vLen, vLen); }
                if (j.cancel) throw new Fail("cancel");
                j.state = "run"; // joining picture and sound
                if (item != null) {
                    try (android.os.ParcelFileDescriptor fd = cr.openFileDescriptor(item, "rw")) {
                        if (fd == null) throw new Fail("save");
                        mux(tmpV, tmpA, fd.getFileDescriptor());
                    }
                } else {
                    try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(legacy, "rw")) { mux(tmpV, tmpA, raf.getFD()); }
                }
            }

            String prefix = audio ? "a" : "v";
            if (item != null) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(item, done, null, null);
                j.mediaId = prefix + ContentUris.parseId(item);
            } else {
                final File f = legacy;
                final Object lock = new Object();
                final Uri[] res = new Uri[1];
                MediaScannerConnection.scanFile(ctx, new String[]{f.getAbsolutePath()}, new String[]{mime},
                        (p, u) -> { synchronized (lock) { res[0] = u; lock.notifyAll(); } });
                synchronized (lock) { if (res[0] == null) lock.wait(15000); }
                if (res[0] != null) j.mediaId = prefix + ContentUris.parseId(res[0]);
            }
            remember(ctx, j);
            j.state = "done";
            DownloadService.done(ctx, j.id, j.title);
        } catch (Throwable e) {
            // leave nothing half-written behind: the pending library row, or the partial file on Android 8–9
            if (item != null) try { ctx.getContentResolver().delete(item, null, null); } catch (Exception ignored) {}
            if (legacy != null) legacy.delete();
            j.err = reason(e);
            j.state = "err";
            android.util.Log.w("CalmDl", "download failed", e);
        } finally {
            if (tmpV != null) tmpV.delete();
            if (tmpA != null) tmpA.delete();
        }
    }

    /** Fail("space") early when the phone clearly can't hold the file (joined videos need room for the parts too). */
    static void checkSpace(Context ctx, long size, boolean joined) throws Fail {
        if (size <= 0) return;
        long need = (long) (size * (joined ? 2.2 : 1.1)), free;
        try { free = new android.os.StatFs(ctx.getCacheDir().getPath()).getAvailableBytes(); } catch (Exception e) { return; }
        if (free < need) throw new Fail("space");
    }

    /** "name.mp4", else "name (2).mp4", "name (3).mp4" ... (Android 8–9 writes straight into the public folder). */
    static File unique(File dir, String base, String ext) {
        File f = new File(dir, base + ext);
        for (int i = 2; f.exists() && i < 1000; i++) f = new File(dir, base + " (" + i + ")" + ext);
        return f;
    }

    /**
     * Download the job's picture (or sound, for joined videos) into o in 4 MB pieces (YouTube slows one long request
     * to playback speed). A dropped connection resumes from where it stopped, up to 4 tries (1, 2, 4, 8 s apart);
     * an expired link (403) is renewed once per job. Returns the size.
     */
    static long fetch(Job j, boolean sound, OutputStream o, long base, long totalBase) throws Exception {
        long pos = 0, total = -1;
        int tries = 0;
        byte[] buf = new byte[65536];
        while (total < 0 || pos < total) {
            if (j.cancel) throw new Fail("cancel");
            Opt opt = j.opt;
            String url = sound ? opt.audioUrl : opt.url;
            long before = pos;
            int code = 0;
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Range", "bytes=" + pos + "-" + (pos + CHUNK - 1));
                code = c.getResponseCode();
                if (code != 403) {
                    if (code != 206 && code != 200) throw new Fail("http" + code);
                    if (code == 200 && pos > 0) throw new Fail("net"); // the server ignored the range: can't resume
                    long t = rangeTotal(c.getHeaderField("Content-Range"));
                    if (total < 0) {
                        total = t >= 0 ? t : c.getContentLengthLong();
                        j.total = totalBase + total;
                    } else if (t >= 0 && t != total) throw new Fail("expired"); // the renewed link is a different file
                    try (InputStream in = c.getInputStream()) {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (j.cancel) throw new Fail("cancel");
                            write(o, buf, n);
                            pos += n;
                            j.got = base + pos;
                        }
                    }
                }
            } catch (IOException e) {
                if (j.cancel) throw new Fail("cancel");
                if (pos > before) tries = 0;
                if (tries >= 4) throw e;
                sleep(j, 1000L << tries);
                tries++;
                continue;
            } finally {
                if (c != null) c.disconnect();
            }
            if (code == 403) {
                if (j.refreshed) throw new Fail("expired");
                j.refreshed = true;
                refresh(j);
                continue;
            }
            tries = 0;
            if (code == 200 || pos == before) break;
        }
        return pos;
    }

    /** Fresh links for the same choice (same kind and quality), after YouTube's expired. */
    static void refresh(Job j) throws Exception {
        Opt old = j.opt;
        optCache.remove(j.vid);
        optTime.remove(j.vid);
        Opt fresh = null;
        for (Opt x : listOptions(j.vid))
            if (x.kind.equals(old.kind) && x.label.equals(old.label) && (x.audioUrl == null) == (old.audioUrl == null)) fresh = x;
        if (fresh == null) throw new Fail("expired");
        j.opt = fresh;
    }

    /** "bytes 0-99/1234" -> 1234; -1 when missing or unknown. */
    static long rangeTotal(String cr) {
        if (cr == null || !cr.contains("/")) return -1;
        try { return Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); } catch (NumberFormatException e) { return -1; }
    }

    /** Disk errors are not network errors: never retried, and reported as "space" or "save". */
    static void write(OutputStream o, byte[] b, int n) throws Fail {
        try { o.write(b, 0, n); } catch (IOException e) {
            Fail f = new Fail(noSpace(e) ? "space" : "save");
            f.initCause(e);
            throw f;
        }
    }

    /** Wait between retries, giving up at once if the user cancels. */
    static void sleep(Job j, long ms) throws Fail {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (j.cancel) throw new Fail("cancel");
            try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Fail("cancel"); }
        }
        if (j.cancel) throw new Fail("cancel");
    }

    static boolean noSpace(Throwable e) {
        for (int i = 0; e != null && i < 5; i++, e = e.getCause()) {
            String m = String.valueOf(e.getMessage());
            if (m.contains("ENOSPC") || m.contains("No space")) return true;
        }
        return false;
    }

    static final Object doneLock = new Object();

    /** Finished downloads are kept until the page acknowledges them, so they show up even if it was closed. */
    static void remember(Context ctx, Job j) {
        synchronized (doneLock) {
            try {
                SharedPreferences p = ctx.getSharedPreferences("downloads", Context.MODE_PRIVATE);
                JSONArray arr = new JSONArray(p.getString("done", "[]"));
                JSONObject x = new JSONObject();
                x.put("job", j.id);
                x.put("id", j.mediaId);
                x.put("title", j.title);
                x.put("kind", j.kind);
                x.put("size", j.total > 0 ? j.total : j.opt.size);
                x.put("vid", j.vid);
                x.put("at", System.currentTimeMillis());
                arr.put(x);
                JSONArray keep = new JSONArray(); // never grow without bound if the page never acknowledges
                for (int i = Math.max(0, arr.length() - 200); i < arr.length(); i++) keep.put(arr.get(i));
                p.edit().putString("done", keep.toString()).commit();
            } catch (Exception e) {
                android.util.Log.w("CalmDl", "could not save finished download", e);
            }
        }
    }

    /** JSON text: [{job,id,title,kind,size,vid,at}, ...] */
    static String doneList(Context ctx) {
        synchronized (doneLock) {
            try {
                return new JSONArray(ctx.getSharedPreferences("downloads", Context.MODE_PRIVATE).getString("done", "[]")).toString();
            } catch (Exception e) {
                return "[]";
            }
        }
    }

    /** Forget the given finished jobs (the page has shown them). */
    static void ack(Context ctx, JSONArray ids) {
        if (ids == null || ids.length() == 0) return;
        java.util.Set<String> drop = new java.util.HashSet<>();
        for (int i = 0; i < ids.length(); i++) drop.add(ids.optString(i));
        synchronized (doneLock) {
            try {
                SharedPreferences p = ctx.getSharedPreferences("downloads", Context.MODE_PRIVATE);
                JSONArray arr = new JSONArray(p.getString("done", "[]")), keep = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject x = arr.optJSONObject(i);
                    if (x != null && !drop.contains(x.optString("job"))) keep.put(x);
                }
                p.edit().putString("done", keep.toString()).commit();
            } catch (Exception e) {
                android.util.Log.w("CalmDl", "could not update finished downloads", e);
            }
        }
    }

    /** Delete leftover picture/sound parts (older than an hour) from downloads the system killed. */
    static void cleanTemp(Context ctx) {
        for (Job j : jobs.values()) if ("run".equals(j.state)) return; // a running download may still need its parts
        File[] old = new File(ctx.getCacheDir(), "dl").listFiles();
        if (old == null) return;
        long cutoff = System.currentTimeMillis() - 60L * 60 * 1000;
        for (File f : old) if (f.isFile() && f.lastModified() < cutoff) f.delete();
    }

    static AudioStream bestAudio(StreamInfo info) {
        AudioStream best = null;
        for (AudioStream s : info.getAudioStreams()) {
            if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl()) continue;
            if (best == null || score(s) > score(best)) best = s;
        }
        return best;
    }

    static AudioStream bestM4a(StreamInfo info) {
        AudioStream best = null;
        for (AudioStream s : info.getAudioStreams()) {
            if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl() || s.getFormat() != MediaFormat.M4A) continue;
            if (best == null || score(s) > score(best)) best = s;
        }
        return best;
    }

    /** Join a picture-only MP4 and a sound-only M4A into one MP4 with Android's own muxer (no re-encoding). */
    static void mux(File video, File sound, java.io.FileDescriptor out) throws Exception {
        android.media.MediaMuxer m = new android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        android.media.MediaExtractor ve = new android.media.MediaExtractor(), ae = new android.media.MediaExtractor();
        try {
            ve.setDataSource(video.getPath());
            ae.setDataSource(sound.getPath());
            int vt = track(ve, "video/"), at = track(ae, "audio/");
            if (vt < 0 || at < 0) throw new Fail("mux");
            ve.selectTrack(vt);
            ae.selectTrack(at);
            int vo = m.addTrack(ve.getTrackFormat(vt)), ao = m.addTrack(ae.getTrackFormat(at));
            m.start();
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(4 * 1024 * 1024);
            android.media.MediaCodec.BufferInfo bi = new android.media.MediaCodec.BufferInfo();
            copy(ve, m, vo, buf, bi);
            copy(ae, m, ao, buf, bi);
            m.stop();
        } finally {
            try { m.release(); } catch (Exception ignored) {}
            ve.release();
            ae.release();
        }
    }

    static int track(android.media.MediaExtractor e, String kind) {
        for (int i = 0; i < e.getTrackCount(); i++) {
            String t = e.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME);
            if (t != null && t.startsWith(kind)) return i;
        }
        return -1;
    }

    static void copy(android.media.MediaExtractor e, android.media.MediaMuxer m, int idx, java.nio.ByteBuffer buf, android.media.MediaCodec.BufferInfo bi) {
        while (true) {
            bi.offset = 0;
            bi.size = e.readSampleData(buf, 0);
            if (bi.size < 0) break;
            bi.presentationTimeUs = e.getSampleTime();
            bi.flags = (e.getSampleFlags() & android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            m.writeSampleData(idx, buf, bi);
            e.advance();
        }
    }

    static int score(AudioStream s) {
        int b = s.getAverageBitrate();
        if (s.getFormat() == MediaFormat.M4A) b += 1000; // m4a plays everywhere
        String t = String.valueOf(s.getAudioTrackType());
        if (t.equals("DUBBED") || t.equals("DESCRIPTIVE")) b -= 100000; // keep the original language
        return b;
    }

    static int height(VideoStream s) {
        try { return Integer.parseInt(s.getResolution().replaceAll("[^0-9].*$", "")); } catch (Exception e) { return 0; }
    }

    static String safe(String t) {
        String s = (t == null ? "" : t).replaceAll("[\\\\/:*?\"<>|\\n\\r\\t]", " ").trim();
        if (s.length() > 90) s = s.substring(0, 90).trim();
        return s.isEmpty() ? "calm-player" : s;
    }

    static String reason(Throwable e) {
        if (e instanceof Fail) return e.getMessage();
        if (e instanceof PaidContentException) return "members";
        if (e instanceof PrivateContentException) return "private";
        if (e instanceof AgeRestrictedContentException) return "age";
        if (e instanceof ReCaptchaException) return "blocked";
        if (e instanceof ContentNotAvailableException) {
            String m = String.valueOf(e.getMessage()).toLowerCase();
            if (m.contains("member") || m.contains("paid") || m.contains("premium")) return "members";
            return "unavailable";
        }
        if (noSpace(e)) return "space";
        if (e instanceof IOException) return "net";
        return "fail";
    }

    static class Fail extends Exception { Fail(String m) { super(m); } }
}
