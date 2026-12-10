package io.github.calmplayer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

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
        volatile boolean cancel;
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

    static String start(Context ctx, String videoId, boolean audio, String title) {
        String job = UUID.randomUUID().toString().substring(0, 12);
        Job j = new Job();
        j.title = title == null ? "" : title;
        jobs.put(job, j);
        Context app = ctx.getApplicationContext();
        new Thread(() -> run(app, j, videoId, audio), "calm-dl").start();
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

    static void run(Context ctx, Job j, String videoId, boolean audio) {
        Uri item = null;
        try {
            if (videoId == null || !videoId.matches("[\\w-]{11}")) throw new Fail("link");
            init();
            StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=" + videoId);
            if (info.getStreamType() == StreamType.LIVE_STREAM || info.getStreamType() == StreamType.AUDIO_LIVE_STREAM)
                throw new Fail("live");
            if (j.title.isEmpty()) j.title = info.getName();

            String url = null, audioUrl = null, mime, ext;
            if (audio) {
                AudioStream best = bestAudio(info);
                if (best == null) throw new Fail("nostream");
                url = best.getContent();
                boolean m4a = best.getFormat() == MediaFormat.M4A;
                mime = m4a ? "audio/mp4" : "audio/webm";
                ext = m4a ? ".m4a" : ".webm";
            } else {
                mime = "video/mp4";
                ext = ".mp4";
                VideoStream best = null;
                for (VideoStream s : info.getVideoStreams()) { // picture + sound already in one file (rare now)
                    if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl() || s.getFormat() != MediaFormat.MPEG_4) continue;
                    if (best == null || height(s) > height(best)) best = s;
                }
                VideoStream pic = null;
                for (VideoStream s : info.getVideoOnlyStreams()) { // picture only: H.264 in MP4, up to 720p
                    if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl() || s.getFormat() != MediaFormat.MPEG_4) continue;
                    String codec = String.valueOf(s.getCodec()).toLowerCase();
                    if (!codec.startsWith("avc")) continue;
                    if (height(s) > 720) continue;
                    if (pic == null || height(s) > height(pic)) pic = s;
                }
                AudioStream snd = bestM4a(info);
                if (pic != null && snd != null && (best == null || height(pic) > height(best))) {
                    url = pic.getContent();
                    audioUrl = snd.getContent();
                } else if (best != null) {
                    url = best.getContent();
                } else throw new Fail("nostream");
            }

            String name = safe(j.title) + ext;
            ContentResolver cr = ctx.getContentResolver();
            File tmpV = null, tmpA = null;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, (audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES) + "/Calm Player");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri coll = audio ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                item = cr.insert(coll, v);
                if (item == null) throw new Fail("save");
            }
            File legacy = null;
            if (item == null) {
                File dir = new File(Environment.getExternalStoragePublicDirectory(audio ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES), "Calm Player");
                dir.mkdirs();
                legacy = new File(dir, name);
            }
            try {
                if (audioUrl == null) {
                    try (OutputStream o = item != null ? cr.openOutputStream(item) : new FileOutputStream(legacy)) {
                        if (o == null) throw new Fail("save");
                        fetch(url, o, j, 0, 0);
                    }
                } else {
                    File tmp = new File(ctx.getCacheDir(), "dl");
                    tmp.mkdirs();
                    tmpV = new File(tmp, "v-" + System.nanoTime() + ".mp4");
                    tmpA = new File(tmp, "a-" + System.nanoTime() + ".m4a");
                    long vLen;
                    try (OutputStream o = new FileOutputStream(tmpV)) { vLen = fetch(url, o, j, 0, 0); }
                    try (OutputStream o = new FileOutputStream(tmpA)) { fetch(audioUrl, o, j, vLen, vLen); }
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
            } finally {
                if (tmpV != null) tmpV.delete();
                if (tmpA != null) tmpA.delete();
            }

            String prefix = audio ? "a" : "v";
            if (Build.VERSION.SDK_INT >= 29) {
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
            j.state = "done";
        } catch (Throwable e) {
            if (item != null) try { ctx.getContentResolver().delete(item, null, null); } catch (Exception ignored) {}
            j.err = reason(e);
            j.state = "err";
            android.util.Log.w("CalmDl", "download failed", e);
        }
    }

    /** Download url into o in 4 MB pieces (YouTube slows one long request to playback speed). Returns the size. */
    static long fetch(String url, OutputStream o, Job j, long base, long totalBase) throws Exception {
        long pos = 0, total = -1;
        byte[] buf = new byte[65536];
        while (total < 0 || pos < total) {
            if (j.cancel) throw new Fail("cancel");
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Range", "bytes=" + pos + "-" + (pos + CHUNK - 1));
            int code = c.getResponseCode();
            if (code == 403) throw new Fail("blocked");
            if (code != 206 && code != 200) throw new Fail("http" + code);
            if (total < 0) {
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
                else total = c.getContentLengthLong();
                j.total = totalBase + total;
            }
            long before = pos;
            try (InputStream in = c.getInputStream()) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (j.cancel) throw new Fail("cancel");
                    o.write(buf, 0, n);
                    pos += n;
                    j.got = base + pos;
                }
            } finally { c.disconnect(); }
            if (code == 200 || pos == before) break;
        }
        return pos;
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
        if (e instanceof IOException) return "net";
        return "fail";
    }

    static class Fail extends Exception { Fail(String m) { super(m); } }
}
