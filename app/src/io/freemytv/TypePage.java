package io.freemytv;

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
import java.util.concurrent.atomic.AtomicInteger;

/**
 * [custom] The page a phone opens from the keyboard's QR code, to type there: what's typed shows on the TV letter by letter.
 * As KeyPage: plain HTTP on the TV's address on the home network only, a port the system picks, a random token in the
 * path, open from the code's button until that screen is left, and 10 minutes at most. What's typed is never logged. Nothing may escape its
 * threads: :home's watchdog counts a crash there.
 */
final class TypePage {
    /** Called on the page's own threads. */
    interface Listener {
        /** `done`: the phone's button (or Enter) was pressed. */
        void typed(String text, boolean done);
        /** The page stopped by itself (time, or too many requests). */
        void ended();
    }

    private static final long OPEN_FOR = 10 * 60_000L, READ_FOR_NS = 10_000_000_000L;
    private static final int MAX_BODY = 4 * KeyPlan.MAX + 1, MAX_REQUESTS = 5000, MAX_ANSWERING = 4;

    final String url;
    private final ServerSocket server;
    private final String path, title, action, start;
    private final Listener listener;
    private final AtomicInteger answering = new AtomicInteger();
    private volatile boolean closed;

    TypePage(InetAddress lan, String title, String action, String start, Listener listener) throws IOException {
        this.title = title;
        this.action = action;
        this.start = start;
        this.listener = listener;
        byte[] random = new byte[12];
        new SecureRandom().nextBytes(random);
        path = "/" + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        server = new ServerSocket(0, 4, lan);
        url = "http://" + lan.getHostAddress() + ":" + server.getLocalPort() + path;
        Thread t = new Thread(this::serve, "TypePage");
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
        long until = System.nanoTime() + OPEN_FOR * 1_000_000L;
        try {
            for (int requests = 0; !closed && requests < MAX_REQUESTS; ) {
                long left = (until - System.nanoTime()) / 1_000_000L;
                if (left <= 0) break;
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
                Thread t = new Thread(() -> answer(socket), "TypePage answer");
                t.setDaemon(true);
                t.start();
            }
        } catch (IOException | RuntimeException e) {
            if (!closed) AppLog.w("type page: " + e.getClass().getSimpleName());
        } finally {
            boolean itself = !closed;
            close();
            if (itself) listener.ended();
        }
    }

    private void answer(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(10_000);
            handle(s.getInputStream(), s.getOutputStream(), System.nanoTime() + READ_FOR_NS);
        } catch (IOException | RuntimeException e) {
            // a phone that went away midway: the page stays open for the next request
        } finally {
            answering.decrementAndGet();
        }
    }

    private void handle(InputStream in, OutputStream out, long deadline) throws IOException {
        String head = KeyPage.readHead(in, deadline);
        if (head == null || closed) return;
        String[] line = head.substring(0, Math.max(0, head.indexOf("\r\n"))).split(" ");
        String method = line.length > 1 ? line[0] : "";
        if (line.length < 2 || !line[1].equals(path)) {
            KeyPage.respond(out, "404 Not Found", "text/plain; charset=utf-8", new byte[0]);
            return;
        }
        if (method.equals("GET")) {
            KeyPage.respond(out, "200 OK", "text/html; charset=utf-8", page());
            return;
        }
        int length = method.equals("POST") ? KeyPage.contentLength(head) : -1;
        if (length < 1 || length > MAX_BODY) {
            KeyPage.respond(out, "400 Bad Request", "text/plain; charset=utf-8", new byte[0]);
            return;
        }
        byte[] body = new byte[length];
        for (int n = 0; n < length; ) {
            int got = in.read(body, n, length - n);
            if (got < 0 || System.nanoTime() > deadline) throw new IOException("cut short");
            n += got;
        }
        if (closed) return;
        String sent = new String(body, StandardCharsets.UTF_8);   // "T" and the text as it's typed, "S" and the text for done
        listener.typed(sent.substring(1).replaceAll("\\p{Cntrl}", ""), sent.charAt(0) == 'S');
        KeyPage.respond(out, "200 OK", "text/plain; charset=utf-8", new byte[0]);
    }

    /** One box; what's in it goes to the TV one request at a time, so the letters can't overtake each other. */
    private byte[] page() {
        return ("<!doctype html><html lang=\"" + KeyPage.esc(Ui.language) + "\"><meta charset=utf-8>"
                + "<meta name=viewport content=\"width=device-width,initial-scale=1\"><title>Free My TV Enhanced</title><style>"
                + "body{margin:0 auto;max-width:34em;padding:24px;font:17px/1.5 system-ui,-apple-system,sans-serif;background:#1c1c1e;color:#f5f5f7}"
                + "h1{font-size:24px}input{box-sizing:border-box;width:100%;font:20px system-ui,sans-serif;padding:14px;border-radius:12px;border:0}"
                + "button{display:block;width:100%;margin:14px 0;padding:14px;border:0;border-radius:12px;background:#f5f5f7;color:#1c1c1e;font:600 17px system-ui,sans-serif}"
                + "p{color:#98989d;font-size:15px}</style><h1>" + KeyPage.esc(title) + "</h1><form><input name=t autofocus autocomplete=off autocapitalize=off"
                + " spellcheck=false maxlength=" + KeyPlan.MAX + " aria-label=\"" + KeyPage.esc(title) + "\" value=\"" + KeyPage.esc(start) + "\"><button>"
                + KeyPage.esc(action) + "</button></form><p id=s>" + KeyPage.esc(Ui.tr("What you type here shows on the TV.")) + "</p><p id=d hidden>" + KeyPage.esc(Ui.tr("Sent. Look at your TV.")) + "</p><p id=g hidden>"
                + KeyPage.esc(Ui.tr("The code closed on the TV: open it again there.")) + "</p><script>"
                + "var f=document.forms[0],i=f.t,n=null,b=false;function say(w){['s','d','g'].forEach(function(p){document.getElementById(p).hidden=p!=w})}"
                + "function go(){if(b||n===null)return;b=true;var m=n;n=null;fetch(location.href,{method:'POST',body:m}).then(function(){b=false;say(m[0]=='S'?'d':'s');go()},"
                + "function(){b=false;say('g')})}"
                + "i.oninput=function(){n=(n&&n[0]=='S'?'S':'T')+i.value;go()};f.onsubmit=function(e){e.preventDefault();n='S'+i.value;go()};"
                + "</script></html>").getBytes(StandardCharsets.UTF_8);
    }

    @Override public String toString() {
        return "TypePage";   // never the token
    }
}
