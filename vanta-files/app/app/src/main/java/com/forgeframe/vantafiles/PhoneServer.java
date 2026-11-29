package com.forgeframe.vantafiles;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * A small web server that runs while Vanta Files is open. A phone on the same Wi-Fi either opens the address
 * shown on the TV in a browser, or uses the Vanta Send app, which finds the TV by itself (see Announce).
 * Everything except /hello needs the TV's 4-digit code.
 */
final class PhoneServer {
    interface Listener {
        void onReceived(File file);

        void onLog(String line);

        /** Bytes arriving for a file; called a few times a second at most. */
        void onProgress(String name, long done, long total);
    }

    private final Context context;
    private final File folder;
    private final Listener listener;
    private final String page;
    final String code;
    private final String tvName;
    private ServerSocket socket;
    private volatile boolean running;
    int port;

    PhoneServer(Context context, File folder, String page, String code, String tvName, Listener listener) {
        this.context = context.getApplicationContext();
        this.code = code;
        this.tvName = tvName;
        this.folder = folder;
        this.page = page;
        this.listener = listener;
    }

    void start() throws IOException {
        IOException last = null;
        for (int p = 8080; p < 8090; p++) {
            try {
                socket = new ServerSocket(p);
                port = p;
                break;
            } catch (IOException e) {
                last = e;
            }
        }
        if (socket == null) throw last != null ? last : new IOException("No free port");
        running = true;
        Thread t = new Thread(this::loop, "phone-server");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        running = false;
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
    }

    String address() {
        return "http://" + ip(context) + ":" + port;
    }

    private void loop() {
        while (running) {
            try {
                Socket s = socket.accept();
                Thread t = new Thread(() -> handle(s), "phone-request");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (!running) return;
            }
        }
    }

