package com.forgeframe.vantasend;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Vanta Send: finds Vanta Files on the Wi-Fi (the TV announces itself as _vantafiles._tcp), remembers each
 * TV's 4-digit code, and sends files to it, either picked here or shared from another app.
 */
public final class SendActivity extends Activity {
    private static final int BG = 0xFF000000, TILE = 0xFF14111C, ACCENT = 0xFF8B3DFF, ACCENT_SOFT = 0xFFC2A6FF,
            TEXT = 0xFFFFFFFF, DIM = 0xFFA9A3B8, EDGE = 0xFF2A2438, GOOD = 0xFF5BE3A0, DANGER = 0xFFFF6B86;
    private static final String SERVICE = "_vantafiles._tcp";
    private static final int PICK_FILES = 1, PICK_MEDIA = 2;

    private static final class Tv {
        final String name, host;
        final int port;
        boolean online;

        Tv(String name, String host, int port) {
            this.name = name;
            this.host = host;
            this.port = port;
        }

        String base() {
            return "http://" + host + ":" + port;
        }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newCachedThreadPool();
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private final Map<String, Tv> tvs = new LinkedHashMap<>();
    private final List<Uri> waiting = new ArrayList<>();
    private final AtomicInteger active = new AtomicInteger();
    private Tv chosen;
    private SharedPreferences prefs;

    private NsdManager nsd;
    private NsdManager.DiscoveryListener discovery;
    private final ArrayDeque<NsdServiceInfo> toResolve = new ArrayDeque<>();
    private boolean resolving;
    private WifiManager.MulticastLock lock;

    private LinearLayout tvList, transfers;
    private TextView status, waitingNote;
    private Button sendFiles, sendMedia;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("send", MODE_PRIVATE);
        buildUi();
        String last = prefs.getString("last_name", null);
        if (last != null) {
            Tv t = new Tv(last, prefs.getString("last_host", ""), prefs.getInt("last_port", 8080));
            tvs.put(t.name, t);
            chosen = t;
            check(t);
        }
        takeShared(getIntent());
        render();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        takeShared(intent);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        startDiscovery();
    }

    @Override
    protected void onPause() {
        stopDiscovery();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        net.shutdownNow();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- layout

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(28));
        scroll.addView(col);

        TextView brand = text("VANTA", 26, TEXT, true);
        brand.setLetterSpacing(0.18f);
        col.addView(brand);
        TextView sub = text("SEND", 13, ACCENT_SOFT, true);
        sub.setLetterSpacing(0.3f);
        col.addView(sub);

        status = text("", 14, DIM, false);
        status.setPadding(0, dp(18), 0, dp(4));
        col.addView(status);

        col.addView(heading("Your TV"));
        tvList = new LinearLayout(this);
        tvList.setOrientation(LinearLayout.VERTICAL);
        col.addView(tvList);
        TextView manual = text("Not listed? Enter the TV's address", 14, ACCENT_SOFT, true);
        manual.setPadding(dp(4), dp(10), 0, dp(6));
        manual.setOnClickListener(v -> askAddress());
        col.addView(manual);

