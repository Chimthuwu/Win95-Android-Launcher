package dev.win95.launcher.bridge;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A deliberately small RFC 6455 WebSocket server: text frames only, no extensions, no TLS.
 *
 * Written by hand (instead of pulling in a library) so that it has hard limits on everything an
 * unauthenticated peer on the LAN could abuse: header size, frame size before login, connection
 * count and idle time. Pure java.* so it can be tested on a plain JVM.
 *
 * Threading: every connection is read on its own thread, so {@link Listener} callbacks arrive on
 * background threads. {@link Connection#send} blocks on the socket; never call it from the UI thread.
 */
public final class MiniWebSocketServer {

    public interface Listener {
        /** Handshake finished. The peer is NOT authenticated yet. */
        void onOpen(Connection c);

        void onText(Connection c, String text);

        /** Called exactly once per connection that completed the handshake. */
        void onClose(Connection c);
    }

    /** Serves the editor's static files over plain HTTP on the same port. Called on connection threads. */
    public interface HttpHandler {
        /** @return the file for this request path (no query string), or null for 404. */
        Resource get(String path);
    }

    public static final class Resource {
        public final String contentType;
        public final byte[] body;

        public Resource(String contentType, byte[] body) {
            this.contentType = contentType;
            this.body = body;
        }
    }

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_HEADER_BYTES = 8 * 1024;
    private static final int PRE_AUTH_MAX_MESSAGE = 4 * 1024;
    private static final int POST_AUTH_MAX_MESSAGE = 8 * 1024 * 1024;
    private static final int PRE_AUTH_TIMEOUT_MS = 8_000;
    private static final int POST_AUTH_TIMEOUT_MS = 60_000;
    private static final int MAX_SOCKETS = 8;

    private final Listener listener;
    private volatile HttpHandler httpHandler;
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private final AtomicInteger activeSockets = new AtomicInteger();
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService pool;
    private ScheduledExecutorService pinger;
    private volatile boolean running;

    public MiniWebSocketServer(Listener listener) {
        this.listener = listener;
    }

    public void setHttpHandler(HttpHandler h) {
        this.httpHandler = h;
    }

    /** Binds to all interfaces. Pass 0 for an ephemeral port (tests). */
    public synchronized void start(int port) throws IOException {
        if (running) return;
        ServerSocket ss = new ServerSocket();
        ss.setReuseAddress(true);
        ss.bind(new InetSocketAddress(port));
        serverSocket = ss;
        running = true;
        pool = Executors.newCachedThreadPool(r -> daemon(r, "win95-bridge-conn"));
        pinger = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "win95-bridge-ping"));
        pinger.scheduleWithFixedDelay(this::pingAll, 20, 20, TimeUnit.SECONDS);
        // The loop gets its own socket and pool: after a quick stop() and start() it must not go on
        // with the new ones.
        ExecutorService workers = pool;
        acceptThread = daemon(() -> acceptLoop(ss, workers), "win95-bridge-accept");
        acceptThread.start();
    }

    public synchronized int getPort() {
        return serverSocket == null ? -1 : serverSocket.getLocalPort();
    }

    public synchronized void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
        for (Connection c : connections) c.close();
        if (pool != null) pool.shutdownNow();
        if (pinger != null) pinger.shutdownNow();
        serverSocket = null;
        // On Linux and Android a closed port goes on taking connections until the thread waiting in
        // accept() has woken up, which takes a moment: closed has to mean closed.
        if (acceptThread != null) {
            try {
                acceptThread.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            acceptThread = null;
        }
    }

    public Set<Connection> connections() {
        return connections;
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    private void acceptLoop(ServerSocket ss, ExecutorService workers) {
        while (running && !ss.isClosed()) {
            Socket s;
            try {
                s = ss.accept();
            } catch (IOException e) {
                return; // closed by stop()
            }
            if (activeSockets.incrementAndGet() > MAX_SOCKETS) {
                activeSockets.decrementAndGet();
                closeQuietly(s);
                continue;
            }
            try {
                workers.execute(() -> handle(s));
            } catch (RuntimeException rejected) {
                activeSockets.decrementAndGet();
                closeQuietly(s);
            }
        }
    }

    private void pingAll() {
        // A scheduled task that throws is silently suppressed forever; never let one bad connection do that.
        for (Connection c : connections) {
            try {
                c.ping();
            } catch (RuntimeException ignored) {
            }
        }
    }

    // -------------------------------------------------------------------------------------------
    // Handshake
    // -------------------------------------------------------------------------------------------

    private void handle(Socket socket) {
        Connection c = null;
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(PRE_AUTH_TIMEOUT_MS);
            InputStream in = new BufferedInputStream(socket.getInputStream(), 8192);
            OutputStream out = socket.getOutputStream();

            Map<String, String> headers = readRequestHead(in);
            if (headers == null) return;

            if (!hostAllowed(headers.get("host"))) {
                writeSimple(out, 400, "Bad Request", "text/plain; charset=utf-8",
                        "Use the phone's IP address.\n".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!isWebSocketUpgrade(headers)) {
                serveHttp(out, headers.get(":path"));
                return;
            }
            if (!originAllowed(headers.get("origin"), headers.get("host"))) {
                writeSimple(out, 403, "Forbidden", "text/plain; charset=utf-8",
                        "Cross-site connections are not allowed.\n".getBytes(StandardCharsets.UTF_8));
                return;
            }

            String accept = acceptKey(headers.get("sec-websocket-key"));
            String response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
                    + "Connection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n";
            out.write(response.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            c = new Connection(socket, in, out);
            connections.add(c);
            if (!running) return; // stop() raced the handshake: drop it instead of orphaning the read loop
            listener.onOpen(c);
            c.readLoop();
        } catch (IOException | RuntimeException ignored) {
            // peer went away or misbehaved: just drop it
        } finally {
            if (c != null) {
                connections.remove(c);
                c.close();
                c.notifyClosedOnce();
            } else {
                closeQuietly(socket);
            }
            activeSockets.decrementAndGet();
        }
    }

    private void serveHttp(OutputStream out, String path) throws IOException {
        HttpHandler h = httpHandler;
        Resource r = h == null || path == null ? null : h.get(path);
        if (r == null) {
            if ("/".equals(path) && h == null) {
                r = new Resource("text/plain; charset=utf-8",
                        "Win95 Launcher bridge. Connect with the desktop app.\n".getBytes(StandardCharsets.UTF_8));
            } else {
                writeSimple(out, 404, "Not Found", "text/plain; charset=utf-8",
                        "Not found.\n".getBytes(StandardCharsets.UTF_8));
                return;
            }
        }
        writeSimple(out, 200, "OK", r.contentType, r.body);
    }

    private static void writeSimple(OutputStream out, int code, String reason, String type, byte[] body)
            throws IOException {
        String head = "HTTP/1.1 " + code + " " + reason + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-cache\r\nX-Content-Type-Options: nosniff"
                + "\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer"
                + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    /**
     * Only IP literals, localhost and our own mDNS name (see MdnsResponder): any other hostname here means
     * DNS rebinding or a proxy, neither wanted. A *.local name is only answered on the local network.
     */
    /** The user's chosen mDNS name (e.g. "myphone.local"), or null when none is set. */
    public static volatile String aliasHost = null;

    static boolean hostAllowed(String host) {
        if (host == null) return false;
        String name = host.startsWith("[") ? host : host.replaceFirst(":\\d+$", "");
        return name.equals("localhost") || (aliasHost != null && name.equalsIgnoreCase(aliasHost)) || name.startsWith("[") || name.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    /**
     * Blocks cross-site WebSocket hijacking from web pages. Non-browser clients and the Electron app
     * (file:// or "null") send no useful Origin; a page served by this very server sends our own host.
     */
    static boolean originAllowed(String origin, String host) {
        if (origin == null || origin.isEmpty() || origin.equals("null") || origin.startsWith("file://")) return true;
        if (host == null) return false;
        return origin.equalsIgnoreCase("http://" + host);
    }

    /** Returns lower-cased header names -> values, or null if the request is malformed or too big. */
    private static Map<String, String> readRequestHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int tail = 0;
        while (true) {
            int b = in.read();
            if (b < 0) return null;
            buf.write(b);
            if (buf.size() > MAX_HEADER_BYTES) return null;
            tail = (tail << 8) | b;
            if (tail == 0x0D0A0D0A) break;
        }
        String[] lines = new String(buf.toByteArray(), StandardCharsets.ISO_8859_1).split("\r\n");
        if (lines.length == 0 || !lines[0].startsWith("GET ")) return null;
        Map<String, String> headers = new HashMap<>();
        String[] first = lines[0].split(" ");
        String target = first.length >= 2 ? first[1] : "/";
        int q = target.indexOf('?');
        headers.put(":path", q >= 0 ? target.substring(0, q) : target);
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            headers.put(lines[i].substring(0, colon).trim().toLowerCase(), lines[i].substring(colon + 1).trim());
        }
        return headers;
    }

    private static boolean isWebSocketUpgrade(Map<String, String> h) {
        String upgrade = h.get("upgrade");
        String connection = h.get("connection");
        String version = h.get("sec-websocket-version");
        String key = h.get("sec-websocket-key");
        if (upgrade == null || !upgrade.equalsIgnoreCase("websocket")) return false;
        if (connection == null || !connection.toLowerCase().contains("upgrade")) return false;
        if (!"13".equals(version) || key == null) return false;
        try {
            return Base64.getDecoder().decode(key).length == 16;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String acceptKey(String key) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha1.digest((key + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
        }
    }

    // -------------------------------------------------------------------------------------------
    // One peer
    // -------------------------------------------------------------------------------------------

    public final class Connection {
        private final Socket socket;
        private final InputStream in;
        private final OutputStream out;
        private final Object writeLock = new Object();
        private final AtomicBoolean closeNotified = new AtomicBoolean();
        private volatile boolean authenticated;
        private volatile boolean closed;
        private volatile int maxMessage = PRE_AUTH_MAX_MESSAGE;

        Connection(Socket socket, InputStream in, OutputStream out) {
            this.socket = socket;
            this.in = in;
            this.out = out;
        }

        public boolean isAuthenticated() {
            return authenticated;
        }

        /** For queued work: a request whose client has gone must not execute later. */
        public boolean isClosed() {
            return closed;
        }

        /** Lifts the pre-login limits (frame size, idle timeout). Call after checking the token. */
        public void setAuthenticated() {
            authenticated = true;
            maxMessage = POST_AUTH_MAX_MESSAGE;
            try {
                socket.setSoTimeout(POST_AUTH_TIMEOUT_MS);
            } catch (IOException ignored) {
            }
        }

        public String remoteAddress() {
            return String.valueOf(socket.getRemoteSocketAddress());
        }

        /** Blocking. Not for the UI thread. */
        public void send(String text) throws IOException {
            writeFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
        }

        public void close() {
            if (closed) return;
            closed = true;
            closeQuietly(socket);
        }

        void notifyClosedOnce() {
            if (closeNotified.compareAndSet(false, true)) {
                try {
                    listener.onClose(this);
                } catch (RuntimeException ignored) {
                }
            }
        }

        void ping() {
            try {
                writeFrame(0x9, new byte[0]);
            } catch (IOException | RuntimeException e) {
                close();
            }
        }

        private void writeFrame(int opcode, byte[] payload) throws IOException {
            synchronized (writeLock) {
                if (closed) throw new IOException("closed");
                int len = payload.length;
                if (len < 126) {
                    out.write(0x80 | opcode);
                    out.write(len);
                } else if (len <= 0xFFFF) {
                    out.write(0x80 | opcode);
                    out.write(126);
                    out.write(len >>> 8);
                    out.write(len & 0xFF);
                } else {
                    out.write(0x80 | opcode);
                    out.write(127);
                    for (int shift = 56; shift >= 0; shift -= 8) out.write((int) ((long) len >>> shift) & 0xFF);
                }
                out.write(payload);
                out.flush();
            }
        }

        private void sendClose(int code) {
            try {
                writeFrame(0x8, new byte[] {(byte) (code >>> 8), (byte) code});
            } catch (IOException ignored) {
            }
        }

        private int readByte() throws IOException {
            int b = in.read();
            if (b < 0) throw new EOFException();
            return b;
        }

        private byte[] readFully(int n) throws IOException {
            byte[] data = new byte[n];
            int off = 0;
            while (off < n) {
                int r = in.read(data, off, n - off);
                if (r < 0) throw new EOFException();
                off += r;
            }
            return data;
        }

        void readLoop() throws IOException {
            ByteArrayOutputStream message = new ByteArrayOutputStream();
            boolean inMessage = false;
            while (!closed) {
                int b0 = readByte();
                int b1 = readByte();
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;

                if ((b0 & 0x70) != 0 || !masked) { // RSV bits set, or unmasked client frame
                    sendClose(1002);
                    return;
                }
                if (len == 126) {
                    len = (readByte() << 8) | readByte();
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
                    if (len < 0) {
                        sendClose(1009);
                        return;
                    }
                }
                boolean control = opcode >= 8;
                if (control && (!fin || len > 125)) {
                    sendClose(1002);
                    return;
                }
                if (len > maxMessage || message.size() + len > maxMessage) {
                    sendClose(1009); // message too big
                    return;
                }

                byte[] mask = readFully(4);
                byte[] payload = readFully((int) len);
                for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];

                switch (opcode) {
                    case 0x0: // continuation
                        if (!inMessage) {
                            sendClose(1002);
                            return;
                        }
                        message.write(payload);
                        break;
                    case 0x1: // text
                        if (inMessage) {
                            sendClose(1002);
                            return;
                        }
                        inMessage = true;
                        message.write(payload);
                        break;
                    case 0x2: // binary: not supported
                        sendClose(1003);
                        return;
                    case 0x8: // close
                        sendClose(1000);
                        return;
                    case 0x9: // ping
                        writeFrame(0xA, payload);
                        continue;
                    case 0xA: // pong
                        continue;
                    default:
                        sendClose(1002);
                        return;
                }

                if (fin && (opcode == 0x0 || opcode == 0x1)) {
                    String text = new String(message.toByteArray(), StandardCharsets.UTF_8);
                    message.reset();
                    inMessage = false;
                    try {
                        listener.onText(this, text);
                    } catch (RuntimeException ignored) {
                        // a bug in the handler shouldn't kill the connection
                    }
                }
            }
        }
    }
}
