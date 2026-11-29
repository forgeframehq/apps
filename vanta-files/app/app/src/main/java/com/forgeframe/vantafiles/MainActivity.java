package com.forgeframe.vantafiles;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** The whole app: a side rail of places, and a list on the right that changes with the place picked. */
public final class MainActivity extends Activity {
    private static WeakReference<MainActivity> self = new WeakReference<>(null);

    static MainActivity current() {
        return self.get();
    }

    private static final int REQ_STORAGE = 7;
    private static final int S_DRIVE = 0, S_DOWNLOADS = 1, S_APKS = 2, S_APPS = 3, S_PHONE = 4, S_CLEAN = 5;
    private static final String M_FILES = "files", M_APKS = "apks", M_APPS = "apps", M_CLEAN = "clean", M_LARGEST = "largest", M_PHONE = "phone", M_NONE = "none";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService work = Executors.newSingleThreadExecutor();

    // ---------------------------------------------------------------- state

    private static final class Section {
        final int kind;
        final String label;
        final Drawable icon;
        final Tools.Drive drive;

        Section(int kind, String label, Drawable icon, Tools.Drive drive) {
            this.kind = kind;
            this.label = label;
            this.icon = icon;
            this.drive = drive;
        }
    }

    private static final class Row {
        String title, sub, right;
        Drawable icon;
        Object data;
        int titleColor = Ui.TEXT, rightColor = Ui.DIM;

        Row(String title, String sub, String right, Drawable icon, Object data) {
            this.title = title;
            this.sub = sub;
            this.right = right;
            this.icon = icon;
            this.data = data;
        }
    }

    private static final class AppEntry {
        final ApplicationInfo info;
        final String label, version;

        AppEntry(ApplicationInfo info, String label, String version) {
            this.info = info;
            this.label = label;
            this.version = version;
        }
    }

    private final List<Section> sections = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private Section section;
    private String mode = M_NONE;
    private boolean ready;

    private File root, dir;
    private boolean showHidden;
    private int sort;                                   // 0 name, 1 newest, 2 largest
    private final Map<String, Integer> positions = new HashMap<>();
    private final List<File> clip = new ArrayList<>();
    private boolean clipMove;
    private final Set<File> marked = new LinkedHashSet<>();
    private List<Tools.ApkInfo> apks = new ArrayList<>();

    private PhoneServer server;
    private File lastReceived;
    private File installing;

    // ---------------------------------------------------------------- views

    private ListView rail, list;
    private RailAdapter railAdapter;
    private RowAdapter adapter;
    private TextView title, crumb, hint, empty, phoneAddress, phoneCode, phoneLog, incoming;
    private android.net.nsd.NsdManager.RegistrationListener announce;
    private LinearLayout actions, phonePanel;
    private Button phoneInstall;
    private Overlay overlay;