        waitingNote = text("", 15, TEXT, true);
        waitingNote.setBackground(round(0xFF241A3D, ACCENT, 14));
        waitingNote.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wl.setMargins(0, dp(16), 0, 0);
        col.addView(waitingNote, wl);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(18), 0, 0);
        sendFiles = bigButton("Send files", v -> pick(PICK_FILES));
        sendMedia = bigButton("Photos & videos", v -> pick(PICK_MEDIA));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(58), 1);
        half.setMargins(0, 0, dp(10), 0);
        buttons.addView(sendFiles, half);
        buttons.addView(sendMedia, new LinearLayout.LayoutParams(0, dp(58), 1));
        col.addView(buttons);
        TextView tip = text("Tip: in Gallery or Files, tap Share and choose Vanta Send.", 13, DIM, false);
        tip.setPadding(0, dp(10), 0, 0);
        col.addView(tip);

        col.addView(heading("Sent"));
        transfers = new LinearLayout(this);
        transfers.setOrientation(LinearLayout.VERTICAL);
        col.addView(transfers);
        setContentView(scroll);
    }

    private void render() {
        tvList.removeAllViews();
        if (tvs.isEmpty()) {
            TextView none = text("Looking for Vanta Files on your Wi-Fi …\nOpen Vanta Files on the TV. Phone and TV must be on the same Wi-Fi.", 15, DIM, false);
            none.setBackground(round(TILE, 0, 14));
            none.setPadding(dp(16), dp(16), dp(16), dp(16));
            tvList.addView(none, rowParams());
        }
        for (Tv t : tvs.values()) tvList.addView(tvCard(t), rowParams());
        boolean ready = chosen != null && code(chosen) != null;
        status.setText(chosen == null ? "Choose your TV below." : !ready ? "Tap " + chosen.name + " to enter its code." : "Sending to " + chosen.name + ".");
        sendFiles.setEnabled(ready);
        sendMedia.setEnabled(ready);
        sendFiles.setAlpha(ready ? 1f : 0.45f);
        sendMedia.setAlpha(ready ? 1f : 0.45f);
        if (waiting.isEmpty()) {
            waitingNote.setVisibility(View.GONE);
        } else {
            waitingNote.setVisibility(View.VISIBLE);
            waitingNote.setText(waiting.size() + (waiting.size() == 1 ? " file" : " files") + " ready to send. " + (ready ? "Sending …" : "Choose your TV and enter its code."));
        }
    }

    private View tvCard(Tv t) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        boolean sel = t == chosen;
        card.setBackground(round(sel ? 0xFF241A3D : TILE, sel ? ACCENT : 0, 14));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.addView(text("📺  " + t.name, 17, TEXT, true));
        String state = !t.online ? "Not answering. Is Vanta Files open?" : code(t) == null ? "Tap to connect" : "Connected";
        card.addView(text(state + "   ·   " + t.host + ":" + t.port, 13, t.online ? (code(t) == null ? ACCENT_SOFT : GOOD) : DIM, false));
        card.setOnClickListener(v -> choose(t));
        card.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this).setTitle(t.name)
                    .setItems(new String[]{"Enter the code again", "Forget this TV"}, (d, w) -> {
                        if (w == 0) {
                            prefs.edit().remove("code:" + t.name).apply();
                            askCode(t);
                        } else {
                            prefs.edit().remove("code:" + t.name).apply();
                            if (t.name.equals(prefs.getString("last_name", ""))) prefs.edit().remove("last_name").apply();
                            tvs.remove(t.name);
                            if (chosen == t) chosen = null;
                            render();
                        }
                    }).show();
            return true;
        });
        return card;
    }

    // ---------------------------------------------------------------- finding TVs

    private void startDiscovery() {
        if (discovery != null) return;
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            lock = wm.createMulticastLock("vantasend");
            lock.setReferenceCounted(false);
            lock.acquire();
        } catch (RuntimeException ignored) {
        }
        nsd = (NsdManager) getSystemService(Context.NSD_SERVICE);
        discovery = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String type, int err) {
                ui.post(() -> discovery = null);
            }

            @Override
            public void onStopDiscoveryFailed(String type, int err) {
            }

            @Override
            public void onDiscoveryStarted(String type) {
            }

            @Override
            public void onDiscoveryStopped(String type) {
            }

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                ui.post(() -> {
                    toResolve.add(info);
                    resolveNext();
                });
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
                ui.post(() -> {
                    Tv t = tvs.get(info.getServiceName());
                    if (t != null) check(t);
                });
            }
        };
        try {
            nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, discovery);
        } catch (RuntimeException e) {
            discovery = null;
        }
    }

    private void stopDiscovery() {
        if (discovery != null) {
            try {
                nsd.stopServiceDiscovery(discovery);
            } catch (RuntimeException ignored) {
            }
            discovery = null;
        }
        if (lock != null && lock.isHeld()) lock.release();
    }

    /** Android resolves one service at a time, so they are queued. */
    @SuppressWarnings("deprecation")
    private void resolveNext() {
        if (resolving || toResolve.isEmpty() || nsd == null) return;
        resolving = true;
        NsdServiceInfo info = toResolve.poll();
        try {
            nsd.resolveService(info, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo i, int err) {
                    ui.post(() -> {
                        resolving = false;
                        resolveNext();
                    });
                }

                @Override
                public void onServiceResolved(NsdServiceInfo i) {
                    ui.post(() -> {
                        resolving = false;
                        if (i.getHost() != null) {
                            Tv t = new Tv(i.getServiceName(), i.getHost().getHostAddress(), i.getPort());
                            t.online = true;
                            Tv old = tvs.get(t.name);
                            tvs.put(t.name, t);
                            if (chosen == null && tvs.size() == 1 || chosen == old) chosen = t;
                            if (chosen == t) remember(t);
                            render();
                            sendWaiting();
                        }
                        resolveNext();
                    });
                }
            });
        } catch (RuntimeException e) {
            resolving = false;
        }
    }

    /** Asks the TV whether it is there (for a remembered or typed address). */
    private void check(Tv t) {
        net.execute(() -> {
            String name = null;
            try {
                String body = get(t.base() + "/hello");
                if (body.contains("vantafiles")) name = jsonString(body, "name");
            } catch (IOException ignored) {
            }
            final boolean ok = name != null;
            ui.post(() -> {
                t.online = ok;
                render();
                if (ok) sendWaiting();
            });
        });
    }

    private void askAddress() {
        EditText in = input("192.168.1.20", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this).setTitle("TV address")
                .setMessage("Vanta Files shows it on the TV under Send from phone.")
                .setView(pad(in))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Connect", (d, w) -> {
                    String a = in.getText().toString().trim().replaceFirst("^https?://", "").replaceAll("/.*$", "");
                    if (a.isEmpty()) return;
                    String host = a;
                    int port = 8080;
                    int c = a.lastIndexOf(':');
                    if (c > 0) {
                        host = a.substring(0, c);
                        try {
                            port = Integer.parseInt(a.substring(c + 1));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    final String h = host;
                    final int p = port;
                    net.execute(() -> {
                        String name = null;
                        try {
                            String body = get("http://" + h + ":" + p + "/hello");
                            if (body.contains("vantafiles")) name = jsonString(body, "name");
                        } catch (IOException ignored) {
                        }
                        final String n = name;
                        ui.post(() -> {
                            if (n == null) {
                                toast("Vanta Files did not answer at " + h + ":" + p + ". Check the address and that the app is open on the TV.");
                                return;
                            }
                            Tv t = new Tv(n.isEmpty() ? h : n, h, p);
                            t.online = true;
                            tvs.put(t.name, t);
                            choose(t);
                        });
                    });
                }).show();
    }

    // ---------------------------------------------------------------- codes

    private String code(Tv t) {
        return prefs.getString("code:" + t.name, null);
    }

    private void remember(Tv t) {
        prefs.edit().putString("last_name", t.name).putString("last_host", t.host).putInt("last_port", t.port).apply();
    }

    private void choose(Tv t) {
        chosen = t;
        remember(t);
        render();
        if (code(t) == null) askCode(t);
        else sendWaiting();
    }

    private void askCode(Tv t) {
        EditText in = input("4-digit code", InputType.TYPE_CLASS_NUMBER);
        in.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        in.setLetterSpacing(0.4f);
        new AlertDialog.Builder(this).setTitle("Code for " + t.name)
                .setMessage("Open Vanta Files on the TV and go to Send from phone to see the code. You only need to enter it once.")
                .setView(pad(in))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Connect", (d, w) -> {
                    String c = in.getText().toString().trim();
                    net.execute(() -> {
                        int result;
                        try {
                            result = status(t.base() + "/check?code=" + enc(c));
                        } catch (IOException e) {
                            result = -1;
                        }
                        final int r = result;
                        ui.post(() -> {
                            if (r == 200) {
                                prefs.edit().putString("code:" + t.name, c).apply();
                                t.online = true;
                                toast("Connected to " + t.name + ".");
                                render();
                                sendWaiting();
                            } else if (r == 403) {
                                toast("That code is not right. Check the TV and try again.");
                                askCode(t);
                            } else {
                                toast("The TV did not answer. Is Vanta Files open?");
                            }
                        });
                    });
                }).show();
        in.requestFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }

    // ---------------------------------------------------------------- choosing and sending

    private void takeShared(Intent i) {
        if (i == null) return;
        String a = i.getAction();
        if (Intent.ACTION_SEND.equals(a)) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) waiting.add(u);
            else addClip(i.getClipData());
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Uri> list = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) waiting.addAll(list);
            else addClip(i.getClipData());
        } else {
            return;
        }
        i.setAction(Intent.ACTION_MAIN);   // do not take the same share twice (rotation, coming back)
        if (waiting.isEmpty()) toast("Nothing to send in what was shared.");
        sendWaiting();
    }

    private void addClip(ClipData clip) {
        if (clip == null) return;
        for (int k = 0; k < clip.getItemCount(); k++) {
            Uri u = clip.getItemAt(k).getUri();
            if (u != null) waiting.add(u);
        }
    }

    private void pick(int what) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (what == PICK_MEDIA) {
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        } else {
            i.setType("*/*");
        }
        try {
            startActivityForResult(i, what);
        } catch (RuntimeException e) {
            toast("This phone has no file picker.");
        }
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null) return;
        if (data.getClipData() != null) addClip(data.getClipData());
        else if (data.getData() != null) waiting.add(data.getData());
        sendWaiting();
    }

    private void sendWaiting() {
        render();
        if (waiting.isEmpty() || chosen == null || code(chosen) == null || !chosen.online) return;
        final Tv to = chosen;
        final String code = code(to);
        List<Uri> batch = new ArrayList<>(waiting);
        waiting.clear();
        render();
        for (Uri u : batch) queue(u, to, code);
    }

    private void queue(Uri uri, Tv to, String code) {
        String name = "file";
        long size = -1;
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) name = c.getString(0);
                if (!c.isNull(1)) size = c.getLong(1);
            }
        } catch (RuntimeException ignored) {
        }
        if ("file".equals(name) && uri.getLastPathSegment() != null) name = uri.getLastPathSegment();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(round(TILE, 0, 12));
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView title = text(name, 15, TEXT, false);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        row.addView(title);
        TextView state = text("Waiting …", 13, DIM, false);
        row.addView(state);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(EDGE));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        bl.setMargins(0, dp(8), 0, 0);
        row.addView(bar, bl);
        transfers.addView(row, 0, rowParams());

        final String fname = name;
        final long fsize = size;
        if (active.incrementAndGet() == 1) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sender.execute(() -> {
            String error = null;
            File temp = null;
            try {
                long len = fsize;
                InputStream in;
                if (len < 0) {
                    // Size unknown: copy to the cache first so the TV can be told the exact size.
                    temp = new File(getCacheDir(), "send.tmp");
                    try (InputStream src = getContentResolver().openInputStream(uri); OutputStream o = new FileOutputStream(temp)) {
                        if (src == null) throw new IOException("The file could not be opened.");
                        copy(src, o, null, 0);
                    }
                    len = temp.length();
                    in = new FileInputStream(temp);
                } else {
                    in = getContentResolver().openInputStream(uri);
                    if (in == null) throw new IOException("The file could not be opened.");
                }
                final long total = len;
                HttpURLConnection c = (HttpURLConnection) new URL(to.base() + "/upload?name=" + enc(fname) + "&code=" + enc(code)).openConnection();
                c.setRequestMethod("PUT");
                c.setDoOutput(true);
                c.setConnectTimeout(8000);
                c.setReadTimeout(60000);
                c.setFixedLengthStreamingMode(total);
                c.setRequestProperty("Content-Type", "application/octet-stream");
                long start = System.currentTimeMillis();
                try (InputStream src = in; OutputStream o = c.getOutputStream()) {
                    copy(src, o, (done) -> ui.post(() -> {
                        bar.setProgress(total <= 0 ? 1000 : (int) (done * 1000 / total));
                        long secs = Math.max(1, (System.currentTimeMillis() - start) / 1000);
                        state.setText(size(done) + " of " + size(total) + "   ·   " + size(done / secs) + "/s");
                    }), total);
                }
                int code2 = c.getResponseCode();
                if (code2 == 403) error = "The TV's code changed. Long-press the TV above and enter the new code.";
                else if (code2 != 200) error = "The TV could not save it (" + code2 + "). It may be out of space.";
                c.disconnect();
            } catch (IOException e) {
                error = "Stopped: " + (e.getMessage() == null ? "the connection dropped" : e.getMessage());
            } finally {
                if (temp != null) {
                    //noinspection ResultOfMethodCallIgnored
                    temp.delete();
                }
            }
            final String err = error;
            ui.post(() -> {
                if (err == null) {
                    bar.setProgress(1000);
                    state.setText("Sent to " + to.name + (fname.toLowerCase(Locale.US).endsWith(".apk") ? "   ·   install it on the TV" : ""));
                    state.setTextColor(GOOD);
                } else {
                    state.setText(err);
                    state.setTextColor(DANGER);
                }
                if (active.decrementAndGet() == 0) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        });
    }

    interface Step {
        void at(long done);
    }

    private static void copy(InputStream in, OutputStream out, Step step, long total) throws IOException {
        byte[] buf = new byte[256 * 1024];
        long done = 0, last = 0;
        int r;
        while ((r = in.read(buf)) > 0) {
            out.write(buf, 0, r);
            done += r;
            long now = System.currentTimeMillis();
            if (step != null && (now - last > 200 || done == total)) {
                last = now;
                step.at(done);
            }
        }
        out.flush();
    }

    // ---------------------------------------------------------------- tiny HTTP and text helpers

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(4000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) > 0) b.write(buf, 0, r);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static int status(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(4000);
        try {
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }

    private static String jsonString(String body, String key) {
        int k = body.indexOf("\"" + key + "\"");
        if (k < 0) return "";
        int q1 = body.indexOf('"', body.indexOf(':', k) + 1);
        if (q1 < 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = q1 + 1; i < body.length(); i++) {
            char ch = body.charAt(i);
            if (ch == '\\' && i + 1 < body.length()) {
                sb.append(body.charAt(++i));
            } else if (ch == '"') {
                break;
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (IOException e) {
            return s;
        }
    }

    private static String size(long b) {
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format(Locale.US, "%.0f KB", k);
        double m = k / 1024;
        if (m < 1024) return String.format(Locale.US, "%.1f MB", m);
        return String.format(Locale.US, "%.2f GB", m / 1024);
    }

    // ---------------------------------------------------------------- view helpers

    private TextView text(String t, float sp, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private TextView heading(String t) {
        TextView v = text(t, 13, ACCENT_SOFT, true);
        v.setLetterSpacing(0.12f);
        v.setAllCaps(true);
        v.setPadding(dp(4), dp(24), 0, dp(8));
        return v;
    }

    private Button bigButton(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(ACCENT, 0, 16));
        b.setStateListAnimator(null);
        b.setOnClickListener(l);
        return b;
    }

    private EditText input(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER_VERTICAL);
        return e;
    }

    private View pad(View v) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(22), dp(6), dp(22), 0);
        f.addView(v);
        return f;
    }

    private GradientDrawable round(int fill, int stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1.5f), stroke);
        return g;
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(8));
        return lp;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void toast(String t) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }

    @SuppressWarnings("unused")
    private static boolean modern() {
        return Build.VERSION.SDK_INT >= 33;
    }
}
