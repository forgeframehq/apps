package com.forgeframe.vantaget;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JsResult;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The built-in browser: tabs, history, bookmarks, and the three things that make it a download browser.
 *
 *  1. A page is never replaced by something it did not navigate to itself. A window a page asks for becomes a
 *     new tab, or is blocked if it is a pop-up advert; the page underneath, and any countdown on it, stays.
 *  2. When a site starts a download, Vanta Get takes it, with that site's cookies and the page as referrer.
 *  3. It lives inside the main screen instead of being a screen of its own, so going to look at the downloads
 *     and coming back does not reload anything.
 *
 * What to do with a pop-up is decided in {@link Popups}; visited pages are kept by {@link Pages}.
 */
final class Browser {
    interface Host {
        /** The user wants the list of downloads back. The browser keeps its pages. */
        void showDownloads();
    }

    static final class Tab {
        /** Null while the tab is asleep: it has an address but nothing is loaded until it is looked at. */
        WebView view;
        String url = "", title = "";
        /** The tab that opened this one. Closing this one goes back there. */
        Tab parent;
        boolean loading;
        int progress;
        /** Locked: whatever this page tries to navigate to opens in a new tab instead. */
        boolean locked;
        String lockedUrl = "";
        long lastCrash;
        int crashes;
    }

    /** A window a page asked for, before it is known what it wants to show. */
    private static final class Pending {
        Tab tab, opener;
        boolean linkTapped, decided;
        String href = "";
    }

    private final Activity a;
    private final Overlay overlay;
    private final Host host;
    private final SharedPreferences prefs;
    private final Pages pages;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Tab> tabs = new ArrayList<>();
    private final Map<Tab, Pending> pending = new HashMap<>();
    private Tab current;

    private final LinearLayout layer;
    private final FrameLayout stage;
    private final EditText address;
    private final ProgressBar bar;
    private final TextView reload, backBtn, forwardBtn, tabsBtn;
    private final LinearLayout blockedBar, lockBar;
    private final TextView blockedText;
    private final ScrollView start;
    private final LinearLayout startBox;

    private LinearLayout panel;
    private TextView panelTitle, panelClear;
    private EditText panelSearch;
    private boolean panelIsHistory;
    private List<Pages.Entry> panelRows = new ArrayList<>();
    private final PanelRows panelAdapter = new PanelRows();

    private String blockedUrl = "";
    private Tab blockedFrom;
    private int blockedCount;
    private final Runnable hideBlocked = new Runnable() {
        @Override
        public void run() {
            blockedCount = 0;
            blockedBar.setVisibility(View.GONE);
        }
    };

