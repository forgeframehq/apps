package com.forgeframe.vantahome;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.file.Files;
import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The whole launcher: a clock, a few app names, and a list of every app. Words only, no icons, no background
 * work. Turning the tablet lays the same things out again rather than stretching them.
 */
public class HomeActivity extends Activity {
    private static final int WHITE = 0xFFFFFFFF, GREY = 0xFF9A9A9A;
    private static final Typeface THIN = Typeface.create("sans-serif-thin", Typeface.NORMAL);
    private static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);

    static final class Entry {
        final String id;     // package/class
        final String label;

        Entry(String id, String label) {
            this.id = id;
            this.label = label;
        }

        String pkg() {
            return id.substring(0, id.indexOf('/'));
        }
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LauncherApps launcher;

    private final List<Entry> all = new ArrayList<>();      // every app, in order
    private final List<Entry> shown = new ArrayList<>();    // what the list shows now
    private final List<Entry> favourites = new ArrayList<>();
    private final Set<String> hidden = new HashSet<>();

    private FrameLayout root;
    private View home, drawer, panel;
    private TextView time, date;
    private GridView grid;
    private EditText search;
    private TextView nothing;
    private boolean drawerOpen;
    private String query = "";
    private GestureDetector gestures;
    private boolean gridAtTop, favouritesCanScroll;
    private ScrollView favouritesScroll;

    // ------------------------------------------------------------------ life

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(null);
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        launcher = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
        loadSaved();
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);
        gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || b == null || panel != null) return false;
                float dy = b.getY() - a.getY(), dx = b.getX() - a.getX();
                if (Math.abs(dy) < dp(48) || Math.abs(dy) < Math.abs(dx) * 1.3f) return false;
                if (!drawerOpen && dy < 0 && !favouritesCanScroll) {
                    openDrawer();
                    return true;
                }
                if (drawerOpen && dy > 0 && gridAtTop) {
                    closeDrawer();
                    return true;
                }
                return false;
            }
        });
        gestures.setIsLongpressEnabled(false);
        build();
        launcher.registerCallback(changes, ui);
        loadApps();
    }

    @Override
    protected void onDestroy() {
        launcher.unregisterCallback(changes);
        super.onDestroy();
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(clock, f);
        // Comes back from "choose your home screen" with that line no longer needed.
        buildHome();
    }

    @Override
    protected void onStop() {
        unregisterReceiver(clock);
        super.onStop();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) hideTaskbar();
    }

    /**
     * On tablets Android keeps its row of app icons at the bottom, whichever home app is used. It is hidden here
     * only; a swipe from the bottom edge shows it for a moment, and other apps keep it.
     */
    private void hideTaskbar() {
        if (Build.VERSION.SDK_INT < 30) return;
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars == null) return;
        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsets.Type.navigationBars());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // The home button always means home, whatever was open.
        closePanel();
        closeDrawer();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    @Override
    public void onBackPressed() {
        if (panel != null) closePanel();
        else if (drawerOpen) closeDrawer();
        // On the home screen, back does nothing: there is nowhere further back.
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            gridAtTop = grid != null && !grid.canScrollVertically(-1);
            favouritesCanScroll = favouritesScroll != null && favouritesScroll.canScrollVertically(1)
                    && inside(favouritesScroll, e);
        }
        if (gestures.onTouchEvent(e) && e.getActionMasked() == MotionEvent.ACTION_UP) {
            // A swipe that ends on a name must not also open it.
            e.setAction(MotionEvent.ACTION_CANCEL);
        }
        return super.dispatchTouchEvent(e);
    }

    private static boolean inside(View v, MotionEvent e) {
        int[] at = new int[2];
        v.getLocationInWindow(at);
        return e.getX() >= at[0] && e.getX() < at[0] + v.getWidth() && e.getY() >= at[1] && e.getY() < at[1] + v.getHeight();
    }

    private final BroadcastReceiver clock = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            tick();
        }
    };

    private final LauncherApps.Callback changes = new LauncherApps.Callback() {
        @Override
        public void onPackageRemoved(String p, UserHandle u) {
            loadApps();
        }

        @Override
        public void onPackageAdded(String p, UserHandle u) {
            loadApps();
        }

        @Override
        public void onPackageChanged(String p, UserHandle u) {
            loadApps();
        }

        @Override
        public void onPackagesAvailable(String[] p, UserHandle u, boolean r) {
            loadApps();
        }

        @Override
        public void onPackagesUnavailable(String[] p, UserHandle u, boolean r) {
            loadApps();
        }
    };

    // ------------------------------------------------------------------ data

    private void loadSaved() {
        // Names are saved with the favourites, so the home screen is complete before the app list is read.
        for (String line : prefs.getString("favourites", "").split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0 && line.lastIndexOf('/', tab) > 0) favourites.add(new Entry(line.substring(0, tab), line.substring(tab + 1)));
        }
        hidden.addAll(prefs.getStringSet("hidden", Collections.emptySet()));
    }

    private void save() {
        StringBuilder b = new StringBuilder();
        for (Entry e : favourites) b.append(e.id).append('\t').append(e.label).append('\n');
        prefs.edit().putString("favourites", b.toString()).putStringSet("hidden", new HashSet<>(hidden)).apply();
    }

    private int loadNumber;

    private void loadApps() {
        final int mine = ++loadNumber;
        new Thread(() -> {
            final List<Entry> found = new ArrayList<>();
            try {
                for (LauncherActivityInfo i : launcher.getActivityList(null, Process.myUserHandle())) {
                    ComponentName c = i.getComponentName();
                    if (c.getPackageName().equals(getPackageName())) continue;
                    String label = String.valueOf(i.getLabel()).replace('\n', ' ').replace('\t', ' ').trim();
                    found.add(new Entry(c.getPackageName() + "/" + c.getClassName(), label.isEmpty() ? c.getPackageName() : label));
                }
            } catch (RuntimeException e) {
                return; // Android is busy (starting up, or updating an app); it tells us again when it is done.
            }
            Collator order = Collator.getInstance();
            order.setStrength(Collator.PRIMARY);
            Collections.sort(found, (a, b) -> order.compare(a.label, b.label));
            ui.post(() -> {
                if (mine != loadNumber || isDestroyed()) return;
                all.clear();
                all.addAll(found);
                refreshFavouriteNames();
                filter();
            });
        }, "apps").start();
    }

    /** Takes new names after an update or language change, and drops apps that were uninstalled. */
    private void refreshFavouriteNames() {
        boolean changed = false;
        for (int i = favourites.size() - 1; i >= 0; i--) {
            Entry f = favourites.get(i), now = find(f.id);
            if (now == null) {
                // Being updated or disabled is not gone: only forget an app that is no longer installed.
                try {
                    getPackageManager().getApplicationInfo(f.pkg(), 0);
                } catch (Exception gone) {
                    favourites.remove(i);
                    changed = true;
                }
            } else if (!now.label.equals(f.label)) {
                favourites.set(i, now);
                changed = true;
            }
        }
        if (changed) {
            save();
            buildHome();
        }
    }

    private Entry find(String id) {
        for (Entry e : all) if (e.id.equals(id)) return e;
        return null;
    }

    private int favouriteAt(Entry e) {
        for (int i = 0; i < favourites.size(); i++) if (favourites.get(i).id.equals(e.id)) return i;
        return -1;
    }

    private static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    private void filter() {
        String q = plain(query.trim());
        shown.clear();
        List<Entry> later = new ArrayList<>();
        for (Entry e : all) {
            if (hidden.contains(e.id)) continue;
            String name = plain(e.label);
            if (q.isEmpty() || name.startsWith(q)) shown.add(e);
            else if (name.contains(q)) later.add(e);
        }
        shown.addAll(later);
        if (grid != null) {
            ((BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
            nothing.setVisibility(shown.isEmpty() && !all.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void open(Entry e) {
        try {
            launcher.startMainActivity(ComponentName.unflattenFromString(e.id), Process.myUserHandle(), null, null);
        } catch (Exception x) {
            say(e.label + " can't be opened");
            loadApps();
        }
    }

    // ------------------------------------------------------------------ screens

    private boolean landscape() {
        Configuration c = getResources().getConfiguration();
        return c.screenWidthDp > c.screenHeightDp;
    }

    /** Lays everything out for the way the screen is held now. */
    private void build() {
        closePanel();
        root.removeAllViews();
        home = null;
        drawer = null;
        buildDrawer();
        buildHome();
        filter();
    }

    private void buildHome() {
        if (home != null) root.removeView(home);
        Configuration c = getResources().getConfiguration();
        boolean land = landscape(), big = c.smallestScreenWidthDp >= 600;
        int side = dp(big ? 64 : 32);

        LinearLayout page = new LinearLayout(this);
        page.setBackgroundColor(Color.BLACK);
        page.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        page.setPadding(side, dp(big ? 56 : 24), side, dp(big ? 32 : 16));
        page.setOnLongClickListener(v -> {
            options();
            return true;
        });

        LinearLayout now = column();
        time = text("", big ? 112 : land ? 64 : 80, WHITE, THIN);
        time.setIncludeFontPadding(false);
        date = text("", big ? 22 : 18, GREY, LIGHT);
        date.setPadding(dp(4), dp(8), 0, 0);
        now.addView(time);
        now.addView(date);

        LinearLayout names = column();
        for (Entry e : favourites) {
            TextView t = text(e.label, big ? 28 : 24, WHITE, LIGHT);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMinHeight(dp(56));
            t.setPadding(dp(8), 0, dp(24), 0);
            touchable(t, e.label);
            t.setOnClickListener(v -> open(e));
            t.setOnLongClickListener(v -> {
                appMenu(e);
                return true;
            });
            names.addView(t, wrap());
        }
        if (favourites.isEmpty()) {
            TextView hint = text("Swipe up for your apps.\nHold a name to put it here.", 18, GREY, LIGHT);
            hint.setLineSpacing(dp(6), 1);
            hint.setPadding(dp(8), dp(8), 0, dp(8));
            names.addView(hint, wrap());
        }
        if (!isHomeApp()) {
            TextView t = quiet("Make this my home screen");
            t.setTextColor(WHITE);
            t.setOnClickListener(v -> askToBeHome());
            names.addView(t, wrap());
        }
        favouritesScroll = new ScrollView(this);
        favouritesScroll.setVerticalScrollBarEnabled(false);
        favouritesScroll.addView(names);

        TextView apps = quiet("Apps");
        apps.setOnClickListener(v -> openDrawer());

        if (land) {
            // Clock on the left, names on the right, both centred.
            FrameLayout left = new FrameLayout(this);
            left.addView(now, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.START));
            left.addView(apps, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
            page.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
            FrameLayout right = new FrameLayout(this);
            right.addView(favouritesScroll, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL | Gravity.START));
            page.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            // Clock at the top, names low down where a thumb reaches.
            page.addView(now, wrap());
            FrameLayout rest = new FrameLayout(this);
            rest.addView(favouritesScroll, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
            page.addView(rest, new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout.LayoutParams lp = wrap();
            lp.topMargin = dp(24);
            page.addView(apps, lp);
        }
        home = page;
        root.addView(home, 0, new FrameLayout.LayoutParams(-1, -1));
        home.setVisibility(drawerOpen ? View.GONE : View.VISIBLE);
        tick();
    }

    private void buildDrawer() {
        Configuration c = getResources().getConfiguration();
        boolean big = c.smallestScreenWidthDp >= 600;
        int side = dp(big ? 56 : 24);
        LinearLayout page = column();
        page.setBackgroundColor(Color.BLACK);
        page.setClickable(true);
        page.setPadding(side, dp(big ? 32 : 12), side, 0);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        search = new EditText(this);
        search.setHint("Search");
        search.setContentDescription("Search apps");
        search.setText(query);
        search.setSelection(query.length());
        search.setTextSize(big ? 28 : 24);
        search.setTypeface(LIGHT);
        search.setTextColor(WHITE);
        search.setHintTextColor(GREY);
        search.setBackground(null);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // Without NO_EXTRACT_UI the keyboard takes the whole screen in landscape on small phones.
        search.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setPadding(dp(8), 0, dp(8), 0);
        search.setMinHeight(dp(64));
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString();
                filter();
                if (grid != null) grid.setSelection(0);
            }
        });
        search.setOnEditorActionListener((v, action, key) -> {
            if (!query.trim().isEmpty() && !shown.isEmpty()) open(shown.get(0));
            return true;
        });
        bar.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        TextView more = quiet("Options");
        more.setOnClickListener(v -> options());
        bar.addView(more, wrap());
        page.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout body = new FrameLayout(this);
        grid = new GridView(this);
        // One column on a phone, two on an upright tablet, three or four on its side.
        grid.setNumColumns(Math.max(1, Math.min(4, (c.screenWidthDp - 2 * (big ? 56 : 24)) / 300)));
        grid.setVerticalScrollBarEnabled(false);
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setClipToPadding(false);
        grid.setPadding(0, dp(8), 0, dp(32));
        grid.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int i) {
                return shown.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, ViewGroup parent) {
                TextView t = (TextView) old;
                if (t == null) {
                    t = text("", big ? 22 : 20, WHITE, LIGHT);
                    t.setSingleLine(true);
                    t.setEllipsize(TextUtils.TruncateAt.END);
                    t.setGravity(Gravity.CENTER_VERTICAL);
                    t.setPadding(dp(8), 0, dp(16), 0);
                    t.setLayoutParams(new GridView.LayoutParams(-1, dp(56)));
                    touchable(t, "");
                }
                Entry e = shown.get(i);
                t.setText(e.label);
                t.setContentDescription(e.label);
                t.setOnClickListener(v -> open(e));
                t.setOnLongClickListener(v -> {
                    appMenu(e);
                    return true;
                });
                return t;
            }
        });
        body.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        nothing = text("No app by that name", 20, GREY, LIGHT);
        nothing.setPadding(dp(8), dp(20), 0, 0);
        nothing.setVisibility(View.GONE);
        body.addView(nothing, new FrameLayout.LayoutParams(-2, -2));
        page.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        drawer = page;
        drawer.setVisibility(drawerOpen ? View.VISIBLE : View.GONE);
        root.addView(drawer, new FrameLayout.LayoutParams(-1, -1));
    }

    private void openDrawer() {
        if (drawerOpen) return;
        drawerOpen = true;
        grid.setSelection(0);
        home.setVisibility(View.GONE);
        appear(drawer);
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(root.getWindowToken(), 0);
        search.setText("");
        search.clearFocus();
        drawer.setVisibility(View.GONE);
        appear(home);
    }

    private static void appear(View v) {
        v.setAlpha(0);
        v.setVisibility(View.VISIBLE);
        v.animate().alpha(1).setDuration(120).start();
    }

    private void tick() {
        Date d = new Date();
        Locale l = Locale.getDefault();
        String shape = DateFormat.is24HourFormat(this) ? "HH:mm" : "h:mm";
        time.setText(new java.text.SimpleDateFormat(shape, l).format(d));
        date.setText(new java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(l, "EEEEdMMMM"), l).format(d));
    }

    // ------------------------------------------------------------------ menus

    private void appMenu(Entry e) {
        LinearLayout list = openPanel(e.label);
        int at = favouriteAt(e);
        if (at < 0) {
            item(list, "Put on home screen", () -> {
                favourites.add(e);
                changedHome();
                say(e.label + " is on your home screen");
            });
        } else {
            if (at > 0) item(list, "Move up", () -> {
                Collections.swap(favourites, at, at - 1);
                changedHome();
            });
            if (at < favourites.size() - 1) item(list, "Move down", () -> {
                Collections.swap(favourites, at, at + 1);
                changedHome();
            });
            item(list, "Take off home screen", () -> {
                favourites.remove(at);
                changedHome();
            });
        }
        if (drawerOpen) item(list, "Hide from list", () -> {
            hidden.add(e.id);
            save();
            filter();
            say("Hidden. Options brings it back.");
        });
        item(list, "App info", () -> start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + e.pkg()))));
        boolean builtIn = true;
        try {
            builtIn = (getPackageManager().getApplicationInfo(e.pkg(), 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Exception ignored) {
        }
        if (!builtIn) item(list, "Uninstall", () -> start(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + e.pkg()))));
    }

    private void options() {
        LinearLayout list = openPanel("Options");
        if (!isHomeApp()) item(list, "Make this my home screen", this::askToBeHome);
        else item(list, "Use a different home screen", () -> start(new Intent(Settings.ACTION_HOME_SETTINGS)));
        if (!hidden.isEmpty()) item(list, "Hidden apps", this::hiddenApps);
        item(list, "Tablet settings", () -> start(new Intent(Settings.ACTION_SETTINGS)));
        java.io.File crash = ((App) getApplication()).crashFile();
        if (crash.exists()) item(list, "Copy crash report", () -> {
            try {
                String s = new String(Files.readAllBytes(crash.toPath()), "UTF-8");
                ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Vanta Home", s));
                crash.delete();
                say("Copied");
            } catch (Exception x) {
                say("Couldn't read the report");
            }
        });
    }

    private void hiddenApps() {
        LinearLayout list = openPanel("Tap to bring back");
        boolean any = false;
        for (Entry e : all) {
            if (!hidden.contains(e.id)) continue;
            any = true;
            item(list, e.label, () -> {
                hidden.remove(e.id);
                save();
                filter();
            });
        }
        if (!any) {
            // Everything that was hidden has since been uninstalled.
            hidden.clear();
            save();
            closePanel();
        }
    }

    private void changedHome() {
        save();
        buildHome();
    }

    private LinearLayout openPanel(String title) {
        closePanel();
        FrameLayout shade = new FrameLayout(this);
        shade.setBackgroundColor(0xCC000000);
        shade.setOnClickListener(v -> closePanel());
        shade.setContentDescription("Close");
        LinearLayout card = column();
        card.setClickable(true);
        GradientDrawable box = new GradientDrawable();
        box.setColor(0xFF161616);
        box.setCornerRadius(dp(20));
        card.setBackground(box);
        card.setPadding(dp(16), dp(20), dp(16), dp(12));
        TextView head = text(title, 16, GREY, LIGHT);
        head.setPadding(dp(12), 0, dp(12), dp(8));
        card.addView(head);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = column();
        scroll.addView(list);
        card.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        int wide = Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(48));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(wide, -2, Gravity.CENTER);
        lp.topMargin = lp.bottomMargin = dp(24);
        shade.addView(card, lp);
        panel = shade;
        root.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        appear(panel);
        return list;
    }

    private void closePanel() {
        if (panel == null) return;
        root.removeView(panel);
        panel = null;
    }

    private void item(LinearLayout list, String name, Runnable then) {
        TextView t = text(name, 20, WHITE, LIGHT);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(dp(52));
        t.setPadding(dp(12), 0, dp(12), 0);
        touchable(t, name);
        t.setOnClickListener(v -> {
            closePanel();
            then.run();
        });
        list.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    // ------------------------------------------------------------------ being the home app

    private boolean isHomeApp() {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager roles = (RoleManager) getSystemService(ROLE_SERVICE);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) return roles.isRoleHeld(RoleManager.ROLE_HOME);
        }
        ResolveInfo r = getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        return r != null && r.activityInfo != null && getPackageName().equals(r.activityInfo.packageName);
    }

    private void askToBeHome() {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager roles = (RoleManager) getSystemService(ROLE_SERVICE);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME) && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
                try {
                    startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1);
                    return;
                } catch (Exception ignored) {
                }
            }
        }
        start(new Intent(Settings.ACTION_HOME_SETTINGS));
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        buildHome();
    }

    // ------------------------------------------------------------------ small things

    private void start(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            say("This tablet doesn't allow that");
        }
    }

    private void say(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(-2, -2);
    }

    private TextView text(String s, float size, int colour, Typeface face) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(colour);
        t.setTypeface(face);
        return t;
    }

    private TextView quiet(String s) {
        TextView t = text(s, 18, GREY, LIGHT);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setMinHeight(dp(48));
        t.setPadding(dp(8), 0, dp(16), 0);
        touchable(t, s);
        return t;
    }

    private void touchable(View v, String name) {
        v.setContentDescription(name);
        v.setFocusable(true);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(WHITE);
        shape.setCornerRadius(dp(12));
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, shape));
    }
}
