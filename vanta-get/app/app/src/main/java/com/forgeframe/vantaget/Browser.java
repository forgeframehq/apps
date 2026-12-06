package com.forgeframe.vantaget;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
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
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PermissionDelegate;
import org.mozilla.geckoview.GeckoSession.PromptDelegate;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.SlowScriptResponse;
import org.mozilla.geckoview.StorageController;
import org.mozilla.geckoview.WebRequestError;
import org.mozilla.geckoview.WebResponse;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The browser: tabs, history, bookmarks, and the three things that make it a download browser.
 *
 *  1. A page is never replaced by something it did not navigate to itself. A window a page asks for becomes a
 *     new tab, or is blocked if it is a pop-up advert; the page underneath, and any countdown on it, stays.
 *  2. When a site starts a download, Vanta Get takes it over.
 *  3. It lives inside the main screen instead of being a screen of its own, so going to look at the downloads
 *     and coming back does not reload anything.
 *
 * Pages are drawn by Firefox's engine (GeckoView), which travels inside the app: one {@link GeckoSession} per
 * tab, shown one at a time in a single {@link GeckoView}. The engine leaves a good deal to the app that a
 * system WebView does by itself (message boxes, drop-down lists, error pages, what happens when a page's
 * process dies); all of that is here.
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
        GeckoSession session;
        String url = "", title = "";
        /** The tab that opened this one. Closing this one goes back there. */
        Tab parent;
        boolean loading, canBack, canForward, fullscreen;
        int progress;
        /** How many pages have actually appeared in this tab. None means it only ever carried a download. */
        int pages;
        /** Locked: whatever this page tries to navigate to opens in a new tab instead. */
        boolean locked;
        /** The engine's own record of the tab (its back and forward pages, how far down it was scrolled). */
        String state;
        long lastCrash, dialogAt;
        int crashes, dialogs, slow;
        boolean quiet;
    }

    private final Activity a;
    private final Overlay overlay;
    private final Host host;
    private final SharedPreferences prefs;
    private final Pages pages;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Tab> tabs = new ArrayList<>();
    /** Windows that pages asked for and nobody is shown: blocked pop-ups, and empty windows not yet judged. */
    private final List<GeckoSession> decoys = new ArrayList<>();
    private Tab current;
    /** True while the browser is the thing on screen. */
    private boolean showing;

    private final GeckoRuntime runtime;
    private final GeckoView page;
    private final LinearLayout layer, top, bottom;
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
        this.runtime = App.runtime();

        layer = new LinearLayout(a);
        layer.setOrientation(LinearLayout.VERTICAL);
        layer.setBackgroundColor(Ui.BG);
        layer.setClickable(true); // touches must not fall through to the list underneath

        // ---- address row
        top = new LinearLayout(a);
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
                reloadOrStop();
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
        page = new GeckoView(a);
        page.coverUntilFirstPaint(Ui.BG);
        stage.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
        bottom = new LinearLayout(a);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(4), dp(4), dp(8), dp(8));
        backBtn = glyph("‹", 28, "Back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepBack();
            }
        });
        forwardBtn = glyph("›", 28, "Forward", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepForward();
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
        return GeckoSession.getDefaultUserAgent();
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
        int at = Math.max(0, Math.min(tabs.size() - 1, prefs.getInt("tabAt", 0)));
        if (tabs.isEmpty() || prefs.getBoolean("starting", false)) {
            // Either nothing was open, or the app went away last time while it was bringing a page back. That page
            // is not loaded again by itself, so one bad page cannot stop the app from opening.
            boolean bad = !tabs.isEmpty();
            Tab blank = new Tab();
            tabs.add(blank);
            select(blank);
            if (bad) overlay.toast("The app closed while a page was loading, so that page was not reopened. It is still in your tabs.");
        } else {
            prefs.edit().putBoolean("starting", true).apply();
            select(tabs.get(at));
        }
        ui.postDelayed(started, 12000);
    }

    private final Runnable started = new Runnable() {
        @Override
        public void run() {
            prefs.edit().putBoolean("starting", false).apply();
        }
    };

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

    /** A new page for a tab, not opened yet, with this browser listening to everything it does. */
    private GeckoSession make(Tab t) {
        GeckoSessionSettings.Builder b = new GeckoSessionSettings.Builder()
                .usePrivateMode(false)
                .useTrackingProtection(prefs.getBoolean("blockTrackers", false))
                .suspendMediaWhenInactive(true) // a tab out of sight stops playing; its scripts and countdowns go on
                .allowJavascript(true);
        if (App.debuggable()) b.fullAccessibilityTree(true); // the on-device test reads the page through it
        GeckoSession s = new GeckoSession(b.build());
        listen(s, t);
        return s;
    }

    private void listen(GeckoSession s, Tab t) {
        Events e = new Events(t);
        s.setNavigationDelegate(e);
        s.setProgressDelegate(e);
        s.setContentDelegate(e);
        s.setPromptDelegate(e);
        s.setPermissionDelegate(e);
        s.setHistoryDelegate(e);
    }

    /** Brings a sleeping tab's page back: from the engine's own record of it if that fits, otherwise from its address. */
    private void wake(Tab t) {
        t.session = make(t);
        t.session.open(runtime);
        GeckoSession.SessionState state = null;
        try {
            if (t.state != null) state = GeckoSession.SessionState.fromString(t.state);
            // Only if the record ends on the page this tab is known to be on. A record that ends on a page that
            // killed the tab would kill it again.
            if (state != null && (state.isEmpty() || !samePage(nz(state.get(state.getCurrentIndex()).getUri()), t.url))) state = null;
        } catch (Throwable e) {
            state = null;
        }
        if (state != null) t.session.restoreState(state);
        else t.session.loadUri(t.url);
    }

    private static void shut(GeckoSession s) {
        try {
            if (s != null && s.isOpen()) s.close();
        } catch (Throwable ignored) {
        }
    }

    /** Closes a tab's page. The tab itself stays, asleep, and wakes when it is next looked at. */
    private void drop(Tab t) {
        if (t.session == null) return;
        GeckoSession s = t.session;
        t.session = null;
        t.loading = false;
        t.canBack = t.canForward = false;
        t.fullscreen = false;
        if (page.getSession() == s) page.releaseSession();
        shut(s);
    }

    /** Brings a tab to the front. A sleeping tab loads its page now. */
    private void select(Tab t) {
        if (blockedFrom != null && blockedFrom != t) {
            // The "blocked a pop-up" notice belongs to the page that tried it.
            ui.removeCallbacks(hideBlocked);
            hideBlocked.run();
        }
        Tab before = current;
        current = t;
        if (before != null && before != t && before.fullscreen && before.session != null) before.session.exitFullScreen();
        if (t.session == null && !t.url.isEmpty() && t.crashes < 3) wake(t);
        present();
        sync();
        saveTabs();
    }

    /** Puts the page of the tab in front on screen, or the start page if it has none. */
    private void present() {
        Tab t = current;
        if (t == null || !showing) return;
        GeckoSession on = page.getSession();
        if (on != t.session) {
            if (on != null) page.releaseSession();
            if (t.session != null) page.setSession(t.session);
        }
        boolean blank = t.session == null;
        start.setVisibility(blank ? View.VISIBLE : View.GONE);
        if (blank) fillStart();
        // The page in front, the pages that opened it and locked pages matter most: when memory is short their
        // processes are the last the engine gives up.
        for (Tab x : tabs) {
            try {
                if (x.session != null && x.session.isOpen()) x.session.setPriorityHint(important(x) ? GeckoSession.PRIORITY_HIGH : GeckoSession.PRIORITY_DEFAULT);
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean important(Tab x) {
        if (x.locked) return true;
        for (Tab c = current; c != null; c = c.parent) {
            if (c == x) return true;
            if (c.parent == c) break;
        }
        return false;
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

    private void load(Tab t, String url, String referrer) {
        GeckoSession.Loader l = new GeckoSession.Loader().uri(url);
        if (referrer != null && Popups.isWeb(referrer)) l.referrer(referrer);
        t.session.load(l);
    }

    /** Opens an address in a tab of its own, next to the tab it came from. */
    Tab openTab(String url, Tab from, String referrer, boolean inFront) {
        closePanel();
        Tab t = new Tab();
        t.parent = from;
        int at = from == null ? -1 : tabs.indexOf(from);
        if (at >= 0) tabs.add(at + 1, t);
        else tabs.add(t);
        t.session = make(t);
        t.session.open(runtime);
        load(t, url, referrer);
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
        if (current != null && current.session == null && current.url.isEmpty()) {
            current.session = make(current);
            current.session.open(runtime);
            current.session.loadUri(url);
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
        boolean full = t.fullscreen;
        top.setVisibility(full ? View.GONE : View.VISIBLE);
        bottom.setVisibility(full ? View.GONE : View.VISIBLE);
        if (full) blockedBar.setVisibility(View.GONE);
        if (!address.hasFocus()) address.setText(t.url);
        reload.setText(t.loading ? "✕" : "↻");
        reload.setContentDescription(t.loading ? "Stop loading" : "Reload");
        bar.setVisibility(full ? View.GONE : t.loading ? View.VISIBLE : View.INVISIBLE);
        bar.setProgress(t.progress);
        boolean canBack = (t.session != null && t.canBack) || (t.parent != null && tabs.contains(t.parent));
        backBtn.setAlpha(canBack ? 1f : 0.35f);
        forwardBtn.setAlpha(t.session != null && t.canForward ? 1f : 0.35f);
        tabsBtn.setText(String.valueOf(tabs.size()));
        tabsBtn.setContentDescription(Ui.count(tabs.size(), "tab", "tabs") + " open");
        lockBar.setVisibility(t.locked && !full ? View.VISIBLE : View.GONE);
    }

    private void go(String text) {
        if (text.isEmpty() || current == null) return;
        String url;
        if (text.matches("(?i)^(https?|about|view-source):.*")) url = text;
        else if (!text.contains(" ") && text.contains(".")) url = "https://" + text;
        else url = "https://www.google.com/search?q=" + Uri.encode(text);
        hideKeyboard();
        closePanel();
        Tab t = current;
        t.locked = false;
        t.crashes = 0;
        t.state = null;
        if (t.session == null) {
            t.session = make(t);
            t.session.open(runtime);
            t.session.loadUri(url);
            select(t);
        } else {
            t.session.loadUri(url);
        }
        page.requestFocus();
    }

    private void reloadOrStop() {
        Tab t = current;
        if (t == null) return;
        if (t.session == null) {
            // A page that was put to sleep after stopping too often: try it once more.
            t.crashes = 0;
            if (!t.url.isEmpty()) select(t);
        } else if (t.loading) {
            t.session.stop();
        } else {
            t.session.reload();
        }
    }

    private void stepBack() {
        Tab t = current;
        if (t == null) return;
        if (t.session != null && t.canBack) {
            t.locked = false; // leaving a locked page yourself unlocks it
            t.session.goBack();
        } else if (t.parent != null && tabs.contains(t.parent)) {
            closeTab(t);
        }
    }

    private void stepForward() {
        Tab t = current;
        if (t != null && t.session != null && t.canForward) {
            t.locked = false;
            t.session.goForward();
        }
    }

    /** Back button. False means there was nothing to go back to and the browser should step aside. */
    boolean back() {
        if (panel != null && panel.getVisibility() == View.VISIBLE) {
            closePanel();
            return true;
        }
        Tab t = current;
        if (t == null) return false;
        if (t.fullscreen && t.session != null) {
            t.session.exitFullScreen();
            return true;
        }
        if (t.session != null && t.canBack) {
            t.locked = false; // leaving a locked page yourself unlocks it
            t.session.goBack();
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
        showing = false;
        ui.removeCallbacks(started);
        started.run(); // the app is being left in good order, so the page that was loading is not to blame for anything
        pages.flush();
        saveTabs();
        // Off the screen, the page stops drawing and playing. It stays open and its scripts go on, so a countdown
        // is still counting when the browser comes back.
        if (page.getSession() != null) page.releaseSession();
    }

    /** The browser is in front again. */
    void shown() {
        showing = true;
        present();
        sync();
    }

    void destroy() {
        pages.flush();
        saveTabs();
        for (Tab t : new ArrayList<>(tabs)) drop(t);
        for (GeckoSession d : new ArrayList<>(decoys)) shut(d);
        decoys.clear();
    }

    /** For the on-device test only: makes the process drawing the page in front crash, as a broken page would. */
    void crashPageForTest() {
        if (current != null && current.session != null) current.session.loadUri("about:crashcontent");
    }

    // ================================================================== small things about addresses

    /** Addresses the engine itself can show. Anything else (intent:, market:, tel:, mailto:) is a link out to another app. */
    private static boolean loadable(String url) {
        String u = url.toLowerCase(Locale.US);
        return u.startsWith("http:") || u.startsWith("https:") || u.startsWith("about:") || u.startsWith("data:") || u.startsWith("blob:")
                || u.startsWith("view-source:") || u.startsWith("moz-extension:") || u.startsWith("resource:") || u.startsWith("javascript:");
    }

    private static String noFragment(String url) {
        int hash = url.indexOf('#');
        return hash < 0 ? url : url.substring(0, hash);
    }

    /** The same page, give or take the "#part" at the end. */
    private static boolean samePage(String a, String b) {
        return a != null && b != null && noFragment(a).equals(noFragment(b));
    }

    private static String header(WebResponse r, String name) {
        if (r.headers == null) return "";
        for (Map.Entry<String, String> h : r.headers.entrySet()) {
            if (name.equalsIgnoreCase(h.getKey())) return nz(h.getValue());
        }
        return "";
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static void oops(String where, Throwable e) {
        Log.add("BROWSER problem in " + where + ": " + e);
    }

    // ================================================================== what pages do

    /** Everything one tab's page tells the browser. Nothing a page does here may take the app down with it. */
    private final class Events implements GeckoSession.NavigationDelegate, GeckoSession.ProgressDelegate, GeckoSession.ContentDelegate,
            GeckoSession.PromptDelegate, GeckoSession.PermissionDelegate, GeckoSession.HistoryDelegate {
        private final Tab t;

        Events(Tab t) {
            this.t = t;
        }

        // ---------------------------------------------------------------- where the page goes

        @Override
        public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, GeckoSession.NavigationDelegate.LoadRequest r) {
            try {
                final String url = nz(r.uri);
                // No address at all is a page asking for an empty window, which it will fill in a moment.
                if (!url.isEmpty() && !loadable(url)) {
                    Log.add("BROWSER ignored a link out of the browser: " + Log.where(url));
                    return GeckoResult.deny();
                }
                if (App.debuggable()) {
                    Log.add("BROWSER load asked: " + Log.where(url) + (r.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW ? " new window" : "")
                            + (r.isRedirect ? " redirect" : "") + (r.isDirectNavigation ? " by the app" : "") + (r.hasUserGesture ? " tapped" : "") + (t.locked ? " (page locked)" : ""));
                }
                // A new window comes back through onNewSession, where it is decided what it becomes.
                if (r.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW) return GeckoResult.allow();
                if (t.locked && !r.isRedirect && !r.isDirectNavigation && Popups.isWeb(url) && !samePage(url, t.url)) {
                    // A locked page stays put. Where it wanted to go opens beside it instead.
                    Log.add("BROWSER locked page tried to go to " + Log.where(url));
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (tabs.contains(t)) openTab(url, t, t.url, true);
                        }
                    });
                    return GeckoResult.deny();
                }
            } catch (Throwable e) {
                oops("a page load", e);
            }
            return GeckoResult.allow();
        }

        @Override
        public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri) {
            try {
                return window(t, nz(uri));
            } catch (Throwable e) {
                oops("a new window", e);
                return null;
            }
        }

        @Override
        public void onLocationChange(GeckoSession s, String url, List<PermissionDelegate.ContentPermission> perms, Boolean hasUserGesture) {
            try {
                if (!Popups.isWeb(nz(url))) return; // the empty page a tab starts from
                t.url = url;
                t.pages++;
                if (t == current) sync();
                saveTabs();
            } catch (Throwable e) {
                oops("a change of address", e);
            }
        }

        @Override
        public void onCanGoBack(GeckoSession s, boolean can) {
            t.canBack = can;
            if (t == current) sync();
        }

        @Override
        public void onCanGoForward(GeckoSession s, boolean can) {
            t.canForward = can;
            if (t == current) sync();
        }

        @Override
        public GeckoResult<String> onLoadError(GeckoSession s, String uri, WebRequestError error) {
            try {
                Log.add("BROWSER could not load " + Log.where(uri) + ": error " + error.category + "/" + error.code);
                return GeckoResult.fromValue(errorPage(nz(uri), error));
            } catch (Throwable e) {
                oops("an error page", e);
                return null;
            }
        }

        // ---------------------------------------------------------------- loading

        @Override
        public void onPageStart(GeckoSession s, String url) {
            try {
                // Not the place to decide anything about where the page may go: the engine announces a page is
                // starting before it asks (onLoadRequest) whether it may.
                t.loading = true;
                t.progress = 5;
                t.slow = 0;
                t.dialogs = 0;
                t.quiet = false;
                if (t == current) {
                    sync();
                    if (!address.hasFocus() && Popups.isWeb(nz(url))) address.setText(url);
                }
            } catch (Throwable e) {
                oops("a page starting", e);
            }
        }

        @Override
        public void onPageStop(GeckoSession s, boolean success) {
            try {
                t.loading = false;
                if (t == current) sync();
                saveTabs();
            } catch (Throwable e) {
                oops("a page finishing", e);
            }
        }

        @Override
        public void onProgressChange(GeckoSession s, int progress) {
            t.progress = progress;
            if (t == current) bar.setProgress(progress);
        }

        @Override
        public void onSessionStateChange(GeckoSession s, GeckoSession.SessionState state) {
            try {
                t.state = state.toString();
            } catch (Throwable e) {
                t.state = null;
            }
        }

        // ---------------------------------------------------------------- the page itself

        @Override
        public void onTitleChange(GeckoSession s, String title) {
            try {
                if (!Popups.isWeb(t.url)) return;
                t.title = nz(title);
                pages.retitle(t.url, t.title);
            } catch (Throwable e) {
                oops("a title", e);
            }
        }

        @Override
        public void onCloseRequest(GeckoSession s) {
            // The page closed itself (window.close).
            ui.post(new Runnable() {
                @Override
                public void run() {
                    if (tabs.contains(t) && tabs.size() > 1) closeTab(t);
                }
            });
        }

        @Override
        public void onFullScreen(GeckoSession s, boolean full) {
            t.fullscreen = full;
            if (t == current) fullscreen(full);
        }

        @Override
        public void onContextMenu(GeckoSession s, int screenX, int screenY, GeckoSession.ContentDelegate.ContextElement el) {
            try {
                String src = nz(el.srcUri);
                boolean picture = el.type == GeckoSession.ContentDelegate.ContextElement.TYPE_IMAGE;
                boolean media = el.type == GeckoSession.ContentDelegate.ContextElement.TYPE_VIDEO || el.type == GeckoSession.ContentDelegate.ContextElement.TYPE_AUDIO;
                linkMenu(t, nz(el.linkUri), picture ? src : "", media ? src : "");
            } catch (Throwable e) {
                oops("a held link", e);
            }
        }

        @Override
        public void onExternalResponse(GeckoSession s, WebResponse response) {
            try {
                downloadStarted(t, response);
            } catch (Throwable e) {
                oops("a download starting", e);
            }
        }

        @Override
        public void onFirstContentfulPaint(GeckoSession s) {
            if (App.debuggable()) Log.add("BROWSER first paint of " + Log.where(t.url));
        }

        @Override
        public void onCrash(GeckoSession s) {
            pageDied(t, true);
        }

        @Override
        public void onKill(GeckoSession s) {
            pageDied(t, false);
        }

        @Override
        public GeckoResult<SlowScriptResponse> onSlowScript(GeckoSession s, String script) {
            // A script that has hogged the page for seconds gets one more chance, then it is stopped.
            t.slow++;
            Log.add("BROWSER slow script on " + Log.where(t.url) + (t.slow > 1 ? ": stopped" : ": given more time"));
            return GeckoResult.fromValue(t.slow > 1 ? SlowScriptResponse.STOP : SlowScriptResponse.CONTINUE);
        }

        // ---------------------------------------------------------------- history

        @Override
        public GeckoResult<Boolean> onVisited(GeckoSession s, String url, String lastVisitedURL, int flags) {
            try {
                int skip = GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE | GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT
                        | GeckoSession.HistoryDelegate.VISIT_UNRECOVERABLE_ERROR;
                if ((flags & GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL) != 0 && (flags & skip) == 0 && Popups.isWeb(nz(url))) {
                    pages.visited(url, samePage(url, t.url) ? t.title : "");
                }
            } catch (Throwable e) {
                oops("history", e);
            }
            return GeckoResult.fromValue(true);
        }

        // ---------------------------------------------------------------- boxes a page puts up

        /** A page in the background, or one that keeps throwing boxes up to trap you, gets no box. */
        private boolean mute() {
            if (t != current || !showing) return true;
            long now = System.currentTimeMillis();
            if (now - t.dialogAt > 15000) t.dialogs = 0;
            t.dialogAt = now;
            if (++t.dialogs > 3) {
                if (!t.quiet) overlay.toast("This page keeps putting up messages, so the rest are being ignored");
                t.quiet = true;
                return true;
            }
            return false;
        }

        private String says() {
            String h = Popups.host(t.url);
            return h.isEmpty() ? "This page says" : h + " says";
        }

        /** If the sheet goes away without an answer, the page is told "cancelled", so it is never left waiting. */
        private GeckoResult<PromptResponse> waitFor(final PromptDelegate.BasePrompt p, final GeckoResult<PromptResponse> res) {
            overlay.whenClosed(new Runnable() {
                @Override
                public void run() {
                    if (!p.isComplete()) res.complete(p.dismiss());
                }
            });
            return res;
        }

        @Override
        public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession s, PromptDelegate.AlertPrompt p) {
            if (mute()) return GeckoResult.fromValue(p.dismiss());
            overlay.message(says(), nz(p.message));
            return waitFor(p, new GeckoResult<PromptResponse>());
        }

        @Override
        public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession s, final PromptDelegate.ButtonPrompt p) {
            if (mute()) return GeckoResult.fromValue(p.dismiss());
            final GeckoResult<PromptResponse> res = new GeckoResult<>();
            overlay.confirm(says(), nz(p.message), "OK", false, new Runnable() {
                @Override
                public void run() {
                    if (!p.isComplete()) res.complete(p.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE));
                }
            });
            return waitFor(p, res);
        }

        @Override
        public GeckoResult<PromptResponse> onTextPrompt(GeckoSession s, final PromptDelegate.TextPrompt p) {
            if (mute()) return GeckoResult.fromValue(p.dismiss());
            final GeckoResult<PromptResponse> res = new GeckoResult<>();
            overlay.prompt(says(), nz(p.message), "", nz(p.defaultValue), false, "OK", new Overlay.Answer() {
                @Override
                public void got(String text) {
                    if (!p.isComplete()) res.complete(p.confirm(text));
                }
            });
            return waitFor(p, res);
        }

        @Override
        public GeckoResult<PromptResponse> onChoicePrompt(GeckoSession s, PromptDelegate.ChoicePrompt p) {
            if (t != current || !showing) return GeckoResult.fromValue(p.dismiss());
            GeckoResult<PromptResponse> res = new GeckoResult<>();
            choiceSheet(p, res);
            return waitFor(p, res);
        }

        @Override
        public GeckoResult<PromptResponse> onAuthPrompt(GeckoSession s, final PromptDelegate.AuthPrompt p) {
            if (t != current || !showing) return GeckoResult.fromValue(p.dismiss());
            final GeckoResult<PromptResponse> res = new GeckoResult<>();
            final boolean passwordOnly = (p.authOptions.flags & PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0;
            LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            final EditText user = overlay.field("User name", nz(p.authOptions.username), false);
            final EditText pass = overlay.field("Password", "", true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(8);
            if (!passwordOnly) box.addView(user, lp);
            box.addView(pass, lp);
            box.addView(Ui.primary(a, "Sign in", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String u = user.getText().toString(), w = pass.getText().toString();
                    overlay.close();
                    if (!p.isComplete()) res.complete(passwordOnly ? p.confirm(w) : p.confirm(u, w));
                }
            }), lp);
            overlay.custom("Sign in", nz(p.message), box);
            return waitFor(p, res);
        }

        @Override
        public GeckoResult<PromptResponse> onPopupPrompt(GeckoSession s, PromptDelegate.PopupPrompt p) {
            // The engine caught a window that a page tried to open with no tap at all.
            boolean block = prefs.getBoolean("blockPopups", true);
            Log.add("BROWSER window nobody tapped for: " + Log.where(p.targetUri) + (block ? " -> blocked" : " -> allowed"));
            if (block && Popups.isWeb(nz(p.targetUri))) blocked("Blocked a pop-up", p.targetUri, t);
            return GeckoResult.fromValue(p.confirm(block ? AllowOrDeny.DENY : AllowOrDeny.ALLOW));
        }

        @Override
        public GeckoResult<PromptResponse> onRedirectPrompt(GeckoSession s, PromptDelegate.RedirectPrompt p) {
            // The engine caught something inside the page (an advert's frame) trying to send the whole tab elsewhere.
            Log.add("BROWSER a frame tried to send the page to " + Log.where(p.targetUri) + " -> stopped");
            if (Popups.isWeb(nz(p.targetUri))) blocked("Stopped an advert taking over this page", p.targetUri, t);
            return GeckoResult.fromValue(p.confirm(AllowOrDeny.DENY));
        }

        @Override
        public GeckoResult<PromptResponse> onBeforeUnloadPrompt(GeckoSession s, PromptDelegate.BeforeUnloadPrompt p) {
            // No "are you sure you want to leave?" boxes: advert pages use them as a trap.
            return GeckoResult.fromValue(p.confirm(AllowOrDeny.ALLOW));
        }

        @Override
        public GeckoResult<PromptResponse> onRepostConfirmPrompt(GeckoSession s, final PromptDelegate.RepostConfirmPrompt p) {
            if (t != current || !showing) return GeckoResult.fromValue(p.dismiss());
            final GeckoResult<PromptResponse> res = new GeckoResult<>();
            overlay.confirm("Send the form again?", "Loading this page again sends what you filled in a second time.", "Send again", false, new Runnable() {
                @Override
                public void run() {
                    if (!p.isComplete()) res.complete(p.confirm(AllowOrDeny.ALLOW));
                }
            });
            return waitFor(p, res);
        }

        @Override
        public GeckoResult<PromptResponse> onFilePrompt(GeckoSession s, PromptDelegate.FilePrompt p) {
            if (t == current && showing) overlay.toast("Choosing a file to send to a site isn't built yet");
            return GeckoResult.fromValue(p.dismiss());
        }

        // ---------------------------------------------------------------- what a page may use

        @Override
        public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s, PermissionDelegate.ContentPermission perm) {
            int p = perm.permission;
            // Silent video may start by itself, protected video may play, a site may keep its own data. Sound that
            // starts by itself, notifications, location and the rest are refused until there is a way to ask.
            boolean yes = p == PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE || p == PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS
                    || p == PermissionDelegate.PERMISSION_PERSISTENT_STORAGE;
            return GeckoResult.fromValue(yes ? PermissionDelegate.ContentPermission.VALUE_ALLOW : PermissionDelegate.ContentPermission.VALUE_DENY);
        }

        @Override
        public void onAndroidPermissionsRequest(GeckoSession s, String[] permissions, PermissionDelegate.Callback callback) {
            callback.reject();
        }

        @Override
        public void onMediaPermissionRequest(GeckoSession s, String uri, PermissionDelegate.MediaSource[] video, PermissionDelegate.MediaSource[] audio,
                                             PermissionDelegate.MediaCallback callback) {
            callback.reject(); // camera and microphone
        }
    }

    // ================================================================== drop-down lists

    private void choiceSheet(final PromptDelegate.ChoicePrompt p, final GeckoResult<PromptResponse> res) {
        final boolean many = p.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE;
        final Set<String> picked = new HashSet<>();
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        choiceRows(box, p.choices, p, res, many, picked, 0);
        if (many) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(10);
            box.addView(Ui.primary(a, "Done", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    overlay.close();
                    if (!p.isComplete()) res.complete(p.confirm(picked.toArray(new String[0])));
                }
            }), lp);
        }
        String title = nz(p.title).isEmpty() ? (many ? "Choose any" : "Choose one") : p.title;
        overlay.custom(title, nz(p.message), box);
    }

    private void choiceRows(LinearLayout box, PromptDelegate.ChoicePrompt.Choice[] choices, final PromptDelegate.ChoicePrompt p,
                            final GeckoResult<PromptResponse> res, final boolean many, final Set<String> picked, int depth) {
        if (choices == null) return;
        for (final PromptDelegate.ChoicePrompt.Choice c : choices) {
            if (c.separator) {
                View line = new View(a);
                line.setBackgroundColor(Ui.CARD_HI);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                lp.setMargins(dp(14), dp(6), dp(14), dp(6));
                box.addView(line, lp);
                continue;
            }
            if (c.items != null) {
                // A group: its name as a heading, its choices under it.
                TextView head = Ui.text(a, nz(c.label), 13, Ui.ACCENT_SOFT, true);
                head.setPadding(dp(14), dp(12), dp(14), dp(4));
                box.addView(head);
                choiceRows(box, c.items, p, res, many, picked, depth + 1);
                continue;
            }
            if (c.selected) picked.add(c.id);
            final String label = nz(c.label);
            final TextView row = Ui.text(a, (c.selected ? "✓  " : "") + label, 16, c.disabled ? Ui.DIM : Ui.TEXT, c.selected);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinHeight(dp(50));
            row.setPadding(dp(14 + 12 * depth), 0, dp(14), 0);
            row.setContentDescription(label);
            if (!c.disabled) {
                row.setBackground(Ui.pressable(a, 0x00000000, Ui.CARD_HI, 12));
                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (many) {
                            boolean on = !picked.contains(c.id);
                            if (on) picked.add(c.id);
                            else picked.remove(c.id);
                            row.setText((on ? "✓  " : "") + label);
                            row.setTypeface(on ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT);
                        } else {
                            overlay.close();
                            if (!p.isComplete()) res.complete(p.confirm(c));
                        }
                    }
                });
            }
            box.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    // ================================================================== windows a page asks for

    private int verdict(String url, Tab opener) {
        int v = Popups.decide(url, opener.url, "", prefs.getBoolean("blockPopups", true));
        Log.add("BROWSER window asked for " + Log.where(url) + " from " + Log.where(opener.url)
                + " -> " + (v == Popups.TAB ? "new tab" : v == Popups.BLOCK ? "blocked" : v == Popups.FILE ? "file" : "ignored"));
        return v;
    }

    /** A new tab beside the one that asked for it, with a page the engine is about to fill. */
    private Tab tabBeside(Tab opener, GeckoSession session) {
        Tab nt = new Tab();
        nt.parent = opener;
        int at = tabs.indexOf(opener);
        tabs.add(at >= 0 ? at + 1 : tabs.size(), nt);
        if (session == null) {
            nt.session = make(nt);
        } else {
            nt.session = session;
            listen(session, nt);
        }
        return nt;
    }

    /**
     * A page wants a new window. The same site's own window becomes a tab and a file becomes a download. A
     * window for another site's page is a pop-up advert until proved otherwise: the page is still given a
     * window, so it cannot tell it was blocked (pages that can tell often send the whole tab to the advert
     * instead), but nobody ever sees it and it is thrown away a few seconds later.
     */
    private GeckoResult<GeckoSession> window(final Tab opener, final String url) {
        if (Popups.isWeb(url)) {
            int v = verdict(url, opener);
            if (v == Popups.TAB) {
                Tab nt = tabBeside(opener, null);
                select(nt);
                return GeckoResult.fromValue(nt.session);
            }
            if (v == Popups.FILE) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        offer(url, GeckoSession.getDefaultUserAgent(), null, -1, opener.url);
                    }
                });
                return null; // nothing to show, and no second request for the file
            }
            if (v != Popups.BLOCK) return null;
            blocked("Blocked a pop-up", url, opener);
            return GeckoResult.fromValue(decoy(opener, url));
        }
        if (!url.isEmpty() && !url.startsWith("about:")) return null; // a link out to another app
        // An empty window that the page will fill in a moment: wait and see what it loads.
        return GeckoResult.fromValue(decoy(opener, null));
    }

    /**
     * A window nobody sees. With an address, it is a blocked pop-up: it may load far enough to show whether
     * it is really a file (then it is offered as a download), and no further. Without one, it is an empty
     * window whose first real address decides what it becomes.
     */
    private GeckoSession decoy(final Tab opener, final String wanted) {
        final GeckoSession d = new GeckoSession(new GeckoSessionSettings.Builder().allowJavascript(false).suspendMediaWhenInactive(true).build());
        final boolean[] decided = {wanted != null};
        d.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, GeckoSession.NavigationDelegate.LoadRequest r) {
                try {
                    final String to = nz(r.uri);
                    if (!Popups.isWeb(to)) return to.startsWith("about:") ? GeckoResult.allow() : GeckoResult.deny();
                    if (!decoys.contains(d)) return GeckoResult.allow(); // it has become a real tab
                    if (decided[0]) return samePage(to, wanted) || r.isRedirect ? GeckoResult.allow() : GeckoResult.deny();
                    decided[0] = true;
                    int v = verdict(to, opener);
                    if (v == Popups.TAB) {
                        // It turned out to be the site's own window: from here on it is an ordinary tab.
                        decoys.remove(d);
                        d.getSettings().setAllowJavascript(true);
                        select(tabBeside(opener, d));
                        return GeckoResult.allow();
                    }
                    if (v == Popups.FILE) {
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                offer(to, GeckoSession.getDefaultUserAgent(), null, -1, opener.url);
                            }
                        });
                    } else if (v == Popups.BLOCK) {
                        blocked("Blocked a pop-up", to, opener);
                    }
                } catch (Throwable e) {
                    oops("a hidden window", e);
                }
                return GeckoResult.deny();
            }

            @Override
            public void onLocationChange(GeckoSession s, String url, List<PermissionDelegate.ContentPermission> perms, Boolean hasUserGesture) {
                try {
                    if (!decoys.contains(d) || !Popups.isWeb(nz(url))) return;
                    if (!decided[0]) {
                        // The empty window went somewhere without asking first: judge it now.
                        decided[0] = true;
                        int v = verdict(url, opener);
                        if (v == Popups.TAB) {
                            decoys.remove(d);
                            d.getSettings().setAllowJavascript(true);
                            select(tabBeside(opener, d));
                            s.reload(); // this time with its scripts
                            return;
                        }
                        if (v == Popups.BLOCK) blocked("Blocked a pop-up", url, opener);
                    }
                    // It is a page, not a file. Nothing more of it is wanted.
                    s.stop();
                } catch (Throwable e) {
                    oops("a hidden window", e);
                }
            }

            @Override
            public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri) {
                return null;
            }
        });
        d.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onExternalResponse(GeckoSession s, WebResponse r) {
                // The window being kept out of sight was a file all along, not an advert.
                try {
                    final String url = nz(r.uri), disposition = header(r, "Content-Disposition");
                    long length = -1;
                    try {
                        length = Long.parseLong(header(r, "Content-Length").trim());
                    } catch (Exception ignored) {
                    }
                    if (r.body != null) r.body.close();
                    if (wanted != null && blockedFrom == opener && wanted.equals(blockedUrl)) {
                        ui.removeCallbacks(hideBlocked);
                        hideBlocked.run();
                    }
                    Log.add("BROWSER the hidden window was a file");
                    offer(url, GeckoSession.getDefaultUserAgent(), disposition, length, opener.url);
                } catch (Throwable e) {
                    oops("a hidden download", e);
                }
            }
        });
        decoys.add(d);
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (decoys.remove(d)) shut(d); // still nobody's tab: let it go
            }
        }, 8000);
        return d;
    }

    /** Shows the strip that says something was kept away, with a way to open it after all. */
    private void blocked(String what, String url, Tab from) {
        boolean popup = what.startsWith("Blocked");
        blockedUrl = url;
        blockedFrom = from;
        if (popup) blockedCount++;
        blockedText.setText(!popup ? what : blockedCount == 1 ? "Blocked a pop-up" : "Blocked " + blockedCount + " pop-ups");
        if (from == current && !from.fullscreen) blockedBar.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideBlocked);
        ui.postDelayed(hideBlocked, 12000);
    }

    // ================================================================== when a page's process stops

    /**
     * The process drawing a page stopped: it crashed, or Android took it back for memory. Only that page is
     * lost. The one in front is loaded again; others are loaded again when they are next looked at.
     */
    private void pageDied(final Tab t, final boolean crashed) {
        try {
            Log.add("BROWSER page process " + (crashed ? "crashed" : "was taken back by Android") + " at " + Log.where(t.url));
            if (!tabs.contains(t)) return;
            long now = System.currentTimeMillis();
            t.crashes = now - t.lastCrash < 60000 ? t.crashes + 1 : 1;
            t.lastCrash = now;
            // The engine has already closed the page; what is left of it is let go.
            drop(t);
            if (t != current) {
                t.crashes = 0; // it gets a fresh try when it is next looked at
                return;
            }
            final boolean giveUp = t.crashes >= 3;
            ui.post(new Runnable() {
                @Override
                public void run() {
                    if (!tabs.contains(t) || t != current) return;
                    select(t); // loads it again, unless it has stopped three times within a minute
                    if (giveUp) {
                        overlay.message("This page keeps stopping", "It stopped three times in a minute, so it was not loaded again. Tap the reload button to try once more, or get the same download from another site.");
                    } else {
                        overlay.toast(crashed ? "The page stopped working and was loaded again" : "The page ran out of memory and was loaded again");
                    }
                }
            });
        } catch (Throwable e) {
            oops("a page stopping", e);
        }
    }

    // ================================================================== full screen

    private void fullscreen(boolean on) {
        View decor = a.getWindow().getDecorView();
        decor.setSystemUiVisibility(on ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0);
        sync();
    }

    // ================================================================== a page that would not load

    private String errorPage(String uri, WebRequestError e) {
        String what, why;
        switch (e.category) {
            case WebRequestError.ERROR_CATEGORY_NETWORK:
                what = "This site can't be reached";
                why = "Check the address and your connection, then try again.";
                break;
            case WebRequestError.ERROR_CATEGORY_SECURITY:
                what = "This connection isn't safe";
                why = "The site could not prove who it is, so the page was not loaded.";
                break;
            case WebRequestError.ERROR_CATEGORY_URI:
                what = "This address doesn't work";
                why = "It isn't an address the browser can open.";
                break;
            case WebRequestError.ERROR_CATEGORY_SAFEBROWSING:
                what = "This site was reported as harmful";
                why = "It is on a list of sites that trick people or spread harmful software, so it was not loaded.";
                break;
            case WebRequestError.ERROR_CATEGORY_PROXY:
                what = "The connection's proxy refused";
                why = "The network this phone is on did not let the page through.";
                break;
            default:
                what = "This page didn't load";
                why = "Something went wrong while loading it.";
        }
        String html = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>" + what + "</title><style>body{background:#000;color:#f2eefc;font:16px sans-serif;padding:48px 24px}"
                + "h1{font-size:22px;margin:0 0 12px}p{color:#a9a3b8;line-height:1.5}a{color:#c2a6ff;font-weight:bold}small{color:#6f6a7d;word-break:break-all}</style></head>"
                + "<body><h1>" + what + "</h1><p>" + why + "</p>"
                + (Popups.isWeb(uri) ? "<p><a href=\"" + esc(uri) + "\">Try again</a></p>" : "")
                + "<small>" + esc(Log.where(uri)) + " · error " + e.category + "/" + e.code + "</small></body></html>";
        return "data:text/html;base64," + Base64.encodeToString(html.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    // ================================================================== downloads

    private void downloadStarted(final Tab t, WebResponse r) throws Exception {
        String url = nz(r.uri), disposition = header(r, "Content-Disposition");
        long length = -1;
        try {
            length = Long.parseLong(header(r, "Content-Length").trim());
        } catch (Exception ignored) {
        }
        // Vanta Get fetches the file itself (so it can resume and split it); the engine's own copy is not wanted.
        if (r.body != null) r.body.close();
        String from = !t.url.isEmpty() ? t.url : t.parent != null ? t.parent.url : "";
        if (t.pages == 0 && tabs.contains(t) && (t.parent != null || tabs.size() > 1)) {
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
        offer(url, GeckoSession.getDefaultUserAgent(), disposition, length, from);
    }

    private void offer(final String url, final String userAgent, String disposition, long length, final String referrer) {
        Log.add("BROWSER download: " + Log.where(url) + " length=" + length + " disposition=" + disposition + " from " + Log.where(referrer));
        if (!Popups.isWeb(url)) {
            overlay.message("This download can't be taken over", "The site builds the file inside the page instead of linking to it, so there is no address to download from.");
            return;
        }
        String name = Http.fileName(disposition, Uri.parse(url).getPath());
        overlay.confirm("Download " + name + "?", (length > 0 ? Manager.size(length) + " · " : "") + "It will be saved to your Download folder.",
                "Download", false, new Runnable() {
                    @Override
                    public void run() {
                        MainActivity.askPermissions(a);
                        App.add(url, null, referrer, userAgent);
                        overlay.toast("Added. Tap Downloads to watch it.");
                    }
                });
    }

    // ================================================================== holding a finger on a link, picture or video

    private void linkMenu(final Tab t, final String link, final String picture, final String media) {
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
        if (Popups.isWeb(media)) {
            labels.add("Download the video or sound");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    offer(media, userAgent(), null, -1, t.url);
                }
            });
        }
        if (labels.isEmpty()) return;
        overlay.menu(null, Popups.isWeb(link) ? link : Popups.isWeb(picture) ? picture : media, labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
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
        final boolean trackers = prefs.getBoolean("blockTrackers", false);
        labels.add(trackers ? "Trackers and their adverts: blocked" : "Trackers and their adverts: allowed");
        runs.add(new Runnable() {
            @Override
            public void run() {
                prefs.edit().putBoolean("blockTrackers", !trackers).apply();
                for (Tab x : tabs) if (x.session != null) x.session.getSettings().setUseTrackingProtection(!trackers);
                overlay.toast(!trackers ? "Known trackers and many adverts are blocked on pages loaded from now on. If a site refuses to work, turn this off."
                        : "Trackers are no longer blocked on pages loaded from now on");
            }
        });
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
                                runtime.getStorageController().clearData(StorageController.ClearFlags.ALL);
                                if (current != null && current.session == null) fillStart();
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
                if (current != null && current.session == null && current.url.isEmpty()) go(url);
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
        if (current != null && current.session == null) fillStart();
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