    // ---------------------------------------------------------------- requests

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();
            String head = readHead(in);
            if (head == null) return;
            String[] lines = head.split("\r\n");
            String[] first = lines[0].split(" ");
            if (first.length < 2) return;
            String method = first[0], target = first[1];
            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c > 0) headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.US), lines[i].substring(c + 1).trim());
            }
            String path = target, query = "";
            int q = target.indexOf('?');
            if (q >= 0) {
                path = target.substring(0, q);
                query = target.substring(q + 1);
            }
            Map<String, String> params = params(query);
            if (path.equals("/") && method.equals("GET")) {
                send(out, 200, "text/html; charset=utf-8", page.getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.equals("/hello")) {
                // Lets the phone app confirm this is Vanta Files before asking for the code.
                send(out, 200, "application/json; charset=utf-8", ("{\"app\":\"vantafiles\",\"name\":" + json(tvName) + "}").getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (!code.equals(params.get("code"))) {
                send(out, 403, "application/json", "{\"error\":\"code\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (path.equals("/check")) {
                send(out, 200, "application/json", ("{\"ok\":true,\"name\":" + json(tvName) + "}").getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/list") && method.equals("GET")) {
                send(out, 200, "application/json; charset=utf-8", list().getBytes(StandardCharsets.UTF_8));
            } else if (path.equals("/upload") && (method.equals("PUT") || method.equals("POST"))) {
                upload(in, out, params.get("name"), headers.get("content-length"));
            } else if (path.equals("/file") && method.equals("GET")) {
                download(out, params.get("name"));
            } else {
                send(out, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
        }
    }

    private void upload(InputStream in, OutputStream out, String name, String lengthHeader) throws IOException {
        String safe = safeName(name);
        long length;
        try {
            length = Long.parseLong(lengthHeader == null ? "-1" : lengthHeader);
        } catch (NumberFormatException e) {
            length = -1;
        }
        if (safe == null || length < 0) {
            send(out, 400, "application/json", "{\"error\":\"name or size missing\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (!folder.isDirectory() && !folder.mkdirs()) {
            send(out, 500, "application/json", "{\"error\":\"folder\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        File target = Tools.unique(folder, safe);
        File part = new File(folder, "." + target.getName() + ".part");
        long left = length, lastNote = 0;
        try (OutputStream f = new FileOutputStream(part)) {
            byte[] buf = new byte[256 * 1024];
            while (left > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (r < 0) break;
                f.write(buf, 0, r);
                left -= r;
                long now = System.currentTimeMillis();
                if (now - lastNote > 300) {
                    lastNote = now;
                    listener.onProgress(target.getName(), length - left, length);
                }
            }
        }
        if (left != 0 || !part.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            send(out, 500, "application/json", "{\"error\":\"incomplete\"}".getBytes(StandardCharsets.UTF_8));
            return;
        }
        send(out, 200, "application/json", ("{\"saved\":" + json(target.getName()) + "}").getBytes(StandardCharsets.UTF_8));
        listener.onReceived(target);
    }

    private void download(OutputStream out, String name) throws IOException {
        String safe = safeName(name);
        File f = safe == null ? null : new File(folder, safe);
        if (f == null || !f.isFile()) {
            send(out, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String header = "HTTP/1.1 200 OK\r\nContent-Type: " + Tools.mime(f) + "\r\nContent-Length: " + f.length()
                + "\r\nContent-Disposition: attachment; filename=\"" + f.getName().replace("\"", "") + "\"\r\nConnection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.UTF_8));
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[256 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        }
        out.flush();
        listener.onLog("Sent " + f.getName() + " to the phone");
    }

    private String list() {
        List<File> files = Tools.children(folder, false);
        List<File> plain = new ArrayList<>();
        for (File f : files) {
            if (f.isFile()) plain.add(f);
        }
        Collections.sort(plain, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < plain.size() && i < 300; i++) {
            File f = plain.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"name\":").append(json(f.getName())).append(",\"size\":").append(f.length()).append('}');
        }
        return sb.append(']').toString();
    }

    // ---------------------------------------------------------------- helpers

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0;
        while (b.size() < 16384) {
            int c = in.read();
            if (c < 0) return null;
            b.write(c);
            if ((state == 0 || state == 2) && c == '\r') state++;
            else if ((state == 1 || state == 3) && c == '\n') state++;
            else state = c == '\r' ? 1 : 0;
            if (state == 4) return new String(b.toByteArray(), 0, b.size() - 4, StandardCharsets.UTF_8);
        }
        return null;
    }

    private static Map<String, String> params(String query) {
        Map<String, String> m = new HashMap<>();
        for (String pair : query.split("&")) {
            int e = pair.indexOf('=');
            if (e <= 0) continue;
            try {
                m.put(URLDecoder.decode(pair.substring(0, e), "UTF-8"), URLDecoder.decode(pair.substring(e + 1), "UTF-8"));
            } catch (Exception ignored) {
            }
        }
        return m;
    }

    /** Only a plain file name: no folders, nothing hidden, nothing that climbs out of the folder. */
    static String safeName(String name) {
        if (name == null) return null;
        String n = name.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).trim();
        n = n.replaceAll("[\\x00-\\x1f:*?\"<>|]", "_");
        while (n.startsWith(".")) n = n.substring(1);
        if (n.isEmpty() || n.length() > 200) return null;
        return n;
    }

    private static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.append('"').toString();
    }

    private static void send(OutputStream out, int status, String type, byte[] body) throws IOException {
        String reason = status == 200 ? "OK" : status == 403 ? "Forbidden" : status == 404 ? "Not Found" : status == 400 ? "Bad Request" : "Error";
        String head = "HTTP/1.1 " + status + " " + reason + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }

    @SuppressWarnings("deprecation")
    static String ip(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                int a = wm.getConnectionInfo().getIpAddress();
                if (a != 0) {
                    return String.format(Locale.US, "%d.%d.%d.%d", a & 0xff, (a >> 8) & 0xff, (a >> 16) & 0xff, (a >> 24) & 0xff);
                }
            }
        } catch (RuntimeException ignored) {
        }
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) return addr.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return "the TV's address";
    }
}