    Browser(Activity activity, Overlay overlay, Host host) {
        this.a = activity;
        this.overlay = overlay;
        this.host = host;
        this.prefs = App.prefs;
        this.pages = new Pages(new File(activity.getFilesDir(), "browser"));

        layer = new LinearLayout(a);
        layer.setOrientation(LinearLayout.VERTICAL);
        layer.setBackgroundColor(Ui.BG);
        layer.setClickable(true); // touches must not fall through to the list underneath

        // ---- address row
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(10), dp(8), dp(4), dp(6));
        address = new EditText(a);
        address.setSingleLine(true);
        address.setHint("Search or type a web address");
        address.setTextColor(Ui.TEXT);
        address.setHintTextColor(Ui.DIM);
        address.setTextSize(14);
        address.setSelectAllOnFocus(true);
        address.setBackground(Ui.round(a, Ui.CARD, 12));
        address.setPadding(dp(14), dp(10), dp(14), dp(10));
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                go(address.getText().toString().trim());
                return true;
            }
        });
        top.addView(address, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        reload = glyph("↻", 20, "Reload", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (current == null || current.view == null) return;
                if (current.loading) current.view.stopLoading();
                else current.view.reload();
            }
        });
        top.addView(reload, new LinearLayout.LayoutParams(dp(44), dp(44)));
        layer.addView(top);

        bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setVisibility(View.INVISIBLE);
        layer.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        // ---- the pages
        stage = new FrameLayout(a);
        start = new ScrollView(a);
        start.setBackgroundColor(Ui.BG);
        startBox = new LinearLayout(a);
        startBox.setOrientation(LinearLayout.VERTICAL);
        startBox.setPadding(dp(18), dp(20), dp(18), dp(24));
        start.addView(startBox, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        stage.addView(start, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layer.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // ---- notices
        lockBar = notice("This page is locked: its links open in new tabs", "Unlock", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (current != null) current.locked = false;
                sync();
            }
        });
        layer.addView(lockBar);
        blockedBar = notice("", "Open it", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ui.removeCallbacks(hideBlocked);
                hideBlocked.run();
                if (!blockedUrl.isEmpty()) openTab(blockedUrl, blockedFrom, blockedFrom == null ? "" : blockedFrom.url, true);
            }
        });
        blockedText = (TextView) blockedBar.getChildAt(0);
        layer.addView(blockedBar);

        // ---- bottom row
        LinearLayout bottom = new LinearLayout(a);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(4), dp(4), dp(8), dp(8));
        backBtn = glyph("‹", 28, "Back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (current != null && current.view != null && current.view.canGoBack()) current.view.goBack();
                else if (current != null && current.parent != null && tabs.contains(current.parent)) closeTab(current);
            }
        });
        forwardBtn = glyph("›", 28, "Forward", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (current != null && current.view != null && current.view.canGoForward()) current.view.goForward();
            }
        });
        TextView plus = glyph("+", 26, "New tab", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                newTab();
            }
        });
        tabsBtn = glyph("1", 14, "Tabs", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tabsSheet();
            }
        });
        tabsBtn.setBackground(Ui.pressable(a, Ui.CARD, Ui.CARD_HI, 10));
        tabsBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TextView more = glyph("⋮", 24, "Browser menu", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                menu();
            }
        });
        for (TextView b : new TextView[]{backBtn, forwardBtn, plus, tabsBtn, more}) {
            boolean square = b == tabsBtn; // the tab counter is drawn as a small box, like the tab button in other browsers
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(square ? 30 : 46), dp(square ? 30 : 46));
            if (square) lp.setMargins(dp(8), 0, dp(8), 0);
            bottom.addView(b, lp);
        }
        bottom.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        TextView downloads = Ui.secondary(a, "Downloads", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                leave();
            }
        });
        downloads.setTextSize(14);
        downloads.setMinHeight(dp(42));
        downloads.setMinimumHeight(dp(42));
        bottom.addView(downloads);
        layer.addView(bottom);

        restoreTabs();
    }

    View view() {
        return layer;
    }

    // ================================================================== small helpers

    private int dp(float v) {
        return Ui.dp(a, v);
    }

    private TextView glyph(String g, float sp, String label, View.OnClickListener l) {
        TextView t = Ui.text(a, g, sp, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.pressable(a, 0x00000000, Ui.CARD_HI, 24));
        t.setClickable(true);
        t.setFocusable(true);
        t.setContentDescription(label);
        t.setOnClickListener(l);
        return t;
    }

    /** A one-line strip with a message and one action, hidden until needed. */
    private LinearLayout notice(String text, String action, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(Ui.CARD_HI);
        row.setPadding(dp(16), dp(4), dp(8), dp(4));
        TextView t = Ui.line(a, text, 13, Ui.TEXT, false);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView b = Ui.text(a, action, 13, Ui.ACCENT_SOFT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setMinHeight(dp(40));
        b.setBackground(Ui.pressable(a, 0x00000000, Ui.CARD, 12));
        b.setClickable(true);
        b.setFocusable(true);
        b.setContentDescription(action);
        b.setOnClickListener(l);
        row.addView(b);
        row.setVisibility(View.GONE);
        return row;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(layer.getWindowToken(), 0);
        address.clearFocus();
    }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("link", text));
        overlay.toast("Link copied");
    }

    private String userAgent() {
        for (Tab t : tabs) if (t.view != null) return t.view.getSettings().getUserAgentString();
        return "";
    }

    // ================================================================== tabs

    private void restoreTabs() {
        String saved = prefs.getString("tabs", "");
        for (String line : saved.split("\n")) {
            String[] p = line.split("\t", 2);
            if (p[0].isEmpty() || !Popups.isWeb(p[0])) continue;
            Tab t = new Tab();
            t.url = p[0];
            t.title = p.length > 1 ? p[1] : "";
            tabs.add(t);
        }
        if (tabs.isEmpty()) tabs.add(new Tab());
        int at = Math.max(0, Math.min(tabs.size() - 1, prefs.getInt("tabAt", 0)));
        select(tabs.get(at));
    }

    /** Remembers which pages are open, so they come back if Android closes the app. */
    private void saveTabs() {
        StringBuilder b = new StringBuilder();
        int at = 0, n = 0;
        for (Tab t : tabs) {
            if (t.url.isEmpty()) continue;
            if (t == current) at = n;
            b.append(t.url).append('\t').append(t.title.replace('\t', ' ').replace('\n', ' ')).append('\n');
            n++;
        }
        prefs.edit().putString("tabs", b.toString()).putInt("tabAt", at).apply();
    }

    private WebView make(final Tab t) {
        final WebView w = new WebView(a);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        // Windows that pages ask for come to onCreateWindow below, where they become tabs or are blocked.
        // With this off, WebView loads them over the page that asked, which is how a countdown gets lost.
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false); // without a tap, a page can't open a window at all
        // Sites treat an in-app browser differently; present as ordinary mobile Chrome.
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replaceAll("Version/\\d+\\.\\d+ ", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        // Keep the page's process important even while it is out of sight, so a countdown is not killed
        // while the downloads list or another tab is in front.
        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        w.setWebViewClient(new PageEvents(t));
        w.setWebChromeClient(new WindowEvents(t));
        w.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String disposition, String mime, long length) {
                downloadStarted(t, url, userAgent, disposition, length);
            }
        });
        w.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                return pressed(t);
            }
        });
        w.setVisibility(View.GONE);
        stage.addView(w, stage.indexOfChild(start), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return w;
    }

    private void drop(Tab t) {
        if (t.view == null) return;
        WebView w = t.view;
        t.view = null;
        t.loading = false;
        stage.removeView(w);
        w.destroy();
    }

    /** Brings a tab to the front. A sleeping tab loads its page now. */
    private void select(Tab t) {
        if (blockedFrom != null && blockedFrom != t) {
            // The "blocked a pop-up" notice belongs to the page that tried it.
            ui.removeCallbacks(hideBlocked);
            hideBlocked.run();
        }
        current = t;
        if (t.view == null && !t.url.isEmpty()) {
            t.view = make(t);
            t.view.loadUrl(t.url);
        }
        for (Tab x : tabs) {
            if (x.view == null) continue;
            x.view.setVisibility(x == t ? View.VISIBLE : View.GONE);
            // A tab out of sight stops playing sound and video. Its scripts keep running, so countdowns carry on.
            if (x == t) x.view.onResume();
            else x.view.onPause();
        }
        boolean blank = t.view == null;
        start.setVisibility(blank ? View.VISIBLE : View.GONE);
        if (blank) fillStart();
        sync();
        saveTabs();
    }

    void newTab() {
        closePanel();
        Tab t = new Tab();
        tabs.add(t);
        select(t);
        address.setText("");
        address.requestFocus();
        InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(address, 0);
    }

    /** Opens an address in a tab of its own, next to the tab it came from. */
    Tab openTab(String url, Tab from, String referrer, boolean inFront) {
        closePanel();
        Tab t = new Tab();
        t.parent = from;
        int at = from == null ? -1 : tabs.indexOf(from);
        if (at >= 0) tabs.add(at + 1, t);
        else tabs.add(t);
        t.view = make(t);
        if (referrer != null && !referrer.isEmpty()) {
            Map<String, String> h = new HashMap<>();
            h.put("Referer", referrer);
            t.view.loadUrl(url, h);
        } else {
            t.view.loadUrl(url);
        }
        if (inFront) {
            select(t);
        } else {
            sync();
            overlay.toast("Opened in a new tab");
        }
        return t;
    }

    /** Shows an address the app wants looked at: in the current tab if that is empty, otherwise in a new one. */
    void show(String url) {
        if (url == null || url.isEmpty()) return;
        closePanel();
        if (current != null && current.view == null && current.url.isEmpty()) {
            current.view = make(current);
            current.view.loadUrl(url);
            select(current);
        } else {
            openTab(url, null, "", true);
        }
    }

    private void closeTab(Tab t) {
        int at = tabs.indexOf(t);
        if (at < 0) return;
        drop(t);
        tabs.remove(t);
        pending.remove(t);
        for (Tab x : tabs) if (x.parent == t) x.parent = t.parent;
        if (tabs.isEmpty()) tabs.add(new Tab());
        if (current == t) {
            Tab next = t.parent != null && tabs.contains(t.parent) ? t.parent : tabs.get(Math.min(at, tabs.size() - 1));
            select(next);
        } else {
            sync();
            saveTabs();
        }
    }

    /** Puts the address bar, the buttons and the notices in line with the tab in front. */
    private void sync() {
        Tab t = current;
        if (t == null) return;
        if (!address.hasFocus()) address.setText(t.url);
        reload.setText(t.loading ? "✕" : "↻");
        reload.setContentDescription(t.loading ? "Stop loading" : "Reload");
        bar.setVisibility(t.loading ? View.VISIBLE : View.INVISIBLE);
        bar.setProgress(t.progress);
        boolean canBack = (t.view != null && t.view.canGoBack()) || (t.parent != null && tabs.contains(t.parent));
        backBtn.setAlpha(canBack ? 1f : 0.35f);
        forwardBtn.setAlpha(t.view != null && t.view.canGoForward() ? 1f : 0.35f);
        tabsBtn.setText(String.valueOf(tabs.size()));
        tabsBtn.setContentDescription(Ui.count(tabs.size(), "tab", "tabs") + " open");
        lockBar.setVisibility(t.locked ? View.VISIBLE : View.GONE);
    }

    private void go(String text) {
        if (text.isEmpty() || current == null) return;
        String url;
        if (text.matches("(?i)^https?://.*")) url = text;
        else if (!text.contains(" ") && text.contains(".")) url = "https://" + text;
        else url = "https://www.google.com/search?q=" + Uri.encode(text);
        hideKeyboard();
        closePanel();
        Tab t = current;
        t.locked = false;
        if (t.view == null) {
            t.view = make(t);
            t.view.loadUrl(url);
            select(t);
        } else {
            t.view.loadUrl(url);
        }
        t.view.requestFocus();
    }

    /** Back button. False means there was nothing to go back to and the browser should step aside. */
    boolean back() {
        if (panel != null && panel.getVisibility() == View.VISIBLE) {
            closePanel();
            return true;
        }
        Tab t = current;
        if (t == null) return false;
        if (t.view != null && t.view.canGoBack()) {
            t.view.goBack();
            return true;
        }
        if (t.parent != null && tabs.contains(t.parent)) {
            closeTab(t); // a tab another page opened: closing it lands back on that page, exactly as it was
            return true;
        }
        return false;
    }

    private void leave() {
        hideKeyboard();
        closePanel();
        host.showDownloads();
    }

    /** The browser went out of sight (the downloads list is in front, or the app is in the background). */
    void hidden() {
        pages.flush();
        saveTabs();
        CookieManager.getInstance().flush();
        for (Tab t : tabs) if (t.view != null) t.view.onPause(); // silences video and sound; scripts and countdowns go on
    }

    /** The browser is in front again. */
    void shown() {
        if (current != null && current.view != null) current.view.onResume();
        if (current != null && current.view == null && current.url.isEmpty()) fillStart();
        sync();
    }

    void destroy() {
        pages.flush();
        saveTabs();
        CookieManager.getInstance().flush();
        for (Tab t : new ArrayList<>(tabs)) drop(t);
        for (Pending p : new ArrayList<>(pending.values())) drop(p.tab);
        pending.clear();
    }

    // ================================================================== what pages do

    private final class PageEvents extends WebViewClient {
        private final Tab t;

        PageEvents(Tab t) {
            this.t = t;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String url = String.valueOf(request.getUrl());
            Pending p = pending.get(t);
            if (p != null && !p.decided) {
                if (url.startsWith("about:")) return false; // an empty window the page will fill in a moment: keep waiting
                return decide(p, url);
            }
            // Only web pages load here. Links that try to launch other apps (intent:, market:) are ignored.
            if (!Popups.isWeb(url)) return true;
            if (t.locked && request.isForMainFrame() && !request.isRedirect()) {
                // A locked page stays put. Where it wanted to go opens beside it instead.
                Log.add("BROWSER locked page tried to go to " + Log.where(url));
                openTab(url, t, t.url, true);
                return true;
            }
            return false;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            Pending p = pending.get(t);
            if (p != null && !p.decided) {
                // Normally decided in shouldOverrideUrlLoading; this catches a window that got as far as loading.
                if (!Popups.isWeb(url)) return;
                if (decide(p, url)) {
                    view.stopLoading();
                    return;
                }
            }
            if (t.locked && !Popups.same(url, t.lockedUrl)) t.locked = false; // the user took this tab somewhere else
            t.loading = true;
            t.progress = 5;
            if (t == current) {
                sync();
                if (!address.hasFocus() && Popups.isWeb(url)) address.setText(url);
            }
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            if (pending.containsKey(t) || !Popups.isWeb(url)) return;
            t.url = url;
            if (!isReload) pages.visited(url, nz(view.getTitle()));
            if (t == current) sync();
            saveTabs();
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (pending.containsKey(t)) return;
            t.loading = false;
            String at = nz(view.getUrl());
            if (Popups.isWeb(at)) t.url = at;
            t.title = nz(view.getTitle());
            pages.retitle(t.url, t.title);
            if (t == current) sync();
            saveTabs();
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // The page's own process died, usually a heavy page running out of memory. Unhandled, Android
            // closes the whole app. Here only the page is lost, and it is loaded again.
            Log.add("BROWSER page process died, crashed=" + detail.didCrash() + " at " + Log.where(t.url));
            Pending p = pending.remove(t);
            if (p != null) p.decided = true;
            drop(t);
            if (!tabs.contains(t)) return true;
            long now = System.currentTimeMillis();
            t.crashes = now - t.lastCrash < 60000 ? t.crashes + 1 : 1;
            t.lastCrash = now;
            if (t != current) return true; // it reloads when it is next looked at
            if (t.crashes >= 3) {
                t.url = "";
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (tabs.contains(t) && t == current) select(t);
                        overlay.message("This page keeps stopping", "It uses more memory than this phone can give it. Try the same download from another site.");
                    }
                });
            } else {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (tabs.contains(t) && t == current) {
                            select(t);
                            overlay.toast("The page ran out of memory and was loaded again");
                        }
                    }
                });
            }
            return true;
        }
    }

    private final class WindowEvents extends WebChromeClient {
        private final Tab t;

        WindowEvents(Tab t) {
            this.t = t;
        }

        @Override
        public void onProgressChanged(WebView view, int progress) {
            t.progress = progress;
            if (t == current) bar.setProgress(progress);
        }

        @Override
        public void onReceivedTitle(WebView view, String title) {
            if (pending.containsKey(t)) return;
            t.title = nz(title);
            pages.retitle(nz(view.getUrl()), t.title);
        }

        /**
         * A page wants a new window. It gets one, out of sight, so the page cannot tell it apart from a
         * browser that allows pop-ups (pages that notice a blocked pop-up often send the whole tab to the
         * advert instead). What the window turns out to want decides whether anyone ever sees it.
         */
        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
            final Pending p = new Pending();
            p.opener = t;
            WebView.HitTestResult hit = view.getHitTestResult();
            int type = hit == null ? WebView.HitTestResult.UNKNOWN_TYPE : hit.getType();
            p.linkTapped = type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE;
            if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) p.href = nz(hit.getExtra());
            if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                // For a picture inside a link the address has to be asked for; it arrives a moment later.
                view.requestFocusNodeHref(new Handler(Looper.getMainLooper()) {
                    @Override
                    public void handleMessage(Message m) {
                        String url = m.getData() == null ? null : m.getData().getString("url");
                        if (url != null && !p.decided) p.href = url;
                    }
                }.obtainMessage());
            }
            final Tab pop = new Tab();
            pop.parent = t;
            p.tab = pop;
            pending.put(pop, p);
            pop.view = make(pop);
            ((WebView.WebViewTransport) resultMsg.obj).setWebView(pop.view);
            resultMsg.sendToTarget();
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (p.decided) return; // a window that never asked for anything is simply let go
                    p.decided = true;
                    pending.remove(pop);
                    drop(pop);
                }
            }, 8000);
            return true;
        }

        @Override
        public void onCloseWindow(WebView window) {
            for (Tab x : new ArrayList<>(tabs)) {
                if (x.view == window && tabs.size() > 1) closeTab(x);
            }
        }

        @Override
        public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
            result.confirm(); // no "are you sure you want to leave?" boxes: advert pages use them as a trap
            return true;
        }
    }

    /** Settles what a requested window becomes. True means its navigation must not go ahead. */
    private boolean decide(final Pending p, String url) {
        p.decided = true;
        pending.remove(p.tab);
        int verdict = Popups.decide(url, p.opener.url, p.linkTapped ? p.href : "", prefs.getBoolean("blockPopups", true));
        Log.add("BROWSER window asked for " + Log.where(url) + " from " + Log.where(p.opener.url) + " tappedLink=" + p.linkTapped
                + " -> " + (verdict == Popups.TAB ? "new tab" : verdict == Popups.BLOCK ? "blocked" : verdict == Popups.FILE ? "file" : "ignored"));
        if (verdict == Popups.TAB) {
            int at = tabs.indexOf(p.opener);
            tabs.add(at >= 0 ? at + 1 : tabs.size(), p.tab);
            select(p.tab);
            return false;
        }
        final Tab gone = p.tab;
        ui.post(new Runnable() { // not from inside the window's own callback
            @Override
            public void run() {
                drop(gone);
            }
        });
        if (verdict == Popups.FILE) offer(url, userAgent(), null, -1, p.opener.url);
        else if (verdict == Popups.BLOCK) blocked(url, p.opener);
        return true;
    }

    private void blocked(String url, Tab from) {
        blockedUrl = url;
        blockedFrom = from;
        blockedCount++;
        blockedText.setText(blockedCount == 1 ? "Blocked a pop-up" : "Blocked " + blockedCount + " pop-ups");
        blockedBar.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideBlocked);
        ui.postDelayed(hideBlocked, 12000);
    }

    // ================================================================== downloads

    private void downloadStarted(final Tab t, String url, String userAgent, String disposition, long length) {
        String from = !t.url.isEmpty() ? t.url : t.parent != null ? t.parent.url : "";
        Pending p = pending.remove(t);
        if (p != null) {
            // A requested window that turned out to be a file: there is nothing to show.
            p.decided = true;
            ui.post(new Runnable() {
                @Override
                public void run() {
                    drop(t);
                }
            });
        } else if (t.url.isEmpty() && tabs.contains(t) && (t.parent != null || tabs.size() > 1)) {
            // A tab whose only purpose was this download would be left as an empty page.
            ui.post(new Runnable() {
                @Override
                public void run() {
                    closeTab(t);
                }
            });
        }
        // The navigation became a download, so the page that was showing is still the page that is showing.
        t.loading = false;
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (current != null) sync();
            }
        });
        offer(url, userAgent, disposition, length, from);
    }

    private void offer(final String url, final String userAgent, String disposition, long length, final String referrer) {
        Log.add("BROWSER download: " + Log.where(url) + " length=" + length + " disposition=" + disposition + " from " + Log.where(referrer));
        if (!Popups.isWeb(url)) {
            overlay.message("This download can't be taken over", "The site builds the file inside the page instead of linking to it, so there is no address to download from.");
            return;
        }
        final String cookie = CookieManager.getInstance().getCookie(url);
        String name = Http.fileName(disposition, Uri.parse(url).getPath());
        overlay.confirm("Download " + name + "?", (length > 0 ? Manager.size(length) + " · " : "") + "It will be saved to your Download folder.",
                "Download", false, new Runnable() {
                    @Override
                    public void run() {
                        MainActivity.askPermissions(a);
                        App.add(url, cookie, referrer, userAgent);
                        overlay.toast("Added. Tap Downloads to watch it.");
                    }
                });
    }

    // ================================================================== long press on a link or picture

    private boolean pressed(final Tab t) {
        if (t.view == null) return false;
        WebView.HitTestResult hit = t.view.getHitTestResult();
        if (hit == null) return false;
        int type = hit.getType();
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            linkMenu(t, nz(hit.getExtra()), "");
            return true;
        }
        if (type == WebView.HitTestResult.IMAGE_TYPE) {
            linkMenu(t, "", nz(hit.getExtra()));
            return true;
        }
        if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            final String picture = nz(hit.getExtra());
            t.view.requestFocusNodeHref(new Handler(Looper.getMainLooper()) {
                @Override
                public void handleMessage(Message m) {
                    String url = m.getData() == null ? null : m.getData().getString("url");
                    linkMenu(t, nz(url), picture);
                }
            }.obtainMessage());
            return true;
        }
        return false; // plain text: let the usual select-and-copy happen
    }

    private void linkMenu(final Tab t, final String link, final String picture) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (Popups.isWeb(link)) {
            labels.add("Open in a new tab");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openTab(link, t, t.url, true);
                }
            });
            labels.add("Open in a new tab behind this one");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openTab(link, t, t.url, false);
                }
            });
            labels.add("Download this link with Vanta Get");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    offer(link, userAgent(), null, -1, t.url);
                }
            });
            labels.add("Copy the link");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    copy(link);
                }
            });
        }
        if (Popups.isWeb(picture)) {
            labels.add("Download the picture");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    offer(picture, userAgent(), null, -1, t.url);
                }
            });
        }
        if (labels.isEmpty()) return;
        overlay.menu(null, Popups.isWeb(link) ? link : picture, labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    // ================================================================== menu, tabs sheet

    private void menu() {
        final Tab t = current;
        if (t == null) return;
        hideKeyboard();
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        labels.add("New tab");
        runs.add(new Runnable() {
            @Override
            public void run() {
                newTab();
            }
        });
        labels.add("History");
        runs.add(new Runnable() {
            @Override
            public void run() {
                openPanel(true);
            }
        });
        labels.add("Bookmarks");
        runs.add(new Runnable() {
            @Override
            public void run() {
                openPanel(false);
            }
        });
        final boolean page = Popups.isWeb(t.url);
        if (page) {
            final boolean marked = pages.bookmarked(t.url);
            labels.add(marked ? "Remove this page from bookmarks" : "Bookmark this page");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    if (marked) pages.unbookmark(t.url);
                    else pages.bookmark(t.url, t.title);
                    overlay.toast(marked ? "Bookmark removed" : "Bookmarked");
                }
            });
            labels.add(t.locked ? "Unlock this page" : "Lock this page (its links open in new tabs)");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    t.locked = !t.locked;
                    t.lockedUrl = t.url;
                    sync();
                    if (t.locked) overlay.toast("Locked. This page and its countdown stay, whatever it opens.");
                }
            });
            labels.add("Copy this page's link");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    copy(t.url);
                }
            });
            labels.add("Open this page in another browser");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    try {
                        a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_VIEW, Uri.parse(t.url)), "Open with"));
                    } catch (Exception e) {
                        overlay.toast("No other browser found");
                    }
                }
            });
        }
        final boolean block = prefs.getBoolean("blockPopups", true);
        labels.add(block ? "Pop-up adverts: blocked" : "Pop-up adverts: allowed (open as tabs)");
        runs.add(new Runnable() {
            @Override
            public void run() {
                prefs.edit().putBoolean("blockPopups", !block).apply();
                overlay.toast(block ? "Pop-ups will open as new tabs" : "Pop-up adverts will be blocked");
            }
        });
        labels.add("Clear history, cookies and saved site data");
        runs.add(new Runnable() {
            @Override
            public void run() {
                overlay.confirm("Clear everything the browser remembers?", "History, cookies and saved site data are deleted. You will be signed out of sites. Bookmarks and open tabs stay.",
                        "Clear", true, new Runnable() {
                            @Override
                            public void run() {
                                pages.clearHistory();
                                CookieManager.getInstance().removeAllCookies(null);
                                WebStorage.getInstance().deleteAllData();
                                for (Tab x : tabs) if (x.view != null) x.view.clearCache(true);
                                if (current != null && current.view == null) fillStart();
                                overlay.toast("Cleared");
                            }
                        });
            }
        });
        overlay.menu(null, null, labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void tabsSheet() {
        hideKeyboard();
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        for (final Tab t : tabs) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.pressable(a, t == current ? Ui.CARD_HI : 0x00000000, Ui.CARD_HI, 12));
            row.setPadding(dp(12), dp(6), 0, dp(6));
            row.setClickable(true);
            row.setFocusable(true);
            String name = !t.title.isEmpty() ? t.title : !t.url.isEmpty() ? Popups.host(t.url) : "New tab";
            row.setContentDescription("Go to tab " + name);
            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(Ui.line(a, name, 15, Ui.TEXT, t == current));
            TextView sub = Ui.line(a, t.url.isEmpty() ? "Nothing open yet" : t.url, 12, Ui.DIM, false);
            sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            texts.addView(sub);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    overlay.close();
                    closePanel();
                    select(t);
                }
            });
            TextView x = glyph("✕", 15, "Close tab " + name, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    overlay.close();
                    closeTab(t);
                    if (tabs.size() > 1) tabsSheet();
                }
            });
            x.setTextColor(Ui.DIM);
            row.addView(x, new LinearLayout.LayoutParams(dp(46), dp(46)));
            box.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        box.addView(Ui.primary(a, "New tab", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                overlay.close();
                newTab();
            }
        }), lp);
        overlay.custom(Ui.count(tabs.size(), "tab", "tabs") + " open", null, box);
    }

    // ================================================================== the page a new tab shows

    private void fillStart() {
        startBox.removeAllViews();
        startBox.addView(Ui.text(a, "Vanta Get browser", 22, Ui.TEXT, true));
        TextView how = Ui.text(a, "Use a site as you normally would. When it starts a download, Vanta Get takes it over. "
                + "Pop-up adverts are blocked without touching the page you are on, so a finished countdown stays finished.", 14, Ui.DIM, false);
        how.setLineSpacing(dp(3), 1f);
        how.setPadding(0, dp(8), 0, dp(6));
        startBox.addView(how);
        section("Bookmarks", pages.bookmarks("", 6));
        section("Recently visited", pages.history("", 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(18);
        startBox.addView(Ui.secondary(a, "All history", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPanel(true);
            }
        }), lp);
    }

    private void section(String name, List<Pages.Entry> rows) {
        if (rows.isEmpty()) return;
        TextView head = Ui.text(a, name, 13, Ui.ACCENT_SOFT, true);
        head.setPadding(0, dp(18), 0, dp(4));
        startBox.addView(head);
        for (final Pages.Entry e : rows) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            row.setBackground(Ui.pressable(a, 0x00000000, Ui.CARD_HI, 12));
            row.setClickable(true);
            row.setFocusable(true);
            String title = e.title.isEmpty() ? Popups.host(e.url) : e.title;
            row.setContentDescription("Open " + title);
            row.addView(Ui.line(a, title, 15, Ui.TEXT, false));
            TextView sub = Ui.line(a, e.url, 12, Ui.DIM, false);
            sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            row.addView(sub);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    go(e.url);
                }
            });
            startBox.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    // ================================================================== history and bookmarks

    private void buildPanel() {
        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Ui.BG);
        panel.setClickable(true);
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(4), dp(8), dp(4));
        head.addView(glyph("‹", 28, "Close", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePanel();
            }
        }), new LinearLayout.LayoutParams(dp(46), dp(46)));
        panelTitle = Ui.line(a, "", 19, Ui.TEXT, true);
        head.addView(panelTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panelClear = Ui.text(a, "Clear all", 13, Ui.DANGER, true);
        panelClear.setGravity(Gravity.CENTER);
        panelClear.setPadding(dp(12), 0, dp(12), 0);
        panelClear.setMinHeight(dp(42));
        panelClear.setBackground(Ui.pressable(a, 0x00000000, Ui.CARD_HI, 12));
        panelClear.setClickable(true);
        panelClear.setFocusable(true);
        panelClear.setContentDescription("Clear all history");
        panelClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                overlay.confirm("Clear all history?", "The list of pages you visited is deleted. Bookmarks and open tabs stay.", "Clear", true, new Runnable() {
                    @Override
                    public void run() {
                        pages.clearHistory();
                        fillPanel();
                    }
                });
            }
        });
        head.addView(panelClear);
        panel.addView(head);

        panelSearch = new EditText(a);
        panelSearch.setSingleLine(true);
        panelSearch.setTextColor(Ui.TEXT);
        panelSearch.setHintTextColor(Ui.DIM);
        panelSearch.setTextSize(15);
        panelSearch.setBackground(Ui.round(a, Ui.CARD, 12));
        panelSearch.setPadding(dp(14), dp(10), dp(14), dp(10));
        panelSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                fillPanel();
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.setMargins(dp(14), dp(2), dp(14), dp(8));
        panel.addView(panelSearch, sp);

        ListView list = new ListView(a);
        list.setDivider(null);
        list.setSelector(Ui.round(a, Ui.CARD, 0));
        list.setAdapter(panelAdapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos >= panelRows.size()) return;
                String url = panelRows.get(pos).url;
                closePanel();
                // Never over a page that is open: a lost link is looked up without losing the page you are on.
                if (current != null && current.view == null && current.url.isEmpty()) go(url);
                else openTab(url, null, "", true);
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < panelRows.size()) rowMenu(panelRows.get(pos));
                return true;
            }
        });
        panel.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        panel.setVisibility(View.GONE);
        stage.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void openPanel(boolean history) {
        hideKeyboard();
        if (panel == null) buildPanel();
        panelIsHistory = history;
        panelTitle.setText(history ? "History" : "Bookmarks");
        panelClear.setVisibility(history ? View.VISIBLE : View.GONE);
        panelSearch.setHint(history ? "Search the pages you visited" : "Search bookmarks");
        panelSearch.setText("");
        fillPanel();
        panel.setVisibility(View.VISIBLE);
        panel.bringToFront();
    }

    private void closePanel() {
        if (panel == null || panel.getVisibility() != View.VISIBLE) return;
        InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(layer.getWindowToken(), 0);
        panel.setVisibility(View.GONE);
        if (current != null && current.view == null) fillStart();
    }

    private void fillPanel() {
        String q = panelSearch.getText().toString();
        panelRows = panelIsHistory ? pages.history(q, 500) : pages.bookmarks(q, 500);
        panelAdapter.notifyDataSetChanged();
    }

    private void rowMenu(final Pages.Entry e) {
        overlay.menu(e.title.isEmpty() ? Popups.host(e.url) : e.title, e.url,
                new String[]{"Open in a new tab", "Copy the link", panelIsHistory ? "Delete from history" : "Delete this bookmark"},
                new Runnable[]{new Runnable() {
                    @Override
                    public void run() {
                        closePanel();
                        openTab(e.url, null, "", true);
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        copy(e.url);
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        if (panelIsHistory) pages.forget(e);
                        else pages.unbookmark(e.url);
                        fillPanel();
                    }
                }});
    }

    private final class PanelRows extends BaseAdapter {
        private final SimpleDateFormat when = new SimpleDateFormat("d MMM, HH:mm", Locale.getDefault());

        @Override
        public int getCount() {
            return panelRows.size();
        }

        @Override
        public Object getItem(int position) {
            return panelRows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            LinearLayout row = (LinearLayout) convert;
            if (row == null) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(18), dp(10), dp(18), dp(10));
                row.setMinimumHeight(dp(60));
                row.addView(Ui.line(a, "", 15, Ui.TEXT, false));
                TextView sub = Ui.line(a, "", 12, Ui.DIM, false);
                sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                row.addView(sub);
            }
            Pages.Entry e = panelRows.get(position);
            String title = e.title.isEmpty() ? Popups.host(e.url) : e.title;
            ((TextView) row.getChildAt(0)).setText(title);
            ((TextView) row.getChildAt(1)).setText((panelIsHistory ? when.format(new Date(e.time)) + " · " : "") + e.url);
            row.setContentDescription(title);
            return row;
        }
    }
}
