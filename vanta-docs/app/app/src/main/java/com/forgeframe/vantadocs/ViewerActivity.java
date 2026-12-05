package com.forgeframe.vantadocs;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shows one document. The drawing is done by the page in assets/www inside a WebView (pdf.js, docx-preview,
 * SheetJS...), which has no network and can only reach the open document through {@link Host}. This class
 * owns everything around it: the bar, find, the options sheet, the remote's keys, sharing and printing.
 */
public final class ViewerActivity extends Activity {
    static final String EXTRA_PATH = "path";
    private static final String PAGE = "file:///android_asset/www/viewer.html";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private boolean tv;

    private volatile DocSource src;
    private boolean ready, dark, reading, layouts, findInPage, findOpen, failed;
    private String type = "", label = "", findQuery = "";
    private int pages, current, zoomSteps;

    private FrameLayout root;
    private LinearLayout page, bar, findBar;
    private WebView web;
    private Overlay overlay;
    private TextView title, sub, findCount;
    private EditText findBox;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("docs", MODE_PRIVATE);
        tv = isTv(this);
        dark = prefs.getBoolean("dark", false);
        reading = prefs.getBoolean("reading", !tv);
        buildUi();
        openIntent(getIntent());
    }

    static boolean isTv(Context c) {
        UiModeManager m = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        return (m != null && m.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                || c.getPackageManager().hasSystemFeature("amazon.hardware.fire_tv")
                || c.getPackageManager().hasSystemFeature("android.software.leanback");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openIntent(intent);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.removeJavascriptInterface("Host");
            web.destroy();
        }
        final DocSource s = src;
        src = null;
        if (s != null) s.close();
        io.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (overlay.back()) return;
        if (findOpen) {
            closeFind();
            return;
        }
        super.onBackPressed();
    }

    // ================================================================== the screen

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private TextView glyph(String g, float sp, String name, View.OnClickListener l) {
        TextView t = Ui.text(this, g, sp, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.pressable(this, 0x00000000, Ui.CARD_HI, 24));
        t.setClickable(true);
        t.setFocusable(true);
        t.setContentDescription(name);
        t.setOnClickListener(l);
        return t;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));
        bar.addView(glyph("‹", 30, "Back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }), new LinearLayout.LayoutParams(dp(44), dp(46)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(8), 0, dp(8), 0);
        title = Ui.line(this, "Vanta Docs", 17, Ui.TEXT, true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        sub = Ui.line(this, "Opening…", 13, Ui.DIM, false);
        titles.addView(title);
        titles.addView(sub);
        bar.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView find = glyph("Find", 15, "Find words", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openFind();
            }
        });
        find.setTextColor(Ui.ACCENT_SOFT);
        bar.addView(find, new LinearLayout.LayoutParams(dp(60), dp(46)));
        bar.addView(glyph("⋮", 24, "Options", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                menu();
            }
        }), new LinearLayout.LayoutParams(dp(44), dp(46)));
        page.addView(bar);

        findBar = new LinearLayout(this);
        findBar.setOrientation(LinearLayout.HORIZONTAL);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setPadding(dp(12), 0, dp(6), dp(8));
        findBox = new EditText(this);
        findBox.setSingleLine(true);
        findBox.setHint("Find in this document");
        findBox.setTextColor(Ui.TEXT);
        findBox.setHintTextColor(Ui.DIM);
        findBox.setTextSize(15);
        findBox.setBackground(Ui.round(this, Ui.CARD, 12));
        findBox.setPadding(dp(14), dp(10), dp(14), dp(10));
        findBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        findBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        findBox.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                runFind(findBox.getText().toString().trim());
                hideKeyboard();
                return true;
            }
        });
        findBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                // Pages made of real text are searched as you type; a PDF is searched when you press Search.
                if (findInPage) runFind(s.toString().trim());
            }
        });
        findBar.addView(findBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        findCount = Ui.line(this, "", 13, Ui.DIM, false);
        findCount.setPadding(dp(10), 0, dp(4), 0);
        findBar.addView(findCount);
        findBar.addView(glyph("↑", 20, "Previous match", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepFind(-1);
            }
        }), new LinearLayout.LayoutParams(dp(42), dp(44)));
        findBar.addView(glyph("↓", 20, "Next match", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepFind(1);
            }
        }), new LinearLayout.LayoutParams(dp(42), dp(44)));
        findBar.addView(glyph("✕", 16, "Close find", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeFind();
            }
        }), new LinearLayout.LayoutParams(dp(42), dp(44)));
        findBar.setVisibility(View.GONE);
        page.addView(findBar);

        web = new WebView(this);
        web.setBackgroundColor(Ui.BG);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);        // bundled assets still load; nothing else on storage can
        s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true);       // and the app has no INTERNET permission in the first place
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setTextZoom(100);
        web.addJavascriptInterface(new Host(), "Host");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // The viewer page never leaves itself. Links inside documents go nowhere.
                return request.isForMainFrame() && !String.valueOf(request.getUrl()).startsWith(PAGE);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                failed = true;
                sub.setText("Ran out of memory");
                overlay.message("This document is too heavy for this device", "The viewer ran out of memory while drawing it.");
                return true;
            }
        });
        web.setFindListener(new WebView.FindListener() {
            @Override
            public void onFindResultReceived(int active, int count, boolean done) {
                if (!findOpen || !findInPage || !done) return;
                findCount.setText(findQuery.isEmpty() ? "" : count == 0 ? "No matches" : (active + 1) + " of " + count);
            }
        });
        page.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        root.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout host = new FrameLayout(this);
        root.addView(host, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new Overlay(this, host, page);
        setContentView(root);
        web.requestFocus();
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    private void js(String code) {
        if (web != null) web.evaluateJavascript(code, null);
    }

    private void status() {
        StringBuilder b = new StringBuilder(label);
        if (pages > 0) b.append(b.length() > 0 ? " · " : "").append("Page ").append(Math.max(1, current)).append(" of ").append(pages);
        if (tv && ready) b.append(b.length() > 0 ? " · " : "").append("OK for options");
        sub.setText(b.toString());
    }

    // ================================================================== opening

    private void openIntent(Intent i) {
        final String path = i.getStringExtra(EXTRA_PATH);
        Uri u = null;
        if (path == null) {
            if (Intent.ACTION_SEND.equals(i.getAction())) u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            else u = i.getData();
        }
        if (path == null && u == null) {
            finish();
            return;
        }
        final Uri uri = u;
        ready = false;
        failed = false;
        pages = 0;
        current = 0;
        label = "";
        sub.setText("Opening…");
        io.execute(new Runnable() {
            @Override
            public void run() {
                DocSource opened = null;
                String problem = null;
                try {
                    opened = path != null ? DocSource.open(ViewerActivity.this, new File(path)) : DocSource.open(ViewerActivity.this, uri);
                } catch (Exception e) {
                    problem = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final DocSource got = opened;
                final String why = problem;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            if (got != null) got.close();
                            return;
                        }
                        DocSource old = src;
                        src = got;
                        if (old != null) old.close();
                        if (got == null) {
                            failed = true;
                            sub.setText("Couldn't open");
                            overlay.message("Can't open this file", "It may have been moved or deleted, or the other app didn't allow access.\n\n" + why);
                            return;
                        }
                        title.setText(got.name);
                        web.loadUrl(PAGE);
                    }
                });
            }
        });
    }

    /** What the viewer page can call. These run on a WebView thread, so anything touching the screen is posted. */
    private final class Host {
        @JavascriptInterface
        public String info() {
            DocSource s = src;
            try {
                JSONObject o = new JSONObject();
                o.put("name", s == null ? "" : s.name);
                o.put("size", s == null ? 0 : s.size);
                o.put("reading", reading);
                o.put("dark", dark);
                o.put("tv", tv);
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public String read(double offset, double length) {
            DocSource s = src;
            if (s == null) return "";
            try {
                return s.read((long) offset, (int) length);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public String asset(String path) {
            if (path == null || path.contains("..") || path.startsWith("/")) return "";
            try (InputStream in = getAssets().open("www/" + path)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) {
                throw new RuntimeException("missing " + path);
            }
        }

        @JavascriptInterface
        public void ready(final String json) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONObject o = new JSONObject(json);
                        type = o.optString("type");
                        label = o.optString("label");
                        pages = o.optInt("pages");
                        layouts = o.optBoolean("layouts");
                        findInPage = o.optBoolean("findInPage");
                    } catch (Exception ignored) {
                    }
                    ready = true;
                    current = pages > 0 ? 1 : 0;
                    status();
                    remember();
                }
            });
        }

        @JavascriptInterface
        public void page(final int cur, final int total) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    current = cur;
                    pages = total;
                    status();
                }
            });
        }

        @JavascriptInterface
        public void failed(final String message) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    failed = true;
                    sub.setText("Couldn't open");
                }
            });
        }

        @JavascriptInterface
        public void needPassword(final boolean wrong) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    overlay.prompt(wrong ? "That password didn't work" : "This PDF is locked",
                            wrong ? "Check it and try again." : "Type its password to read it.",
                            "Password", "", true, "Unlock", new Overlay.Answer() {
                                @Override
                                public void got(String text) {
                                    js("V.password(" + JSONObject.quote(text) + ")");
                                }
                            });
                }
            });
        }

        @JavascriptInterface
        public void found(final String json) {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    if (!findOpen) return;
                    try {
                        JSONObject o = new JSONObject(json);
                        int total = o.optInt("total");
                        findCount.setText(total == 0 ? "No matches" : "Page " + o.optInt("page") + " · " + (o.optInt("index") + 1) + " of " + total + (total == 1 ? " page" : " pages"));
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void tap() {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    // On a phone, a tap on the document hides the bar for more reading room, and brings it back.
                    if (tv || findOpen || overlay.showing()) return;
                    bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                }
            });
        }
    }

    /** Keeps the newest 30 opened files for the Recent list. Only real files: a link from another app expires. */
    private void remember() {
        DocSource s = src;
        if (s == null || s.file == null) return;
        String me = s.file.getAbsolutePath();
        StringBuilder b = new StringBuilder(me);
        int kept = 1;
        for (String p : prefs.getString("recent", "").split("\n")) {
            if (p.isEmpty() || p.equals(me) || kept >= 30) continue;
            b.append('\n').append(p);
            kept++;
        }
        prefs.edit().putString("recent", b.toString()).apply();
    }

    // ================================================================== find

    private void openFind() {
        if (!ready || failed) return;
        if ("image".equals(type) || "html".equals(type)) {
            overlay.toast("Find isn't available for this kind of file");
            return;
        }
        findOpen = true;
        bar.setVisibility(View.VISIBLE);
        findBar.setVisibility(View.VISIBLE);
        findCount.setText("");
        findBox.requestFocus();
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && findOpen) imm.showSoftInput(findBox, 0);
            }
        }, 150);
    }

    private void runFind(String q) {
        findQuery = q;
        if (findInPage) {
            if (q.isEmpty()) {
                web.clearMatches();
                findCount.setText("");
            } else {
                web.findAllAsync(q);
            }
        } else {
            findCount.setText(q.isEmpty() ? "" : "Searching…");
            js("V.find(" + JSONObject.quote(q) + ")");
        }
    }

    private void stepFind(int d) {
        if (findQuery.isEmpty()) {
            runFind(findBox.getText().toString().trim());
            return;
        }
        if (findInPage) web.findNext(d > 0);
        else js("V.findStep(" + d + ")");
    }

    private void closeFind() {
        findOpen = false;
        findQuery = "";
        hideKeyboard();
        findBar.setVisibility(View.GONE);
        findBox.setText("");
        web.clearMatches();
        js("V.find('')");
        web.requestFocus();
    }

    // ================================================================== options

    private void menu() {
        if (failed) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (ready) {
            labels.add("Find words");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openFind();
                }
            });
            if (pages > 1) {
                labels.add("Go to page…");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        overlay.prompt("Go to page", "1 to " + pages, "Page number", "", false, "Go", new Overlay.Answer() {
                            @Override
                            public void got(String text) {
                                try {
                                    js("V.goto(" + Integer.parseInt(text.trim()) + ")");
                                } catch (NumberFormatException e) {
                                    overlay.toast("Type a number from 1 to " + pages);
                                }
                            }
                        });
                    }
                });
            }
            if (layouts) {
                labels.add(reading ? "Page layout (as printed)" : "Reading view (fits the screen)");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        reading = !reading;
                        prefs.edit().putBoolean("reading", reading).apply();
                        js("V.layout(" + reading + ")");
                    }
                });
            }
            labels.add(dark ? "Light pages" : "Dark pages");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    dark = !dark;
                    prefs.edit().putBoolean("dark", dark).apply();
                    js("V.dark(" + dark + ")");
                }
            });
            if (tv) {
                labels.add("Zoom in");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        web.zoomIn();
                    }
                });
                labels.add("Zoom out");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        web.zoomOut();
                    }
                });
                if ("sheet".equals(type)) {
                    labels.add("Next sheet");
                    runs.add(new Runnable() {
                        @Override
                        public void run() {
                            js("V.tab(1)");
                        }
                    });
                }
            }
        }
        if (!tv) {
            labels.add("Share");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    send(Intent.ACTION_SEND);
                }
            });
            labels.add("Open in another app");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    send(Intent.ACTION_VIEW);
                }
            });
            if (ready && !"image".equals(type)) {
                labels.add("Print");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        print();
                    }
                });
            }
        }
        if (labels.isEmpty()) return;
        DocSource s = src;
        overlay.menu(s == null ? null : s.name, tv ? "Up and down scroll · left and right change page" : null,
                labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void send(String action) {
        DocSource s = src;
        if (s == null) return;
        Uri u = s.file != null ? FilesProvider.uri(s.file) : s.uri;
        if (u == null) return;
        Intent i = new Intent(action);
        String mime = Docs.mime(s.name);
        if (Intent.ACTION_SEND.equals(action)) {
            i.setType(mime);
            i.putExtra(Intent.EXTRA_STREAM, u);
        } else {
            i.setDataAndType(u, mime);
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, Intent.ACTION_SEND.equals(action) ? "Share " + s.name : "Open " + s.name + " with"));
        } catch (Exception e) {
            overlay.toast("No app on this device can do that");
        }
    }

    private void print() {
        final DocSource s = src;
        PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
        if (s == null || pm == null) {
            overlay.toast("Printing isn't available on this device");
            return;
        }
        try {
            if ("pdf".equals(type)) {
                // A PDF is already print-ready: hand the printer the file itself.
                pm.print(s.name, new PrintDocumentAdapter() {
                    @Override
                    public void onLayout(PrintAttributes oldA, PrintAttributes newA, CancellationSignal cancel, LayoutResultCallback cb, Bundle extras) {
                        cb.onLayoutFinished(new PrintDocumentInfo.Builder(s.name)
                                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                                .setPageCount(pages > 0 ? pages : PrintDocumentInfo.PAGE_COUNT_UNKNOWN).build(), true);
                    }

                    @Override
                    public void onWrite(PageRange[] ranges, ParcelFileDescriptor dest, CancellationSignal cancel, WriteResultCallback cb) {
                        try (InputStream in = s.stream(ViewerActivity.this); OutputStream out = new FileOutputStream(dest.getFileDescriptor())) {
                            byte[] buf = new byte[1 << 16];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                        } catch (Exception e) {
                            cb.onWriteFailed(e.getMessage());
                        }
                    }
                }, null);
            } else {
                pm.print(s.name, web.createPrintDocumentAdapter(s.name), null);
            }
        } catch (Exception e) {
            overlay.toast("Printing isn't available on this device");
        }
    }

    // ================================================================== the remote and keyboards

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (overlay.showing() || findOpen || k == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) js("V.scroll(0.22)");
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) js("V.scroll(-0.22)");
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down) {
                    int d = k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                    js("sheet".equals(type) || zoomSteps > 0 ? "V.pan(" + d + ")" : "V.step(" + d + ")");
                }
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (down) js("V.step(1)");
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_PAGE_UP:
                if (down) js("V.step(-1)");
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                if (down && e.getRepeatCount() == 0) {
                    // Play/Pause steps through three zoom levels and back.
                    if (zoomSteps < 2) {
                        web.zoomIn();
                        zoomSteps++;
                    } else {
                        while (zoomSteps > 0) {
                            web.zoomOut();
                            zoomSteps--;
                        }
                    }
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_MENU:
                if (!tv && k != KeyEvent.KEYCODE_MENU) return super.dispatchKeyEvent(e);
                if (e.getAction() == KeyEvent.ACTION_UP) menu();
                return true;
            default:
                return super.dispatchKeyEvent(e);
        }
    }
}
