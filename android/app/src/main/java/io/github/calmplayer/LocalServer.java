package io.github.calmplayer;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/**
 * Serves the copy of the Calm Player page that ships inside the app (assets/web) on
 * http://127.0.0.1:PORT/, so offline mode never needs the internet or the service worker.
 * Only this phone can reach it, and it only hands out those few static files.
 */
final class LocalServer {
    static final int BASE_PORT = 47130; // the page knows these two ports (index.html, OFFLINE_COPY)
    private static volatile int port = BASE_PORT;
    static String home() { return "http://127.0.0.1:" + port + "/"; }
    static final String[] FILES = {"index.html", "manifest.json", "icon-192.png", "icon-512.png"};

    private static ServerSocket socket;
    private static final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "calm-local-req");
        t.setDaemon(true);
        return t;
    });

    /** Starts once per process. open() returns the file's bytes or null. Returns false if the port is taken. */
    static synchronized boolean start(int p, Function<String, InputStream> open) {
        if (socket != null && !socket.isClosed()) return true;
        try {
            ServerSocket s = new ServerSocket();
            s.setReuseAddress(true); // a restarted app can take the port back at once
            s.bind(new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), p), 16);
            socket = s;
            port = p;
        } catch (Exception e) {
            return false;
        }
        Thread t = new Thread(() -> {
            ServerSocket s = socket;
            while (s != null && !s.isClosed()) {
                try {
                    Socket c = s.accept();
                    pool.execute(() -> serve(c, open));
                } catch (Exception e) {
                    if (s.isClosed()) return;
                }
            }
        }, "calm-local");
        t.setDaemon(true);
        t.start();
        return true;
    }

    static void serve(Socket c, Function<String, InputStream> open) {
        try (Socket sock = c) {
            sock.setSoTimeout(10000);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.ISO_8859_1));
            String line = in.readLine();
            if (line == null) return;
            String h;
            while ((h = in.readLine()) != null && !h.isEmpty()) { /* headers are not needed */ }
            String[] p = line.split(" ");
            OutputStream out = sock.getOutputStream();
            if (p.length < 2 || !(p[0].equals("GET") || p[0].equals("HEAD"))) { send(out, 405, "text/plain", "no".getBytes(), true); return; }
            String path = p[1];
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            int f = path.indexOf('#');
            if (f >= 0) path = path.substring(0, f);
            String name = path.equals("/") ? "index.html" : path.startsWith("/") ? path.substring(1) : path;
            boolean ok = false;
            for (String x : FILES) if (x.equals(name)) ok = true;
            byte[] body = null;
            if (ok) {
                try (InputStream s = open.apply(name)) { if (s != null) body = read(s); } catch (Exception ignored) {}
            }
            if (body == null) { send(out, 404, "text/plain", "not found".getBytes(), !p[0].equals("HEAD")); return; }
            send(out, 200, type(name), body, !p[0].equals("HEAD"));
        } catch (Exception ignored) {
        }
    }

    static String type(String name) {
        if (name.endsWith(".html")) return "text/html; charset=utf-8";
        if (name.endsWith(".json")) return "application/manifest+json";
        if (name.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }

    static void send(OutputStream out, int code, String type, byte[] body, boolean withBody) throws java.io.IOException {
        String status = code == 200 ? "OK" : code == 404 ? "Not Found" : "Method Not Allowed";
        String head = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        if (withBody) out.write(body);
        out.flush();
    }

    static byte[] read(InputStream s) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = s.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
