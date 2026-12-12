package io.freemytv;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * [custom] The owner's addition (see ENHANCED.md): My Photos > Add from phone. The page a phone opens from the QR code,
 * as KeyPage's (the TV's private address, a random port and token, plain HTTP, 5 minutes, only while the code shows),
 * to send photos: each one a POST of the file itself (Content-Type image/*, at most 30 MB), written to
 * Photos.privateInbox and imported there as tools/photos.py's are. Never more than My Photos has room for, and never
 * when the TV's storage is low. Nothing may escape its threads: :home's watchdog counts it as a home screen crash.
 */
final class PhotoPage {
    /** Called on the page's own threads. */
    interface Listener {
        /** A photo arrived in the inbox. */
        void received(int total);
        /** The page stopped: after 5 minutes (expired) or close(). Called once. */
        void closed(PhotoPage page, boolean expired);
    }

    private static final long MAX_PHOTO = 30L * 1024 * 1024, KEEP_FREE = 200L * 1024 * 1024;
    private static final int MAX_REQUESTS = 400, MAX_ANSWERING = 4;
    private static final long HEAD_FOR_NS = 15_000_000_000L, PHOTO_FOR_NS = 180_000_000_000L;

    final String url;
    private final Context app;
    private final ServerSocket server;
    private final String path;
    private final Listener listener;
    private final AtomicInteger answering = new AtomicInteger(), received = new AtomicInteger();
    private volatile boolean closed;

    PhotoPage(Context c, InetAddress lan, Listener listener) throws IOException {
        this.app = c.getApplicationContext();
        this.listener = listener;
        byte[] random = new byte[12];
        new SecureRandom().nextBytes(random);
        path = "/" + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        server = new ServerSocket(0, 4, lan);
        url = "http://" + lan.getHostAddress() + ":" + server.getLocalPort() + path;
        Thread t = new Thread(this::serve, "PhotoPage");
        t.setDaemon(true);
        t.start();
    }

    void close() {
        closed = true;
        try {
            server.close();
        } catch (IOException ignored) {
        }
    }

    private void serve() {
        long until = System.nanoTime() + KeyPage.OPEN_FOR * 1_000_000L;
        boolean expired = false;
        int requests = 0;
        try {
            while (!closed) {
                long left = (until - System.nanoTime()) / 1_000_000L;
                if (left <= 0 || requests >= MAX_REQUESTS) {
                    expired = true;
                    break;
                }
                server.setSoTimeout((int) Math.min(left, 30_000));
                Socket socket;
                try {
                    socket = server.accept();
                } catch (SocketTimeoutException e) {
                    continue;
                }
                requests++;
                if (answering.incrementAndGet() > MAX_ANSWERING) {
                    answering.decrementAndGet();
                    socket.close();
                    continue;
                }
                Thread t = new Thread(() -> answer(socket), "PhotoPage answer");
                t.setDaemon(true);
                t.start();
            }
        } catch (IOException e) {
            if (!closed) AppLog.w("photo page: " + e.getMessage());
        } finally {
            close();
            listener.closed(this, expired);
        }
    }

    private void answer(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(10_000);
            handle(s.getInputStream(), s.getOutputStream());
        } catch (IOException | RuntimeException e) {
            // A phone that went away midway: the page stays open
        } finally {
            answering.decrementAndGet();
        }
    }

    private void handle(InputStream in, OutputStream out) throws IOException {
        String head = KeyPage.readHead(in, System.nanoTime() + HEAD_FOR_NS);
        if (head == null) return;
        String[] line = head.substring(0, Math.max(0, head.indexOf("\r\n"))).split(" ");
        String method = line.length > 1 ? line[0] : "", target = line.length > 1 ? line[1] : "";
        int query = target.indexOf('?');
        if (query >= 0) target = target.substring(0, query);
        if (!target.equals(path)) {
            text(out, "404 Not Found", "Not found");
            return;
        }
        if (method.equals("GET")) {
            KeyPage.respond(out, "200 OK", "text/html; charset=utf-8", page());
            return;
        }
        if (!method.equals("POST")) {
            text(out, "405 Method Not Allowed", "");
            return;
        }
        String end = ending(header(head, "Content-Type"));
        long length = KeyPage.contentLength(head);
        if (end == null) {
            text(out, "415 Unsupported Media Type", Ui.tr("That isn't a photo."));
            return;
        }
        if (length <= 0 || length > MAX_PHOTO) {
            text(out, "413 Payload Too Large", Ui.tr("That photo is too big."));
            return;
        }
        if (closed) {
            text(out, "409 Conflict", Ui.tr("This code has expired."));
            return;
        }
        File inbox = Photos.privateInbox(app);
        if (Photos.count(app) + waiting(inbox) >= Photos.MAX) {
            text(out, "507 Insufficient Storage", Ui.trf("My Photos is full ({n}): remove some on the TV first.", "n", Photos.MAX));
            return;
        }
        if (!inbox.isDirectory() && !inbox.mkdirs() || inbox.getUsableSpace() < length + KEEP_FREE) {
            text(out, "507 Insufficient Storage", Ui.tr("Not enough room on the TV."));
            return;
        }
        // Hidden while it's written (Photos skips names starting with a dot), then named for the import
        File part = new File(inbox, ".phone-" + System.nanoTime());
        try {
            long deadline = System.nanoTime() + PHOTO_FOR_NS;
            byte[] buf = new byte[64 * 1024];
            try (OutputStream os = new FileOutputStream(part)) {
                for (long n = 0; n < length; ) {
                    int got = in.read(buf, 0, (int) Math.min(buf.length, length - n));
                    if (got < 0 || System.nanoTime() > deadline) throw new IOException("cut short");
                    os.write(buf, 0, got);
                    n += got;
                }
            }
            File done = new File(inbox, String.format(Locale.US, "phone-%013d-%d%s", System.currentTimeMillis(),
                    received.get(), end));
            if (!part.renameTo(done)) throw new IOException("can't name it");
        } finally {
            part.delete();
        }
        text(out, "200 OK", "ok");
        listener.received(received.incrementAndGet());
    }

    /** Photos sent but not imported yet (a phone may send faster than the TV imports). */
    private static int waiting(File inbox) {
        String[] names = inbox.list();
        int n = 0;
        if (names != null) for (String name : names) if (name.startsWith("phone-") || name.startsWith(".phone-")) n++;
        return n;
    }

    /** The file name's ending for a photo type the import reads, or null. */
    static String ending(String type) {
        if (type == null) return null;
        switch (type.toLowerCase(Locale.ROOT).split(";")[0].trim()) {
            case "image/jpeg": return ".jpg";
            case "image/png": return ".png";
            case "image/webp": return ".webp";
            case "image/heic": case "image/heif": return android.os.Build.VERSION.SDK_INT >= 28 ? ".heic" : null;
            default: return null;
        }
    }

    private static String header(String head, String name) {
        for (String h : head.split("\r\n")) {
            int colon = h.indexOf(':');
            if (colon > 0 && h.substring(0, colon).trim().equalsIgnoreCase(name)) return h.substring(colon + 1).trim();
        }
        return null;
    }

    private static void text(OutputStream out, String status, String body) throws IOException {
        KeyPage.respond(out, status, "text/plain; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    /** The phone's page: pick photos, and each one goes up on its own, with how many went. */
    private byte[] page() {
        String sent = js(Ui.tr("Sent {n} of {total}")), done = js(Ui.tr("Done. They're on the TV."));
        String js = "var f=document.getElementById('f'),s=document.getElementById('s');"
                + "f.onchange=function(){var a=[].slice.call(f.files),i=0,ok=0;"
                + "function next(){if(i>=a.length){s.textContent=ok==a.length?'" + done + "':s.textContent;f.value='';return;}"
                + "var p=a[i++];s.textContent='" + sent + "'.replace('{n}',ok).replace('{total}',a.length);"
                + "fetch(location.pathname,{method:'POST',headers:{'Content-Type':p.type||'application/octet-stream'},body:p})"
                + ".then(function(r){return r.text().then(function(t){if(r.ok){ok++;next();}else{s.textContent=t;}});})"
                + ".catch(function(){s.textContent='" + js(Ui.tr("The TV didn't answer. Scan the code again.")) + "';});}"
                + "next();};";
        String html = "<!doctype html><html lang=\"" + KeyPage.esc(Ui.language) + "\"><meta charset=utf-8>"
                + "<meta name=viewport content=\"width=device-width,initial-scale=1\"><title>Free My TV Enhanced</title><style>"
                + "body{margin:0 auto;max-width:34em;padding:24px;font:17px/1.5 system-ui,-apple-system,sans-serif;"
                + "background:#1c1c1e;color:#f5f5f7}h1{font-size:24px}label{display:block;padding:16px;border-radius:12px;"
                + "background:#f5f5f7;color:#1c1c1e;font-weight:600;text-align:center}input{display:none}"
                + "#s{font-size:20px;color:#7ee08a;min-height:1.5em}.s{color:#98989d;font-size:15px}</style>"
                + "<h1>" + KeyPage.esc(Ui.tr("My Photos")) + " · Free My TV Enhanced</h1>"
                + "<label>" + KeyPage.esc(Ui.tr("Choose photos")) + "<input id=f type=file accept=\"image/jpeg,image/png,image/webp,image/heic\" multiple></label>"
                + "<p id=s aria-live=polite></p><p class=s>"
                + KeyPage.esc(Ui.tr("The photos stay on your TV. This page works for 5 minutes.")) + "</p>"
                + "<script>" + js + "</script></html>";
        return html.getBytes(StandardCharsets.UTF_8);
    }

    /** Text for a '…' string inside the page's script (HTML escaping isn't read there). */
    static String js(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("<", "\\u003c").replace("\n", " ");
    }

    @Override public String toString() {
        return String.format(Locale.ROOT, "PhotoPage(port %d)", server.getLocalPort());   // never the token
    }
}