    private final BroadcastReceiver drivesChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            ui.postDelayed(() -> {
                if (ready) reloadSections();
            }, 1500);
        }
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        self = new WeakReference<>(this);
        buildUi();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_MEDIA_MOUNTED);
        f.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        f.addAction(Intent.ACTION_MEDIA_REMOVED);
        f.addDataScheme("file");
        registerReceiver(drivesChanged, f);
        if (needsPermission()) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        } else {
            start();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        self = new WeakReference<>(this);
        if (!ready) return;
        if (mode.equals(M_APPS)) loadApps();
        else if (mode.equals(M_APKS)) loadApks();
    }

    @Override
    protected void onDestroy() {
        stopServer();
        try {
            unregisterReceiver(drivesChanged);
        } catch (RuntimeException ignored) {
        }
        work.shutdownNow();
        super.onDestroy();
    }

    private boolean needsPermission() {
        return Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQ_STORAGE) return;
        if (needsPermission()) {
            showPermissionHelp();
        } else {
            start();
        }
    }

    private void start() {
        ready = true;
        reloadSections();
        openSection(0);
        startServer();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (ready) startServer();
    }

    @Override
    protected void onStop() {
        stopServer();
        super.onStop();
    }

    private void showPermissionHelp() {
        mode = M_NONE;
        rows.clear();
        adapter.notifyDataSetChanged();
        title.setText("Storage access needed");
        crumb.setText("");
        setEmpty("Vanta Files needs permission to see the files on this TV.");
        setActions(Ui.button(this, "Allow access", v -> requestPermissions(
                        new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE)),
                Ui.button(this, "Open app settings", v -> openAppSettings(getPackageName())));
        actions.getChildAt(0).requestFocus();
    }

    // ---------------------------------------------------------------- layout

    private void buildUi() {
        LinearLayout rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.HORIZONTAL);
        rootView.setBackgroundColor(Ui.BG);

        // left: brand and places
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setBackgroundColor(Ui.RAIL);
        left.setPadding(dp(18), dp(22), dp(14), dp(18));
        TextView brand = Ui.text(this, "VANTA", 24, Ui.TEXT, true);
        brand.setLetterSpacing(0.18f);
        left.addView(brand);
        TextView sub = Ui.text(this, "FILES   " + versionName(), 12, Ui.ACCENT_SOFT, true);
        sub.setLetterSpacing(0.2f);
        sub.setPadding(0, 0, 0, dp(16));
        left.addView(sub);
        rail = new ListView(this);
        styleList(rail);
        railAdapter = new RailAdapter();
        rail.setAdapter(railAdapter);
        rail.setOnItemClickListener((p, v, pos, id) -> openSection(pos));
        left.addView(rail, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        rootView.addView(left, new LinearLayout.LayoutParams(dp(240), ViewGroup.LayoutParams.MATCH_PARENT));

        // right: title, actions, content, hint
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(26), dp(22), dp(28), dp(14));
        title = Ui.line(this, "", 24, Ui.TEXT, true);
        right.addView(title);
        crumb = Ui.line(this, "", 13, Ui.ACCENT_SOFT, false);
        crumb.setPadding(0, dp(2), 0, dp(10));
        right.addView(crumb);
        actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        right.addView(actions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout content = new FrameLayout(this);
        content.setPadding(0, dp(12), 0, 0);
        list = new ListView(this);
        styleList(list);
        adapter = new RowAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> onRowClick(pos));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            onRowMenu(pos);
            return true;
        });
        content.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        empty = Ui.text(this, "", 16, Ui.DIM, false);
        empty.setPadding(dp(6), dp(18), dp(6), 0);
        content.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        phonePanel = buildPhonePanel();
        phonePanel.setVisibility(View.GONE);
        content.addView(phonePanel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        right.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        incoming = Ui.line(this, "", 14, Ui.TEXT, true);
        incoming.setBackground(Ui.round(this, Ui.TILE_FOCUS, Ui.ACCENT, 10, 1));
        incoming.setPadding(dp(14), dp(8), dp(14), dp(8));
        incoming.setVisibility(View.GONE);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(0, dp(8), 0, 0);
        right.addView(incoming, ilp);
        hint = Ui.line(this, "OK to open   ·   Hold OK or press Menu for options   ·   Back to go up", 12, Ui.DIM, false);
        hint.setPadding(0, dp(8), 0, 0);
        right.addView(hint);
        rootView.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        FrameLayout host = new FrameLayout(this);
        host.setBackgroundColor(Ui.BG);
        host.addView(rootView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new Overlay(this, host, rootView);
        setContentView(host);
    }

    /** The focus box is drawn only on the list the remote is in, so it is always clear which side is active. */
    private void styleList(ListView l) {
        final Drawable on = Ui.listSelector(this);
        final Drawable off = new ColorDrawable(0x00000000);
        l.setSelector(off);
        l.setOnFocusChangeListener((v, has) -> {
            l.setSelector(has ? on : off);
            l.invalidate();
            if (railAdapter != null) ui.post(railAdapter::notifyDataSetChanged);
        });
        l.setDrawSelectorOnTop(false);
        l.setDivider(new ColorDrawable(0x00000000));
        l.setDividerHeight(dp(4));
        l.setItemsCanFocus(false);
        l.setCacheColorHint(0);
        l.setVerticalScrollBarEnabled(false);
        l.setOverScrollMode(View.OVER_SCROLL_NEVER);
    }

    private LinearLayout buildPhonePanel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView app = Ui.text(this, "Easiest: the Vanta Send app on your phone finds this TV by itself. Choose this TV, enter the code once, then send from the app or from Share in your Gallery or Files.", 16, Ui.TEXT, false);
        app.setPadding(0, 0, 0, dp(14));
        p.addView(app);
        p.addView(Ui.text(this, "Or, on any phone or computer on the same Wi-Fi, open this address in the browser:", 16, Ui.DIM, false));
        phoneAddress = Ui.text(this, "", 34, Ui.TEXT, true);
        phoneAddress.setPadding(0, dp(8), 0, dp(8));
        p.addView(phoneAddress);
        p.addView(Ui.text(this, "and enter this code:", 16, Ui.DIM, false));
        phoneCode = Ui.text(this, "", 40, Ui.ACCENT_SOFT, true);
        phoneCode.setLetterSpacing(0.3f);
        phoneCode.setPadding(0, dp(4), 0, dp(12));
        p.addView(phoneCode);
        p.addView(Ui.text(this, "Files you send are saved in the Download folder. The code stays the same, so your phone only asks once. Vanta Files receives whenever it is open.", 14, Ui.DIM, false));
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(14), 0, dp(10));
        phoneInstall = Ui.button(this, "Install received APK", v -> {
            if (lastReceived != null) askInstall(lastReceived);
        });
        phoneInstall.setVisibility(View.GONE);
        buttons.addView(phoneInstall, gap());
        buttons.addView(Ui.button(this, "Open Download folder", v -> openDownloads()), gap());
        buttons.addView(Ui.button(this, "New code", v -> overlay.confirm("Make a new code?", "Phones that already know the old code will ask for the new one.", "New code", false, () -> {
            getSharedPreferences("vf", MODE_PRIVATE).edit().putString("code", newCode()).apply();
            stopServer();
            startServer();
            showPhone();
        })), gap());
        p.addView(buttons);
        phoneLog = Ui.text(this, "", 14, Ui.TEXT, false);
        ScrollView s = new ScrollView(this);
        s.addView(phoneLog);
        p.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return p;
    }

    private LinearLayout.LayoutParams gap() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(10), 0);
        return lp;
    }

    private void setActions(View... buttons) {
        actions.removeAllViews();
        for (View b : buttons) {
            if (b != null) actions.addView(b, gap());
        }
        actions.setVisibility(actions.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void setEmpty(String text) {
        empty.setText(text == null ? "" : text);
        empty.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showRows(List<Row> newRows, int select, String emptyText) {
        rows.clear();
        rows.addAll(newRows);
        adapter.notifyDataSetChanged();
        list.setVisibility(View.VISIBLE);
        phonePanel.setVisibility(View.GONE);
        setEmpty(rows.isEmpty() ? emptyText : null);
        if (!rows.isEmpty()) {
            list.setSelection(Math.max(0, Math.min(select, rows.size() - 1)));
        }
    }

    // ---------------------------------------------------------------- places

    private void reloadSections() {
        String keep = section == null ? null : section.label;
        sections.clear();
        for (Tools.Drive d : Tools.drives(this)) {
            sections.add(new Section(S_DRIVE, d.name, TypeIcon.drive(d.removable), d));
        }
        sections.add(new Section(S_DOWNLOADS, "Downloads", TypeIcon.folder(), null));
        sections.add(new Section(S_APKS, "APK files", new TypeIcon(TypeIcon.GLYPH, "APK", 0xFF3DDC84), null));
        sections.add(new Section(S_APPS, "Apps", new TypeIcon(TypeIcon.GLYPH, "APP", Ui.ACCENT_SOFT), null));
        sections.add(new Section(S_PHONE, "Send from phone", new TypeIcon(TypeIcon.GLYPH, "WEB", 0xFF2EC4FF), null));
        sections.add(new Section(S_CLEAN, "Clean up", new TypeIcon(TypeIcon.GLYPH, "FREE", 0xFFFFB020), null));
        railAdapter.notifyDataSetChanged();
        if (keep != null) {
            boolean found = false;
            for (Section s : sections) {
                if (s.label.equals(keep)) {
                    section = s;
                    found = true;
                }
            }
            if (!found && section != null && section.kind == S_DRIVE) {
                toast("That drive was removed.");
                openSection(0);
            }
        }
    }

    private void openSection(int pos) {
        if (pos < 0 || pos >= sections.size()) return;
        Section s = sections.get(pos);
        section = s;
        marked.clear();
        railAdapter.notifyDataSetChanged();
        switch (s.kind) {
            case S_DRIVE:
                root = s.drive.root;
                openDir(root, null);
                break;
            case S_DOWNLOADS:
                openDownloads();
                return;
            case S_APKS:
                loadApks();
                break;
            case S_APPS:
                loadApps();
                break;
            case S_PHONE:
                showPhone();
                return;
            case S_CLEAN:
            default:
                loadClean();
                break;
        }
        if (!rows.isEmpty()) list.requestFocus();
    }

    private void openDownloads() {
        File d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        selectRail(S_DOWNLOADS);
        root = d;
        openDir(d, null);
        list.requestFocus();
    }

    private void focusRail() {
        int i = sections.indexOf(section);
        rail.requestFocus();
        if (i >= 0) rail.setSelection(i);
    }

    private void selectRail(int kind) {
        for (Section s : sections) {
            if (s.kind == kind) section = s;
        }
        railAdapter.notifyDataSetChanged();
    }

    private Section driveFor(File f) {
        Section best = null;
        for (Section s : sections) {
            if (s.kind == S_DRIVE && Tools.inside(f, s.drive.root)) {
                if (best == null || s.drive.root.getPath().length() > best.drive.root.getPath().length()) best = s;
            }
        }
        return best;
    }

    /** Opens the folder holding f, on the drive it lives on, with f selected. */
    private void showInFolder(File f) {
        Section s = driveFor(f);
        if (s == null) return;
        section = s;
        root = s.drive.root;
        railAdapter.notifyDataSetChanged();
        openDir(f.getParentFile(), f);
        list.requestFocus();
    }

    // ---------------------------------------------------------------- browsing

    private void openDir(File d, File select) {
        if (dir != null && mode.equals(M_FILES)) positions.put(dir.getPath(), list.getSelectedItemPosition());
        mode = M_FILES;
        dir = d;
        String rel = root == null ? "" : root.toURI().relativize(d.toURI()).getPath();
        title.setText(section == null ? d.getName() : section.label);
        crumb.setText(rel.isEmpty() ? d.getPath() : rel.replaceAll("/$", "").replace("/", "   ›   "));
        hint.setText("OK to open   ·   Hold OK or press Menu for options   ·   Back to go up");
        fileActions();
        File[] raw = d.listFiles();
        if (raw == null) {
            showRows(new ArrayList<>(), 0, "This folder cannot be opened. The TV does not let apps look inside it.");
            return;
        }
        List<File> files = Tools.children(d, showHidden);
        Collections.sort(files, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            if (sort == 1) return Long.compare(b.lastModified(), a.lastModified());
            if (sort == 2 && !a.isDirectory()) return Long.compare(b.length(), a.length());
            return a.getName().compareToIgnoreCase(b.getName());
        });
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        List<Row> out = new ArrayList<>();
        int pick = 0;
        for (File f : files) {
            String subText;
            String right = "";
            if (f.isDirectory()) {
                String[] inner = files.size() < 400 ? f.list() : null;
                subText = inner == null ? "Folder" : inner.length == 1 ? "1 item" : inner.length + " items";
            } else {
                subText = df.format(new Date(f.lastModified()));
                right = Ui.size(f.length());
            }
            Row r = new Row(f.getName(), subText, right, TypeIcon.forFile(f), f);
            if (marked.contains(f)) {
                r.title = "✓  " + f.getName();
                r.titleColor = Ui.ACCENT_SOFT;
            }
            if (select != null && f.equals(select)) pick = out.size();
            out.add(r);
        }
        if (select == null) {
            Integer saved = positions.get(d.getPath());
            if (saved != null) pick = saved;
        }
        showRows(out, pick, "This folder is empty.");
    }

    private void fileActions() {
        String sortName = sort == 0 ? "Name" : sort == 1 ? "Newest" : "Largest";
        Button paste = null;
        if (!clip.isEmpty()) {
            paste = Ui.button(this, (clipMove ? "Move " : "Paste ") + clip.size() + " here", v -> paste());
            paste.setTextColor(Ui.ACCENT_SOFT);
        }
        Button clear = marked.isEmpty() ? null : Ui.button(this, "Clear " + marked.size() + " selected", v -> {
            marked.clear();
            openDir(dir, null);
        });
        setActions(paste, clear,
                Ui.button(this, "Up", v -> goUp()),
                Ui.button(this, "New folder", v -> newFolder()),
                Ui.button(this, "Sort: " + sortName, v -> {
                    sort = (sort + 1) % 3;
                    openDir(dir, null);
                    actions.getChildAt(actions.getChildCount() - 2).requestFocus();
                }),
                Ui.button(this, "Hidden files: " + (showHidden ? "on" : "off"), v -> {
                    showHidden = !showHidden;
                    openDir(dir, null);
                    actions.getChildAt(actions.getChildCount() - 1).requestFocus();
                }));
    }

    private boolean goUp() {
        if (!mode.equals(M_FILES) || dir == null || root == null || dir.equals(root) || !Tools.inside(dir, root)) return false;
        File child = dir;
        positions.remove(dir.getPath());
        openDir(dir.getParentFile(), child);
        list.requestFocus();
        return true;
    }

    private void onRowClick(int pos) {
        if (pos < 0 || pos >= rows.size()) return;
        Object data = rows.get(pos).data;
        switch (mode) {
            case M_FILES:
            case M_LARGEST:
                File f = (File) data;
                if (f.isDirectory()) {
                    openDir(f, null);
                } else {
                    openFile(f);
                }
                break;
            case M_APKS:
                askInstall(((Tools.ApkInfo) data).file);
                break;
            case M_APPS:
                appMenu((AppEntry) data);
                break;
            case M_CLEAN:
                cleanAction(data);
                break;
            default:
                break;
        }
    }

    private void onRowMenu(int pos) {
        if (pos < 0 || pos >= rows.size()) return;
        Object data = rows.get(pos).data;
        switch (mode) {
            case M_FILES:
            case M_LARGEST:
                fileMenu((File) data);
                break;
            case M_APKS:
                apkMenu((Tools.ApkInfo) data);
                break;
            case M_APPS:
                appMenu((AppEntry) data);
                break;
            case M_CLEAN:
                cleanAction(data);
                break;
            default:
                break;
        }
    }

    private void openFile(File f) {
        switch (Tools.kind(f)) {
            case Tools.APK:
                askInstall(f);
                break;
            case Tools.IMAGE:
                showImage(f);
                break;
            case Tools.TEXT:
                showText(f);
                break;
            default:
                openWith(f);
                break;
        }
    }

    private void openWith(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FilesProvider.uri(f), Tools.mime(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            String ext = Tools.ext(f.getName());
            int k = Tools.kind(f);
            String advice = k == Tools.VIDEO || k == Tools.AUDIO ? " A player such as VLC can play most video and audio files." : "";
            message("Nothing can open this", "No app on this TV opens " + (ext.isEmpty() ? "this kind of file" : "." + ext + " files") + "." + advice);
        }
    }

    // ---------------------------------------------------------------- file menu and operations

    private void fileMenu(File f) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (!marked.isEmpty()) {
            final List<File> sel = new ArrayList<>(marked);
            labels.add(marked.contains(f) ? "Unselect " + f.getName() : "Select " + f.getName());
            runs.add(() -> toggleMark(f));
            labels.add("Copy " + sel.size() + " selected");
            runs.add(() -> toClip(sel, false));
            labels.add("Move " + sel.size() + " selected");
            runs.add(() -> toClip(sel, true));
            labels.add("Delete " + sel.size() + " selected");
            runs.add(() -> confirmDelete(sel));
            labels.add("Clear selection");
            runs.add(() -> {
                marked.clear();
                refresh();
            });
        } else {
            if (f.isDirectory()) {
                labels.add("Open");
                runs.add(() -> openDir(f, null));
            } else {
                labels.add("Open");
                runs.add(() -> openFile(f));
                if (Tools.kind(f) == Tools.APK) {
                    labels.add("Install");
                    runs.add(() -> askInstall(f));
                }
                if (Tools.kind(f) == Tools.VIDEO || Tools.kind(f) == Tools.AUDIO || Tools.kind(f) == Tools.IMAGE) {
                    labels.add("Open with another app");
                    runs.add(() -> openWith(f));
                }
            }
            if (mode.equals(M_LARGEST)) {
                labels.add("Show in folder");
                runs.add(() -> showInFolder(f));
            }
            final List<File> one = Collections.singletonList(f);
            labels.add("Copy");
            runs.add(() -> toClip(one, false));
            labels.add("Move");
            runs.add(() -> toClip(one, true));
            labels.add("Rename");
            runs.add(() -> rename(f));
            labels.add("Delete");
            runs.add(() -> confirmDelete(one));
            if (mode.equals(M_FILES)) {
                labels.add("Select (for several at once)");
                runs.add(() -> toggleMark(f));
            }
            labels.add("Details");
            runs.add(() -> details(f));
        }
        menu(f.getName(), labels, runs);
    }

    private void toggleMark(File f) {
        if (!marked.remove(f)) marked.add(f);
        refresh();
    }

    private void toClip(List<File> files, boolean move) {
        clip.clear();
        clip.addAll(files);
        clipMove = move;
        marked.clear();
        toast((move ? "Ready to move " : "Ready to copy ") + files.size() + ". Open the folder you want and choose \"" + (move ? "Move" : "Paste") + " here\".");
        refresh();
    }

    private void refresh() {
        if (mode.equals(M_FILES) && dir != null) {
            int keep = list.getSelectedItemPosition();
            File current = keep >= 0 && keep < rows.size() ? (File) rows.get(keep).data : null;
            openDir(dir, current);
        } else if (mode.equals(M_LARGEST)) {
            loadClean();
        }
    }

    private void paste() {
        if (clip.isEmpty() || dir == null) return;
        final List<File> items = new ArrayList<>(clip);
        final boolean move = clipMove;
        final File target = dir;
        runTask(move ? "Moving" : "Copying", p -> Tools.transfer(items, target, move, p), () -> {
            clip.clear();
            toast(move ? "Moved." : "Copied.");
            openDir(target, null);
            list.requestFocus();
        });
    }

    private void confirmDelete(List<File> files) {
        String what = files.size() == 1 ? "\"" + files.get(0).getName() + "\"" : files.size() + " items";
        overlay.confirm("Delete " + what + "?", "This cannot be undone.", "Delete", true, () -> runTask("Deleting", p -> {
            int i = 0;
            for (File f : files) {
                if (!Tools.delete(f)) throw new IOException("Could not delete " + f.getName() + ". The TV may not allow changes on this drive.");
                if (!p.step(++i, files.size(), f.getName())) throw new Tools.Cancelled();
            }
        }, () -> {
            marked.removeAll(files);
            clip.removeAll(files);
            toast("Deleted.");
            refresh();
            if (mode.equals(M_APKS)) loadApks();
        }));
    }

    private void rename(File f) {
        ask("Rename", f.getName(), name -> {
            String n = name.trim();
            if (n.isEmpty() || n.contains("/")) {
                toast("That name is not allowed.");
                return;
            }
            File to = new File(f.getParentFile(), n);
            if (to.exists()) {
                toast("Something with that name is already here.");
            } else if (!f.renameTo(to)) {
                toast("Could not rename. The TV may not allow changes on this drive.");
            } else {
                if (mode.equals(M_FILES)) openDir(dir, to);
                else refresh();
            }
        });
    }

    private void newFolder() {
        if (dir == null) return;
        ask("New folder", "New folder", name -> {
            String n = name.trim();
            if (n.isEmpty() || n.contains("/")) {
                toast("That name is not allowed.");
                return;
            }
            File f = new File(dir, n);
            if (f.exists()) {
                toast("Something with that name is already here.");
            } else if (!f.mkdirs()) {
                toast("Could not create the folder. The TV may not allow changes on this drive.");
            } else {
                openDir(dir, f);
                list.requestFocus();
            }
        });
    }

    private void details(File f) {
        work.execute(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append(f.getPath()).append("\n\n");
            if (f.isDirectory()) {
                sb.append("Size: ").append(Ui.size(Tools.size(f))).append("\nFiles: ").append(Tools.count(f));
            } else {
                sb.append("Size: ").append(Ui.size(f.length()));
            }
            sb.append("\nChanged: ").append(DateFormat.getDateTimeInstance().format(new Date(f.lastModified())));
            if (Tools.kind(f) == Tools.APK) {
                Tools.ApkInfo a = Tools.apkInfo(getPackageManager(), f);
                if (!a.broken()) {
                    sb.append("\n\nApp: ").append(a.label).append("\nVersion: ").append(a.version).append("\nPackage: ").append(a.pkg).append("\n").append(a.status());
                }
            }
            ui.post(() -> message(f.getName(), sb.toString()));
        });
    }

    // ---------------------------------------------------------------- viewers

    private void showImage(File start) {
        List<File> images = new ArrayList<>();
        File parent = start.getParentFile();
        if (parent != null) {
            for (File f : Tools.children(parent, showHidden)) {
                if (f.isFile() && Tools.kind(f) == Tools.IMAGE) images.add(f);
            }
            Collections.sort(images, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        }
        if (images.isEmpty()) images.add(start);
        final int[] index = {Math.max(0, images.indexOf(start))};
        Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.BG);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        frame.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView caption = Ui.line(this, "", 14, Ui.TEXT, false);
        caption.setBackgroundColor(0xAA000000);
        caption.setPadding(dp(16), dp(8), dp(16), dp(8));
        frame.addView(caption, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));
        d.setContentView(frame);
        Runnable load = () -> {
            File f = images.get(index[0]);
            caption.setText((index[0] + 1) + " / " + images.size() + "    " + f.getName() + (images.size() > 1 ? "    ◀ ▶" : ""));
            work.execute(() -> {
                Bitmap b = decode(f, 1920, 1080);
                ui.post(() -> {
                    if (b == null) {
                        img.setImageDrawable(null);
                        caption.setText(f.getName() + "    (this picture cannot be shown)");
                    } else {
                        img.setImageBitmap(b);
                    }
                });
            });
        };
        d.setOnKeyListener((dialog, code, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT && index[0] < images.size() - 1) {
                index[0]++;
                load.run();
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && index[0] > 0) {
                index[0]--;
                load.run();
                return true;
            }
            return false;
        });
        d.show();
        load.run();
    }

    private static Bitmap decode(File f, int maxW, int maxH) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= maxW || o.outHeight / (sample * 2) >= maxH) sample *= 2;
            BitmapFactory.Options real = new BitmapFactory.Options();
            real.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getPath(), real);
        } catch (OutOfMemoryError | RuntimeException e) {
            return null;
        }
    }

    private void showText(File f) {
        work.execute(() -> {
            String body;
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[64 * 1024];
                int r;
                while ((r = in.read(buf)) > 0 && b.size() < 512 * 1024) b.write(buf, 0, r);
                body = new String(b.toByteArray(), StandardCharsets.UTF_8);
                if (f.length() > 512 * 1024) body += "\n\n… (only the first 512 KB is shown)";
            } catch (IOException e) {
                body = "This file cannot be read: " + e.getMessage();
            }
            final String text = body;
            ui.post(() -> {
                Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setBackgroundColor(Ui.BG);
                box.setPadding(dp(28), dp(20), dp(28), dp(16));
                box.addView(Ui.line(this, f.getName(), 20, Ui.TEXT, true));
                ScrollView s = new ScrollView(this);
                s.setFocusable(true);
                s.setPadding(0, dp(10), 0, 0);
                TextView t = Ui.text(this, text, 14, 0xFFE8ECF0, false);
                t.setTypeface(Typeface.MONOSPACE);
                s.addView(t);
                box.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
                d.setContentView(box);
                d.show();
                s.requestFocus();
            });
        });
    }

    // ---------------------------------------------------------------- installing

    private void askInstall(File f) {
        work.execute(() -> {
            Tools.ApkInfo a = Tools.apkInfo(getPackageManager(), f);
            ui.post(() -> {
                if (a.broken()) {
                    message("Cannot install", f.getName() + " is not a valid APK file. It may be incomplete; download it again.");
                    return;
                }
                String verb = a.isUpdate() ? "Update" : a.installed() ? "Reinstall" : "Install";
                overlay.confirm(a.label + "  " + a.version, a.status() + "\n\n" + f.getName() + "  (" + Ui.size(f.length()) + ")"
                                + (a.installed() ? "\n\nInstalling over the existing app keeps its settings and data." : ""),
                        verb, false, () -> startInstall(f));
            });
        });
    }

    private void startInstall(File f) {
        if (!Installer.allowed(this)) {
            overlay.confirm("Allow Vanta Files to install apps",
                    "The TV needs your permission once.\n\nOn Fire TV: Settings  ›  My Fire TV  ›  Developer options  ›  Install unknown apps  ›  Vanta Files  ›  On.\n\nThen come back and choose Install again.",
                    "Open settings", false, () -> {
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                        } catch (RuntimeException e) {
                            openAppSettings(getPackageName());
                        }
                    });
            return;
        }
        installing = f;
        toast("Installing " + f.getName() + " …");
        work.execute(() -> {
            try {
                Installer.install(this, f);
            } catch (IOException e) {
                ui.post(() -> message("Install failed", "The APK could not be handed to the installer.\n\n" + e.getMessage()));
            }
        });
    }

    /** Called by InstallResultReceiver. */
    void onInstallFinished(boolean ok, int status, String msg, String pkg) {
        ui.post(() -> {
            final File f = installing;
            installing = null;
            if (!ok) {
                message("Install failed", Installer.reason(status, msg));
                return;
            }
            if (f != null && f.exists()) {
                overlay.choose("Installed", "Delete " + f.getName() + " to free " + Ui.size(f.length()) + "?",
                        new String[]{"Delete the APK file", "Keep it"}, new Runnable[]{() -> {
                            //noinspection ResultOfMethodCallIgnored
                            f.delete();
                            refresh();
                            if (mode.equals(M_APKS)) loadApks();
                        }, null}, -1, 0);
            } else {
                toast("Installed.");
            }
            if (mode.equals(M_APKS)) loadApks();
        });
    }

    // ---------------------------------------------------------------- APK files

    private void loadApks() {
        mode = M_APKS;
        title.setText("APK files");
        crumb.setText("Every APK on this TV and plugged-in drives, newest first");
        hint.setText("OK to install   ·   Hold OK or press Menu for options");
        setActions(Ui.button(this, "Look again", v -> loadApks()));
        showRows(new ArrayList<>(), 0, "Looking for APK files …");
        List<Tools.Drive> drives = Tools.drives(this);
        work.execute(() -> {
            PackageManager pm = getPackageManager();
            List<Tools.ApkInfo> found = new ArrayList<>();
            for (File f : Tools.findApks(drives)) found.add(Tools.apkInfo(pm, f));
            List<Row> out = new ArrayList<>();
            long leftoverSize = 0;
            int leftoverCount = 0;
            for (Tools.ApkInfo a : found) {
                Drawable icon = apkIcon(pm, a);
                String parent = a.file.getParentFile() == null ? "" : a.file.getParentFile().getName();
                Row r = new Row(a.broken() ? a.file.getName() : a.label + "   " + a.version, a.status() + "   ·   " + parent + "/" + a.file.getName(),
                        Ui.size(a.file.length()), icon, a);
                if (a.isUpdate() || !a.installed() && !a.broken()) r.rightColor = Ui.GOOD;
                if (a.broken()) r.titleColor = Ui.DANGER;
                if (a.leftover()) {
                    leftoverSize += a.file.length();
                    leftoverCount++;
                }
                out.add(r);
            }
            final long size = leftoverSize;
            final int count = leftoverCount;
            ui.post(() -> {
                if (!mode.equals(M_APKS)) return;
                apks = found;
                Button clean = count == 0 ? null : Ui.button(this, "Delete " + count + " no longer needed (" + Ui.size(size) + ")", v -> deleteLeftovers());
                setActions(Ui.button(this, "Look again", v -> loadApks()), clean);
                showRows(out, 0, "No APK files found.");
            });
        });
    }

    private Drawable apkIcon(PackageManager pm, Tools.ApkInfo a) {
        if (!a.broken()) {
            try {
                PackageInfo p = pm.getPackageArchiveInfo(a.file.getPath(), 0);
                if (p != null && p.applicationInfo != null) {
                    p.applicationInfo.sourceDir = a.file.getPath();
                    p.applicationInfo.publicSourceDir = a.file.getPath();
                    return p.applicationInfo.loadIcon(pm);
                }
            } catch (RuntimeException ignored) {
            }
        }
        return TypeIcon.forFile(a.file);
    }

    private void apkMenu(Tools.ApkInfo a) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (!a.broken()) {
            labels.add(a.isUpdate() ? "Update" : a.installed() ? "Reinstall" : "Install");
            runs.add(() -> askInstall(a.file));
        }
        labels.add("Show in folder");
        runs.add(() -> showInFolder(a.file));
        labels.add("Delete file");
        runs.add(() -> confirmDelete(Collections.singletonList(a.file)));
        labels.add("Details");
        runs.add(() -> details(a.file));
        menu(a.broken() ? a.file.getName() : a.label, labels, runs);
    }

    private void deleteLeftovers() {
        List<File> files = new ArrayList<>();
        for (Tools.ApkInfo a : apks) {
            if (a.leftover()) files.add(a.file);
        }
        if (files.isEmpty()) return;
        confirmDelete(files);
    }

    // ---------------------------------------------------------------- apps

    private void loadApps() {
        mode = M_APPS;
        title.setText("Apps");
        crumb.setText("Apps installed on this TV");
        hint.setText("OK for options: open, clear cache, uninstall, save a copy");
        setActions(Ui.button(this, "Refresh", v -> loadApps()));
        if (rows.isEmpty() || !(rows.get(0).data instanceof AppEntry)) showRows(new ArrayList<>(), 0, "Loading apps …");
        final int keep = list.getSelectedItemPosition();
        work.execute(() -> {
            PackageManager pm = getPackageManager();
            List<AppEntry> apps = new ArrayList<>();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
                if (system) continue;
                String version = "";
                try {
                    PackageInfo p = pm.getPackageInfo(ai.packageName, 0);
                    version = p.versionName == null ? "" : p.versionName;
                } catch (PackageManager.NameNotFoundException ignored) {
                }
                apps.add(new AppEntry(ai, ai.loadLabel(pm).toString(), version));
            }
            Collections.sort(apps, (a, b) -> a.label.compareToIgnoreCase(b.label));
            List<Row> out = new ArrayList<>();
            for (AppEntry e : apps) {
                Drawable icon;
                try {
                    icon = e.info.loadIcon(pm);
                } catch (RuntimeException ex) {
                    icon = TypeIcon.forFile(new File("app.apk"));
                }
                out.add(new Row(e.label, (e.version.isEmpty() ? "" : "Version " + e.version + "   ·   ") + e.info.packageName,
                        Ui.size(new File(e.info.sourceDir).length()), icon, e));
            }
            ui.post(() -> {
                if (!mode.equals(M_APPS)) return;
                showRows(out, keep < 0 ? 0 : keep, "No apps found.");
            });
        });
    }

    private void appMenu(AppEntry e) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        PackageManager pm = getPackageManager();
        Intent launch = pm.getLeanbackLaunchIntentForPackage(e.info.packageName);
        if (launch == null) launch = pm.getLaunchIntentForPackage(e.info.packageName);
        final Intent open = launch;
        if (open != null) {
            labels.add("Open");
            runs.add(() -> {
                try {
                    startActivity(open);
                } catch (RuntimeException ex) {
                    toast("That app could not be opened.");
                }
            });
        }
        labels.add("Clear cache or data (app settings)");
        runs.add(() -> openAppSettings(e.info.packageName));
        labels.add("Save a copy of the APK to Download");
        runs.add(() -> backupApk(e));
        if (!e.info.packageName.equals(getPackageName())) {
            labels.add("Uninstall");
            runs.add(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + e.info.packageName)));
                } catch (RuntimeException ex) {
                    openAppSettings(e.info.packageName);
                }
            });
        }
        menu(e.label + (e.version.isEmpty() ? "" : "  " + e.version), labels, runs);
    }

    private void backupApk(AppEntry e) {
        File src = new File(e.info.sourceDir);
        File folder = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "App backups");
        String name = (e.label + (e.version.isEmpty() ? "" : "-" + e.version)).replaceAll("[\\\\/:*?\"<>|]", "_") + ".apk";
        runTask("Saving", p -> {
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Could not create Download/App backups.");
            File out = new File(folder, name);
            File part = new File(folder, name + ".part");
            long total = src.length(), done = 0;
            try (InputStream in = new FileInputStream(src); java.io.OutputStream o = new java.io.FileOutputStream(part)) {
                byte[] buf = new byte[256 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) {
                    o.write(buf, 0, r);
                    done += r;
                    if (!p.step(done, total, name)) {
                        o.close();
                        //noinspection ResultOfMethodCallIgnored
                        part.delete();
                        throw new Tools.Cancelled();
                    }
                }
            }
            if (out.exists() && !out.delete()) throw new IOException("An older copy could not be replaced.");
            if (!part.renameTo(out)) throw new IOException("The copy could not be finished.");
        }, () -> message("Saved", "Download / App backups / " + name + "\n\nApps split into several parts (common for Play Store apps) are saved as their main part only, which may not install on its own."));
    }

    private void openAppSettings(String pkg) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
        } catch (RuntimeException e) {
            toast("The TV's app settings could not be opened.");
        }
    }

    // ---------------------------------------------------------------- send from phone

    private void showPhone() {
        mode = M_PHONE;
        title.setText("Send from phone");
        crumb.setText("Move files between your phone and this TV over Wi-Fi");
        hint.setText("Vanta Files receives on any screen while it is open   ·   Back to leave");
        setActions();
        rows.clear();
        adapter.notifyDataSetChanged();
        list.setVisibility(View.GONE);
        setEmpty(null);
        phonePanel.setVisibility(View.VISIBLE);
        if (server == null) startServer();
        if (server == null) {
            phoneAddress.setText("Could not start");
            phoneCode.setText("");
        } else {
            phoneAddress.setText(server.address());
            phoneCode.setText(server.code);
        }
        View focus = phoneInstall.getVisibility() == View.VISIBLE ? phoneInstall : ((ViewGroup) phoneInstall.getParent()).getChildAt(1);
        focus.requestFocus();
    }

    private static String newCode() {
        return String.format(Locale.US, "%04d", new java.security.SecureRandom().nextInt(10000));
    }

    private String code() {
        android.content.SharedPreferences prefs = getSharedPreferences("vf", MODE_PRIVATE);
        String c = prefs.getString("code", null);
        if (c == null) {
            c = newCode();
            prefs.edit().putString("code", c).apply();
        }
        return c;
    }

    private String tvName() {
        String n = null;
        try {
            n = Settings.Global.getString(getContentResolver(), "device_name");
        } catch (RuntimeException ignored) {
        }
        return n == null || n.trim().isEmpty() ? Build.MODEL : n.trim();
    }

    /** Runs while the app is open, so a phone can send at any time, not only from the phone screen. */
    private void startServer() {
        if (server != null) return;
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        server = new PhoneServer(this, downloads, readPage(), code(), tvName(), new PhoneServer.Listener() {
            @Override
            public void onReceived(File file) {
                ui.post(() -> received(file));
            }

            @Override
            public void onLog(String line) {
                ui.post(() -> log(line));
            }

            @Override
            public void onProgress(String name, long done, long total) {
                ui.post(() -> {
                    incoming.setText("Receiving " + name + " from phone   " + (total > 0 ? done * 100 / total + "%" : Ui.size(done)));
                    incoming.setVisibility(View.VISIBLE);
                });
            }
        });
        try {
            server.start();
        } catch (IOException e) {
            server = null;
            log("The TV could not open a connection for your phone: " + e.getMessage());
            return;
        }
        if (phoneLog.getText().length() == 0) log("Waiting for your phone …");
        announce(server.port);
    }

    /** Tells phones on the Wi-Fi that Vanta Files is here (network service discovery), so Vanta Send can list it. */
    private void announce(int port) {
        try {
            android.net.nsd.NsdServiceInfo info = new android.net.nsd.NsdServiceInfo();
            info.setServiceName(tvName());
            info.setServiceType("_vantafiles._tcp");
            info.setPort(port);
            android.net.nsd.NsdManager nsd = (android.net.nsd.NsdManager) getSystemService(Context.NSD_SERVICE);
            announce = new android.net.nsd.NsdManager.RegistrationListener() {
                @Override
                public void onRegistrationFailed(android.net.nsd.NsdServiceInfo i, int err) {
                    ui.post(() -> log("Phones will need the address (announcing failed, " + err + ")."));
                }

                @Override
                public void onUnregistrationFailed(android.net.nsd.NsdServiceInfo i, int err) {
                }

                @Override
                public void onServiceRegistered(android.net.nsd.NsdServiceInfo i) {
                }

                @Override
                public void onServiceUnregistered(android.net.nsd.NsdServiceInfo i) {
                }
            };
            nsd.registerService(info, android.net.nsd.NsdManager.PROTOCOL_DNS_SD, announce);
        } catch (RuntimeException e) {
            announce = null;
        }
    }

    private void received(File f) {
        incoming.setVisibility(View.GONE);
        log("Received " + f.getName() + "  (" + Ui.size(f.length()) + ")");
        lastReceived = f;
        boolean apk = Tools.kind(f) == Tools.APK;
        phoneInstall.setVisibility(apk ? View.VISIBLE : View.GONE);
        if (mode.equals(M_FILES) && dir != null && dir.equals(f.getParentFile())) refresh();
        if (apk) {
            overlay.choose("Received from your phone", f.getName() + "  (" + Ui.size(f.length()) + ")",
                    new String[]{"Install", "Show in Download", "Later"},
                    new Runnable[]{() -> askInstall(f), () -> showInFolder(f), null}, -1, 0);
        } else {
            toast("Received " + f.getName() + ". It is in the Download folder.");
        }
    }

    private void log(String line) {
        String time = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date());
        phoneLog.setText(time + "   " + line + "\n" + phoneLog.getText());
    }

    private String readPage() {
        try (InputStream in = getResources().openRawResource(R.raw.phone)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) b.write(buf, 0, r);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "<h1>Vanta Files</h1>";
        }
    }

    private void stopServer() {
        if (announce != null) {
            try {
                ((android.net.nsd.NsdManager) getSystemService(Context.NSD_SERVICE)).unregisterService(announce);
            } catch (RuntimeException ignored) {
            }
            announce = null;
        }
        if (server != null) {
            server.stop();
            server = null;
        }
        if (incoming != null) incoming.setVisibility(View.GONE);
    }

    // ---------------------------------------------------------------- clean up

    private static final String C_LEFTOVERS = "leftovers", C_LARGEST = "largest", C_EMPTY = "empty", C_THUMBS = "thumbs", C_SELF = "self", C_APPS = "apps";

    private void loadClean() {
        mode = M_CLEAN;
        title.setText("Clean up");
        crumb.setText("Free space on this TV");
        hint.setText("Android does not let one app clear another app's cache. \"App storage\" opens each app's own page for that.");
        setActions(Ui.button(this, "Check again", v -> loadClean()));
        showRows(new ArrayList<>(), 0, "Checking …");
        List<Tools.Drive> drives = Tools.drives(this);
        work.execute(() -> {
            List<Row> out = new ArrayList<>();
            for (Tools.Drive d : drives) {
                long free = d.free(), total = d.total();
                String sub = free < 0 ? "Size unknown" : Ui.size(free) + " free of " + Ui.size(total) + "   ·   " + (total > 0 ? (100 - free * 100 / total) + "% used" : "");
                Row r = new Row(d.name, sub, "", TypeIcon.drive(d.removable), d);
                if (total > 0 && free * 10 < total) r.rightColor = Ui.DANGER;
                r.right = total > 0 && free * 10 < total ? "Nearly full" : "";
                out.add(r);
            }
            PackageManager pm = getPackageManager();
            long lSize = 0;
            int lCount = 0;
            for (File f : Tools.findApks(drives)) {
                Tools.ApkInfo a = Tools.apkInfo(pm, f);
                if (a.leftover()) {
                    lSize += f.length();
                    lCount++;
                }
            }
            out.add(new Row("APK files no longer needed", lCount == 0 ? "None found" : lCount + " already installed or broken", lCount == 0 ? "" : Ui.size(lSize),
                    new TypeIcon(TypeIcon.PAGE, "APK", 0xFF3DDC84), C_LEFTOVERS));
            out.add(new Row("Largest files", "See what is taking the most space on internal storage", "", new TypeIcon(TypeIcon.PAGE, "BIG", 0xFFFF5C7A), C_LARGEST));
            File internal = Environment.getExternalStorageDirectory();
            List<File> empties = Tools.emptyFolders(internal);
            out.add(new Row("Empty folders", empties.isEmpty() ? "None found" : empties.size() + " found", "", TypeIcon.folder(), C_EMPTY));
            long thumbs = 0;
            for (File t : thumbDirs()) thumbs += Tools.size(t);
            out.add(new Row("Picture thumbnails", "Small preview copies the TV can rebuild", thumbs == 0 ? "" : Ui.size(thumbs), new TypeIcon(TypeIcon.PAGE, "JPG", 0xFF2EC4FF), C_THUMBS));
            long own = Tools.size(getCacheDir()) + (getExternalCacheDir() == null ? 0 : Tools.size(getExternalCacheDir()));
            out.add(new Row("This app's cache", "Temporary files made by Vanta Files", own == 0 ? "" : Ui.size(own), new TypeIcon(TypeIcon.PAGE, "TMP", 0xFF8B8FA3), C_SELF));
            out.add(new Row("App storage", "Open an app's page to clear its cache or data", "", new TypeIcon(TypeIcon.PAGE, "APP", Ui.ACCENT), C_APPS));
            ui.post(() -> {
                if (mode.equals(M_CLEAN)) showRows(out, 0, "");
            });
        });
    }

    private List<File> thumbDirs() {
        List<File> out = new ArrayList<>();
        File internal = Environment.getExternalStorageDirectory();
        for (String p : new String[]{"DCIM/.thumbnails", "Pictures/.thumbnails", "Movies/.thumbnails", ".thumbnails"}) {
            File f = new File(internal, p);
            if (f.isDirectory()) out.add(f);
        }
        return out;
    }

    private void cleanAction(Object data) {
        if (data instanceof Tools.Drive) {
            for (int i = 0; i < sections.size(); i++) {
                Section s = sections.get(i);
                if (s.kind == S_DRIVE && s.drive.root.equals(((Tools.Drive) data).root)) {
                    openSection(i);
                    return;
                }
            }
            return;
        }
        if (C_LEFTOVERS.equals(data)) {
            loadApks();
            selectRail(S_APKS);
        } else if (C_LARGEST.equals(data)) {
            loadLargest();
        } else if (C_EMPTY.equals(data)) {
            work.execute(() -> {
                List<File> empties = Tools.emptyFolders(Environment.getExternalStorageDirectory());
                ui.post(() -> {
                    if (empties.isEmpty()) {
                        toast("No empty folders.");
                        return;
                    }
                    StringBuilder names = new StringBuilder();
                    for (int i = 0; i < empties.size() && i < 12; i++) names.append("\n").append(empties.get(i).getName());
                    if (empties.size() > 12) names.append("\n… and ").append(empties.size() - 12).append(" more");
                    overlay.confirm("Delete " + empties.size() + " empty folders?", names.toString().trim(), "Delete", true, () -> runTask("Deleting", p -> {
                        int i = 0;
                        for (File f : empties) {
                            Tools.delete(f);
                            p.step(++i, empties.size(), f.getName());
                        }
                    }, this::loadClean));
                });
            });
        } else if (C_THUMBS.equals(data)) {
            List<File> dirs = thumbDirs();
            if (dirs.isEmpty()) {
                toast("No thumbnails to remove.");
                return;
            }
            runTask("Deleting", p -> {
                for (File d : dirs) {
                    File[] inner = d.listFiles();
                    if (inner != null) {
                        for (File f : inner) Tools.delete(f);
                    }
                }
            }, () -> {
                toast("Thumbnails removed.");
                loadClean();
            });
        } else if (C_SELF.equals(data)) {
            File[] inner = getCacheDir().listFiles();
            if (inner != null) {
                for (File f : inner) Tools.delete(f);
            }
            if (getExternalCacheDir() != null) {
                File[] ext = getExternalCacheDir().listFiles();
                if (ext != null) {
                    for (File f : ext) Tools.delete(f);
                }
            }
            toast("Cleared.");
            loadClean();
        } else if (C_APPS.equals(data)) {
            selectRail(S_APPS);
            loadApps();
            list.requestFocus();
        }
    }

    private void loadLargest() {
        mode = M_LARGEST;
        title.setText("Largest files");
        crumb.setText("Internal storage, biggest first");
        hint.setText("OK to open   ·   Hold OK or press Menu to delete or show in folder   ·   Back for Clean up");
        setActions(Ui.button(this, "Back to Clean up", v -> loadClean()));
        showRows(new ArrayList<>(), 0, "Looking …");
        File internal = Environment.getExternalStorageDirectory();
        work.execute(() -> {
            List<File> big = Tools.largest(internal, 60, 5L * 1024 * 1024);
            List<Row> out = new ArrayList<>();
            for (File f : big) {
                String rel = internal.toURI().relativize(f.getParentFile().toURI()).getPath();
                out.add(new Row(f.getName(), rel.isEmpty() ? "Internal storage" : rel.replaceAll("/$", "").replace("/", "  ›  "), Ui.size(f.length()), TypeIcon.forFile(f), f));
            }
            ui.post(() -> {
                if (!mode.equals(M_LARGEST)) return;
                showRows(out, 0, "No files larger than 5 MB.");
                if (!out.isEmpty()) list.requestFocus();
            });
        });
    }

    // ---------------------------------------------------------------- keys

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (overlay.showing()) {
                overlay.back();
                return true;
            }
            if (list.hasFocus() && list.getSelectedItemPosition() >= 0) {
                onRowMenu(list.getSelectedItemPosition());
            } else if (mode.equals(M_FILES) && dir != null) {
                folderMenu();
            }
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private void folderMenu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (!clip.isEmpty()) {
            labels.add((clipMove ? "Move " : "Paste ") + clip.size() + " here");
            runs.add(this::paste);
        }
        labels.add("New folder");
        runs.add(this::newFolder);
        labels.add("Folder details");
        runs.add(() -> details(dir));
        menu(dir.getName(), labels, runs);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (overlay.back()) return;
        if (rail.hasFocus()) {
            super.onBackPressed();
            return;
        }
        if (goUp()) return;
        if (mode.equals(M_LARGEST)) {
            loadClean();
            list.requestFocus();
            return;
        }
        focusRail();
    }

    // ---------------------------------------------------------------- small helpers

    interface Task {
        void run(Tools.Progress p) throws IOException;
    }

    /** Runs a slow job on the worker thread with a progress box and a Cancel button. */
    private void runTask(String what, Task task, Runnable done) {
        AtomicBoolean cancel = new AtomicBoolean(false);
        Overlay.Progress dialog = overlay.progress(what, () -> cancel.set(true));
        work.execute(() -> {
            String error = null;
            boolean cancelled = false;
            try {
                task.run((doneBytes, total, name) -> {
                    ui.post(() -> dialog.update(name, total <= 0 ? 0 : (int) (doneBytes * 1000 / total)));
                    return !cancel.get();
                });
            } catch (Tools.Cancelled e) {
                cancelled = true;
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final String err = error;
            final boolean wasCancelled = cancelled;
            ui.post(() -> {
                dialog.close();
                if (err != null) {
                    message("Something went wrong", err);
                    refresh();
                } else if (wasCancelled) {
                    toast("Cancelled.");
                    refresh();
                } else if (done != null) {
                    done.run();
                }
            });
        });
    }

    interface Answer {
        void got(String text);
    }

    private void ask(String heading, String start, Answer answer) {
        overlay.ask(heading, start, answer::got);
    }

    private void menu(String heading, List<String> labels, List<Runnable> runs) {
        overlay.menu(heading, labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void message(String heading, String text) {
        overlay.message(heading, text);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private String versionName() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- adapters

    private final class RailAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return sections.size();
        }

        @Override
        public Object getItem(int i) {
            return sections.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            LinearLayout row;
            if (convert instanceof LinearLayout) {
                row = (LinearLayout) convert;
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(9), dp(10), dp(9));
                View mark = new View(MainActivity.this);
                mark.setBackground(Ui.round(MainActivity.this, Ui.ACCENT, 0, 2, 0));
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(4), dp(26));
                mlp.setMargins(dp(2), 0, dp(8), 0);
                row.addView(mark, mlp);
                ImageView icon = new ImageView(MainActivity.this);
                row.addView(icon, new LinearLayout.LayoutParams(dp(30), dp(30)));
                TextView label = Ui.line(MainActivity.this, "", 15, Ui.TEXT, false);
                label.setPadding(dp(12), 0, 0, 0);
                row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            Section s = sections.get(i);
            boolean on = s == section;
            row.getChildAt(0).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            ((ImageView) row.getChildAt(1)).setImageDrawable(s.icon);
            TextView label = (TextView) row.getChildAt(2);
            label.setText(s.label);
            label.setTextColor(on ? Ui.ACCENT_SOFT : rail.hasFocus() ? Ui.TEXT : Ui.DIM);
            label.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            return row;
        }
    }

    private final class RowAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int i) {
            return rows.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View convert, ViewGroup parent) {
            LinearLayout row;
            if (convert instanceof LinearLayout) {
                row = (LinearLayout) convert;
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(8), dp(16), dp(8));
                row.setMinimumHeight(dp(56));
                ImageView icon = new ImageView(MainActivity.this);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(14), 0, dp(10), 0);
                texts.addView(Ui.line(MainActivity.this, "", 16, Ui.TEXT, false));
                texts.addView(Ui.line(MainActivity.this, "", 12, Ui.DIM, false));
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView right = Ui.line(MainActivity.this, "", 13, Ui.DIM, false);
                right.setGravity(Gravity.END);
                row.addView(right, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            Row r = rows.get(i);
            ((ImageView) row.getChildAt(0)).setImageDrawable(r.icon);
            LinearLayout texts = (LinearLayout) row.getChildAt(1);
            TextView t = (TextView) texts.getChildAt(0);
            t.setText(r.title);
            t.setTextColor(r.titleColor);
            TextView s = (TextView) texts.getChildAt(1);
            s.setText(r.sub == null ? "" : r.sub);
            s.setVisibility(r.sub == null || r.sub.isEmpty() ? View.GONE : View.VISIBLE);
            TextView right = (TextView) row.getChildAt(2);
            right.setText(r.right == null ? "" : r.right);
            right.setTextColor(r.rightColor);
            return row;
        }
    }

    @SuppressWarnings("unused")
    private static String lower(String s) {
        return s.toLowerCase(Locale.US);
    }
}
