package com.forgeframe.vantazip;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Vanta Zip. One screen that changes between: the list of every archive on the phone, a file browser, the
 * inside of an open archive, and a folder chooser. All work runs off the main thread on one job queue.
 */
public final class MainActivity extends Activity {
    private static final int GATE = 0, HOME = 1, ARCHIVE = 2, PICK = 3;
    private static final int TAB_ARCHIVES = 0, TAB_FILES = 1;

    interface FolderPicked {
        void got(File dir);
    }

    private static final class Row {
        Drawable icon;
        String title = "", sub = "";
        boolean checked, more;
        Object tag;
    }

    private static final class Holder {
        ImageView icon;
        TextView title, sub, more, check;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService jobs = Executors.newSingleThreadExecutor();
    private final ExecutorService scanner = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;

    private int mode = GATE, tab = TAB_ARCHIVES;
    private File root, dir;
    private boolean showHidden;
    private final LinkedHashSet<File> picked = new LinkedHashSet<>();
    private List<File> found = new ArrayList<>();
    private boolean scanning;
    private long lastScan;
    private String query = "";
    private boolean settingSearch;

    private Archive arc;
    private File arcFile;
    private String arcName = "", arcDir = "", arcPassword;
    private final LinkedHashSet<Archive.Node> arcPicked = new LinkedHashSet<>();

    private File pickDir;
    private String pickLabel = "";
    private FolderPicked pickDone;
    private int pickReturn = HOME;

    private Intent pending;

    private final List<Row> rows = new ArrayList<>();
    private final Rows adapter = new Rows();
    private FrameLayout rootView;
    private Overlay overlay;
    private TextView title, subtitle, backBtn, menuBtn, emptyTitle, emptyText, emptyButton;
    private EditText search;
    private ListView list;
    private LinearLayout empty, bottom;

    // ================================================================== lifecycle

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("zip", MODE_PRIVATE);
        showHidden = prefs.getBoolean("hidden", false);
        buildUi();
        Files.delete(new File(getCacheDir(), "preview"));
        Files.delete(new File(getCacheDir(), "incoming"));
        File[] old = getCacheDir().listFiles();
        if (old != null) {
            for (File f : old) {
                if (f.getName().startsWith("unwrap-")) f.delete();
            }
        }
        pending = getIntent();
        if (hasAccess()) enterHome();
        else render();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        pending = intent;
        if (mode != GATE) handlePending();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mode == GATE) {
            if (hasAccess()) enterHome();
            return;
        }
        if (mode == HOME && !overlay.showing()) {
            if (System.currentTimeMillis() - lastScan > 20000) scan();
            refreshRows();
        }
    }

    @Override
    protected void onDestroy() {
        closeArc();
        jobs.shutdown();
        scanner.shutdown();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (mode == GATE && hasAccess()) enterHome();
    }

    @Override
    public void onBackPressed() {
        if (overlay.back()) return;
        if (mode == PICK) {
            if (pickDir != null && !pickDir.equals(root) && pickDir.getParentFile() != null) {
                pickDir = pickDir.getParentFile();
                render();
            } else {
                finishPick(false);
            }
            return;
        }
        if (mode == ARCHIVE) {
            if (!arcPicked.isEmpty()) {
                arcPicked.clear();
                render();
            } else if (!query.isEmpty()) {
                resetSearch();
                refreshRows();
            } else if (!arcDir.isEmpty()) {
                int slash = arcDir.lastIndexOf('/');
                arcDir = slash < 0 ? "" : arcDir.substring(0, slash);
                render();
            } else {
                closeArc();
                mode = HOME;
                render();
            }
            return;
        }
        if (mode == HOME) {
            if (!picked.isEmpty()) {
                picked.clear();
                render();
                return;
            }
            if (!query.isEmpty()) {
                resetSearch();
                refreshRows();
                return;
            }
            if (tab == TAB_FILES && dir != null && !dir.equals(root) && dir.getParentFile() != null) {
                dir = dir.getParentFile();
                render();
                return;
            }
        }
        super.onBackPressed();
    }

    // ================================================================== access to storage

    private boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void askAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception e2) {
                    overlay.message("Can't open Settings", "Open Settings, find Vanta Zip under Apps, and allow access to all files.");
                }
            }
        } else {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        }
    }

    private void enterHome() {
        root = Environment.getExternalStorageDirectory();
        dir = root;
        mode = HOME;
        scan();
        render();
        handlePending();
    }

    // ================================================================== building the screen

    private void buildUi() {
        rootView = new FrameLayout(this);
        rootView.setBackgroundColor(Ui.BG);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        // Takes the first focus, so the keyboard doesn't jump up for the search box when the app opens.
        page.setFocusable(true);
        page.setFocusableInTouchMode(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(10), dp(8), dp(6));
        backBtn = glyph("‹", 30, "Back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onBackPressed();
            }
        });
        header.addView(backBtn, new LinearLayout.LayoutParams(dp(44), dp(48)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(8), 0, 0, 0);
        title = Ui.line(this, "Vanta Zip", 21, Ui.TEXT, true);
        subtitle = Ui.line(this, "", 13, Ui.DIM, false);
        subtitle.setEllipsize(TextUtils.TruncateAt.START);
        titles.addView(title);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        menuBtn = glyph("⋮", 24, "More options", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                headerMenu();
            }
        });
        header.addView(menuBtn, new LinearLayout.LayoutParams(dp(44), dp(48)));
        page.addView(header);

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Search");
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.DIM);
        search.setTextSize(15);
        search.setBackground(Ui.round(this, Ui.CARD, 14));
        search.setPadding(dp(16), dp(11), dp(16), dp(11));
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (settingSearch) return;
                query = s.toString().trim();
                refreshRows();
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.setMargins(dp(16), dp(4), dp(16), dp(8));
        page.addView(search, sp);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(Ui.round(this, Ui.CARD, 0));
        list.setFastScrollEnabled(true);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < rows.size()) rowClick(rows.get(pos));
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < rows.size()) rowLong(rows.get(pos));
                return true;
            }
        });
        body.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        empty = new LinearLayout(this);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), 0, dp(32), dp(40));
        emptyTitle = Ui.text(this, "", 20, Ui.TEXT, true);
        emptyTitle.setGravity(Gravity.CENTER);
        emptyText = Ui.text(this, "", 15, Ui.DIM, false);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setLineSpacing(dp(3), 1f);
        emptyText.setPadding(0, dp(10), 0, dp(22));
        emptyButton = Ui.primary(this, "", null);
        empty.addView(emptyTitle);
        empty.addView(emptyText);
        empty.addView(emptyButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(12), dp(8), dp(12), dp(12));
        page.addView(bottom);

        rootView.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout host = new FrameLayout(this);
        rootView.addView(host, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new Overlay(this, host);
        setContentView(rootView);
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private TextView glyph(String g, float sp, String label, View.OnClickListener l) {
        TextView t = Ui.text(this, g, sp, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.pressable(this, 0x00000000, Ui.CARD_HI, 24));
        t.setClickable(true);
        t.setContentDescription(label);
        t.setOnClickListener(l);
        return t;
    }

    private void resetSearch() {
        query = "";
        settingSearch = true;
        search.setText("");
        settingSearch = false;
        search.clearFocus();
    }

    private boolean selecting() {
        return (mode == HOME && tab == TAB_FILES && !picked.isEmpty()) || (mode == ARCHIVE && !arcPicked.isEmpty());
    }

    // ================================================================== drawing the current state

    private void render() {
        bottom.removeAllViews();
        if (mode == GATE) {
            title.setText("Vanta Zip");
            subtitle.setText("Open and make ZIP, RAR, 7z and more");
            backBtn.setVisibility(View.GONE);
            menuBtn.setVisibility(View.GONE);
            search.setVisibility(View.GONE);
            bottom.setVisibility(View.GONE);
        } else if (mode == HOME) {
            boolean files = tab == TAB_FILES;
            boolean deep = files && dir != null && !dir.equals(root);
            title.setText(files ? (deep ? dir.getName() : "Files") : "Archives");
            subtitle.setText(files ? nice(dir) : (scanning && found.isEmpty() ? "Looking through your phone…"
                    : Ui.count(found.size(), "archive", "archives") + " on this phone"));
            backBtn.setVisibility(deep || !picked.isEmpty() ? View.VISIBLE : View.GONE);
            menuBtn.setVisibility(View.VISIBLE);
            search.setVisibility(View.VISIBLE);
            search.setHint(files ? "Search this folder" : "Search archives");
            bottom.setVisibility(View.VISIBLE);
            if (!picked.isEmpty()) {
                addBottom(Ui.primary(this, "Compress (" + picked.size() + ")", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        compressSheet(new ArrayList<>(picked));
                    }
                }), 2);
                TextView del = Ui.secondary(this, "Delete", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        deleteFiles(new ArrayList<>(picked));
                    }
                });
                del.setTextColor(Ui.DANGER);
                addBottom(del, 1);
            } else {
                addBottom(tabButton("Archives", TAB_ARCHIVES), 1);
                addBottom(tabButton("Files", TAB_FILES), 1);
            }
        } else if (mode == ARCHIVE) {
            title.setText(arcDir.isEmpty() ? arcName : arcDir.substring(arcDir.lastIndexOf('/') + 1));
            String info = arc.format.toUpperCase(Locale.US) + " · " + Ui.count(arc.fileCount, "file", "files") + " · " + Ui.size(arc.totalSize);
            subtitle.setText(arcDir.isEmpty() ? info : arcName + "/" + arcDir);
            backBtn.setVisibility(View.VISIBLE);
            menuBtn.setVisibility(View.VISIBLE);
            search.setVisibility(View.VISIBLE);
            search.setHint("Search inside this archive");
            bottom.setVisibility(View.VISIBLE);
            if (!arcPicked.isEmpty()) {
                addBottom(Ui.primary(this, "Extract selected (" + arcPicked.size() + ")", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        extract(new ArrayList<>(arcPicked), null);
                    }
                }), 2);
                addBottom(Ui.secondary(this, "To…", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        extractTo(new ArrayList<>(arcPicked));
                    }
                }), 1);
            } else {
                addBottom(Ui.primary(this, "Extract all", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        extract(null, null);
                    }
                }), 2);
                addBottom(Ui.secondary(this, "Extract to…", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        extractTo(null);
                    }
                }), 1);
            }
        } else {
            title.setText("Choose a folder");
            subtitle.setText(nice(pickDir));
            backBtn.setVisibility(View.VISIBLE);
            menuBtn.setVisibility(View.GONE);
            search.setVisibility(View.GONE);
            bottom.setVisibility(View.VISIBLE);
            addBottom(Ui.primary(this, pickLabel, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    finishPick(true);
                }
            }), 2);
            addBottom(Ui.secondary(this, "New folder", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    newFolder(pickDir);
                }
            }), 1);
        }
        refreshRows();
    }

    private void addBottom(View v, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(4), 0, dp(4), 0);
        bottom.addView(v, lp);
    }

    private TextView tabButton(String label, final int which) {
        TextView t = Ui.secondary(this, label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (tab == which) return;
                tab = which;
                resetSearch();
                render();
            }
        });
        boolean on = tab == which;
        t.setTextColor(on ? Ui.TEXT : Ui.DIM);
        t.setBackground(on ? Ui.round(this, Ui.CARD_HI, 14) : Ui.pressable(this, 0x00000000, Ui.CARD, 14));
        return t;
    }

    private void refreshRows() {
        rows.clear();
        String q = query.toLowerCase(Locale.US);
        if (mode == HOME && tab == TAB_ARCHIVES) {
            for (File f : found) {
                if (!q.isEmpty() && !f.getName().toLowerCase(Locale.US).contains(q)) continue;
                Row r = fileRow(f);
                File parent = f.getParentFile();
                r.sub = Ui.size(f.length()) + " · " + Ui.date(f.lastModified()) + (parent == null ? "" : " · " + parent.getName());
                rows.add(r);
            }
        } else if (mode == HOME) {
            for (File f : listDir(dir, false)) {
                if (!q.isEmpty() && !f.getName().toLowerCase(Locale.US).contains(q)) continue;
                Row r = fileRow(f);
                r.checked = picked.contains(f);
                rows.add(r);
            }
        } else if (mode == ARCHIVE) {
            List<Archive.Node> nodes = q.isEmpty() ? arc.children(arcDir) : arc.search(q, 400);
            for (Archive.Node n : nodes) {
                Row r = new Row();
                r.icon = n.dir ? TypeIcon.folder() : TypeIcon.file(n.name);
                r.title = n.name;
                r.sub = n.dir ? Ui.count(n.count, "file", "files") + " · " + Ui.size(n.size)
                        : Ui.size(n.size) + (n.entry != null && n.entry.encrypted ? " · locked" : "")
                        + (n.entry != null && n.entry.time > 0 ? " · " + Ui.date(n.entry.time) : "");
                r.checked = arcPicked.contains(n);
                r.more = true;
                r.tag = n;
                rows.add(r);
            }
        } else if (mode == PICK) {
            for (File f : listDir(pickDir, true)) {
                Row r = fileRow(f);
                r.more = false;
                rows.add(r);
            }
        }
        adapter.notifyDataSetChanged();

        boolean none = rows.isEmpty();
        list.setVisibility(none ? View.GONE : View.VISIBLE);
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        if (!none) return;
        emptyButton.setVisibility(View.GONE);
        if (mode == GATE) {
            emptyTitle.setText("Let Vanta Zip see your files");
            emptyText.setText("It needs this to find your archives and to put extracted files where you want them.\n\n"
                    + "Nothing leaves your phone: the app has no internet access at all.");
            emptyButton.setText("Allow access");
            emptyButton.setVisibility(View.VISIBLE);
            emptyButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    askAccess();
                }
            });
        } else if (!q.isEmpty()) {
            emptyTitle.setText("Nothing found");
            emptyText.setText("No name contains \"" + query + "\".");
        } else if (mode == HOME && tab == TAB_ARCHIVES) {
            emptyTitle.setText(scanning ? "Looking for archives…" : "No archives yet");
            emptyText.setText(scanning ? "Checking Downloads, WhatsApp, Telegram and the rest of your storage."
                    : "ZIP, RAR and 7z files on your phone show up here by themselves. To make one, go to Files, hold a file or folder, and tap Compress.");
        } else if (mode == ARCHIVE) {
            emptyTitle.setText("Empty");
            emptyText.setText("There is nothing in this folder of the archive.");
        } else {
            emptyTitle.setText("Empty folder");
            emptyText.setText(mode == PICK ? "You can extract here, or make a new folder first." : "There is nothing here.");
        }
    }

    private Row fileRow(File f) {
        Row r = new Row();
        boolean d = f.isDirectory();
        r.icon = d ? TypeIcon.folder() : TypeIcon.file(f.getName());
        r.title = f.getName();
        r.sub = d ? "Folder · " + Ui.date(f.lastModified()) : Ui.size(f.length()) + " · " + Ui.date(f.lastModified());
        r.more = true;
        r.tag = f;
        return r;
    }

    private List<File> listDir(File d, boolean foldersOnly) {
        List<File> out = new ArrayList<>();
        File[] kids = d == null ? null : d.listFiles();
        if (kids == null) return out;
        for (File k : kids) {
            if (!showHidden && k.getName().startsWith(".")) continue;
            if (foldersOnly && !k.isDirectory()) continue;
            out.add(k);
        }
        Collections.sort(out, (x, y) -> x.isDirectory() != y.isDirectory() ? (x.isDirectory() ? -1 : 1)
                : x.getName().compareToIgnoreCase(y.getName()));
        return out;
    }

    private String nice(File f) {
        if (f == null) return "";
        String p = f.getAbsolutePath();
        String r = root == null ? "" : root.getAbsolutePath();
        if (!r.isEmpty() && p.startsWith(r)) return "Internal storage" + p.substring(r.length());
        return p;
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            Holder h;
            if (convert == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(9), dp(6), dp(9));
                row.setMinimumHeight(dp(64));
                h = new Holder();
                h.icon = new ImageView(MainActivity.this);
                row.addView(h.icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(14), 0, dp(6), 0);
                h.title = Ui.line(MainActivity.this, "", 16, Ui.TEXT, false);
                h.title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                h.sub = Ui.line(MainActivity.this, "", 13, Ui.DIM, false);
                texts.addView(h.title);
                texts.addView(h.sub);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                h.check = Ui.text(MainActivity.this, "", 15, Ui.TEXT, true);
                h.check.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(26), dp(26));
                cp.setMargins(dp(9), 0, dp(13), 0);
                row.addView(h.check, cp);
                h.more = Ui.text(MainActivity.this, "⋮", 22, Ui.DIM, false);
                h.more.setGravity(Gravity.CENTER);
                h.more.setFocusable(false);
                h.more.setBackground(Ui.pressable(MainActivity.this, 0x00000000, Ui.CARD_HI, 24));
                row.addView(h.more, new LinearLayout.LayoutParams(dp(48), dp(48)));
                row.setTag(h);
                convert = row;
            } else {
                h = (Holder) convert.getTag();
            }
            final Row r = rows.get(position);
            h.icon.setImageDrawable(r.icon);
            h.title.setText(r.title);
            h.sub.setText(r.sub);
            boolean sel = selecting();
            h.check.setVisibility(sel ? View.VISIBLE : View.GONE);
            h.check.setText(r.checked ? "✓" : "");
            h.check.setBackground(Ui.round(MainActivity.this, r.checked ? Ui.ACCENT : Ui.EDGE, 13));
            h.more.setVisibility(r.more && !sel ? View.VISIBLE : View.GONE);
            h.more.setContentDescription("Options for " + r.title);
            h.more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    rowMore(r);
                }
            });
            convert.setBackgroundColor(r.checked ? Ui.CARD_HI : 0x00000000);
            convert.setContentDescription(r.title);
            return convert;
        }
    }

    // ================================================================== taps

    private void rowClick(Row r) {
        if (mode == HOME && tab == TAB_ARCHIVES) {
            File f = (File) r.tag;
            openArchive(f, null, f.getName(), null, null);
        } else if (mode == HOME) {
            File f = (File) r.tag;
            if (!picked.isEmpty()) {
                toggle(f);
            } else if (f.isDirectory()) {
                dir = f;
                resetSearch();
                render();
                list.setSelection(0);
            } else if (Files.isArchive(f.getName())) {
                openArchive(f, null, f.getName(), null, null);
            } else {
                openOutside(f);
            }
        } else if (mode == ARCHIVE) {
            Archive.Node n = (Archive.Node) r.tag;
            if (!arcPicked.isEmpty()) {
                toggleNode(n);
            } else if (n.dir) {
                arcDir = n.path;
                resetSearch();
                render();
                list.setSelection(0);
            } else {
                preview(n);
            }
        } else if (mode == PICK) {
            pickDir = (File) r.tag;
            render();
            list.setSelection(0);
        }
    }

    private void rowLong(Row r) {
        if (mode == HOME && tab == TAB_ARCHIVES) fileMenu((File) r.tag);
        else if (mode == HOME) toggle((File) r.tag);
        else if (mode == ARCHIVE) toggleNode((Archive.Node) r.tag);
    }

    private void rowMore(Row r) {
        if (mode == HOME) fileMenu((File) r.tag);
        else if (mode == ARCHIVE) nodeMenu((Archive.Node) r.tag);
    }

    private void toggle(File f) {
        if (!picked.remove(f)) picked.add(f);
        render();
    }

    private void toggleNode(Archive.Node n) {
        if (!arcPicked.remove(n)) arcPicked.add(n);
        render();
    }

    // ================================================================== menus

    private void headerMenu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (mode == ARCHIVE) {
            labels.add("Check this archive for damage");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    testArchive();
                }
            });
            if (arcFile != null && !arcFile.getAbsolutePath().startsWith(getCacheDir().getAbsolutePath())) {
                labels.add("Share this archive");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        share(arcFile);
                    }
                });
            }
            labels.add("Select everything here");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    arcPicked.addAll(arc.children(arcDir));
                    render();
                }
            });
        } else if (mode == HOME) {
            if (tab == TAB_FILES) {
                labels.add("New folder");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        newFolder(dir);
                    }
                });
                labels.add(showHidden ? "Hide hidden files" : "Show hidden files");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        showHidden = !showHidden;
                        prefs.edit().putBoolean("hidden", showHidden).apply();
                        refreshRows();
                    }
                });
            } else {
                labels.add("Look for archives again");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        scan();
                    }
                });
            }
            labels.add("About Vanta Zip");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    String v = "";
                    try {
                        v = " " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                    } catch (Exception ignored) {
                    }
                    overlay.message("Vanta Zip" + v, "Opens ZIP, RAR, 7z, TAR, GZ, BZ2, XZ, ISO, CAB and split archives. Makes ZIP files, with a password if you want one.\n\n"
                            + "No ads. No account. No internet access: your files stay on this phone.");
                }
            });
        }
        overlay.menu(null, null, labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void fileMenu(final File f) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        boolean archive = !f.isDirectory() && Files.isArchive(f.getName());
        if (archive) {
            labels.add("Extract here");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openArchive(f, null, f.getName(), null, new Runnable() {
                        @Override
                        public void run() {
                            extract(null, null);
                        }
                    });
                }
            });
            labels.add("Extract to…");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openArchive(f, null, f.getName(), null, new Runnable() {
                        @Override
                        public void run() {
                            extractTo(null);
                        }
                    });
                }
            });
            labels.add("Look inside");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openArchive(f, null, f.getName(), null, null);
                }
            });
        } else if (!f.isDirectory()) {
            labels.add("Open");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openOutside(f);
                }
            });
            labels.add("Open as an archive");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    openArchive(f, null, f.getName(), null, null);
                }
            });
        }
        labels.add("Compress to ZIP");
        runs.add(new Runnable() {
            @Override
            public void run() {
                compressSheet(Collections.singletonList(f));
            }
        });
        if (!f.isDirectory()) {
            labels.add("Share");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    share(f);
                }
            });
        }
        if (mode == HOME && tab == TAB_ARCHIVES) {
            labels.add("Show in its folder");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    showFolder(f.getParentFile());
                }
            });
        }
        labels.add("Rename");
        runs.add(new Runnable() {
            @Override
            public void run() {
                rename(f);
            }
        });
        labels.add("Delete");
        runs.add(new Runnable() {
            @Override
            public void run() {
                deleteFiles(Collections.singletonList(f));
            }
        });
        overlay.menu(f.getName(), f.isDirectory() ? "Folder" : Ui.size(f.length()) + " · " + nice(f.getParentFile()),
                labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void nodeMenu(final Archive.Node n) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        final List<Archive.Node> one = Collections.singletonList(n);
        if (!n.dir) {
            labels.add("Open without extracting");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    preview(n);
                }
            });
        }
        labels.add("Extract just this");
        runs.add(new Runnable() {
            @Override
            public void run() {
                extract(one, null);
            }
        });
        labels.add("Extract this to…");
        runs.add(new Runnable() {
            @Override
            public void run() {
                extractTo(one);
            }
        });
        labels.add("Select");
        runs.add(new Runnable() {
            @Override
            public void run() {
                toggleNode(n);
            }
        });
        overlay.menu(n.name, n.dir ? Ui.count(n.count, "file", "files") + " · " + Ui.size(n.size) : Ui.size(n.size),
                labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void showFolder(File d) {
        if (d == null) return;
        closeArc();
        mode = HOME;
        tab = TAB_FILES;
        dir = d;
        picked.clear();
        resetSearch();
        render();
    }

    // ================================================================== finding archives

    private void scan() {
        if (scanning || root == null) return;
        scanning = true;
        lastScan = System.currentTimeMillis();
        scanner.execute(new Runnable() {
            @Override
            public void run() {
                final List<File> out = new ArrayList<>();
                try {
                    walk(root, 0, out);
                    File[] vols = getExternalFilesDirs(null);
                    if (vols != null) {
                        for (File v : vols) {
                            if (v == null) continue;
                            String p = v.getAbsolutePath();
                            int cut = p.indexOf("/Android/");
                            if (cut > 0 && !p.startsWith(root.getAbsolutePath())) walk(new File(p.substring(0, cut)), 0, out);
                        }
                    }
                    Collections.sort(out, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
                } catch (Exception ignored) {
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        found = out;
                        scanning = false;
                        if (mode == HOME && tab == TAB_ARCHIVES && !overlay.showing()) render();
                    }
                });
            }
        });
    }

    private void walk(File d, int depth, List<File> out) {
        File[] kids = d.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            String name = k.getName();
            if (name.startsWith(".")) continue;
            if (k.isDirectory()) {
                if (depth == 0 && name.equals("Android")) {
                    walk(new File(k, "media"), 1, out); // WhatsApp and Telegram keep their files here
                } else if (depth < 8) {
                    walk(k, depth + 1, out);
                }
            } else if (Files.isArchive(name) && !name.endsWith(".jar") && !Files.isLaterPart(name)) {
                out.add(k);
            }
        }
    }

    // ================================================================== opening an archive

    private void handlePending() {
        Intent i = pending;
        pending = null;
        if (i == null) return;
        Uri u = null;
        if (Intent.ACTION_VIEW.equals(i.getAction())) u = i.getData();
        else if (Intent.ACTION_SEND.equals(i.getAction())) u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u == null) return;
        if ("file".equals(u.getScheme()) && u.getPath() != null) {
            File f = new File(u.getPath());
            openArchive(f, null, f.getName(), null, null);
            return;
        }
        String name = null, path = null;
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (n >= 0) name = c.getString(n);
                int d = c.getColumnIndex("_data");
                if (d >= 0) path = c.getString(d);
            }
        } catch (Exception ignored) {
        }
        if (name == null || name.isEmpty()) name = u.getLastPathSegment() == null ? "archive" : new File(u.getLastPathSegment()).getName();
        // With the real path the archive can be extracted next to itself and split pieces can be found.
        if (path != null && new File(path).canRead()) openArchive(new File(path), null, name, null, null);
        else openArchive(null, u, name, null, null);
    }

    /** Opens from a file or from another app's link, asks for a password if the list itself is locked, then runs "then". */
    private void openArchive(final File f, final Uri u, final String name, final String password, final Runnable then) {
        final Overlay.Progress p = overlay.progress("Opening " + name, null);
        jobs.execute(new Runnable() {
            @Override
            public void run() {
                Archive a = null;
                Throwable err = null;
                File used = f;
                try {
                    if (f != null) {
                        a = Archive.open(f, null, null, name, password, getCacheDir());
                    } else {
                        ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(u, "r");
                        FileChannel ch = pfd == null ? null : new FileInputStream(pfd.getFileDescriptor()).getChannel();
                        boolean seekable = ch != null;
                        if (seekable) {
                            try {
                                ch.size();
                                ch.position(0);
                            } catch (IOException e) {
                                seekable = false;
                            }
                        }
                        if (seekable) {
                            a = Archive.open(null, ch, pfd, name, password, getCacheDir());
                        } else {
                            if (pfd != null) pfd.close();
                            used = copyIn(u, name); // a stream that can't be jumped around in: keep a private copy
                            a = Archive.open(used, null, null, name, password, getCacheDir());
                        }
                    }
                } catch (Throwable t) {
                    err = t;
                }
                final Archive opened = a;
                final Throwable failed = err;
                final File file = used;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        p.close();
                        if (opened != null) {
                            closeArc();
                            arc = opened;
                            arcFile = file;
                            arcName = name;
                            arcDir = "";
                            arcPassword = password;
                            arcPicked.clear();
                            picked.clear();
                            mode = ARCHIVE;
                            resetSearch();
                            render();
                            list.setSelection(0);
                            if (then != null) then.run();
                        } else if (failed instanceof Archive.NeedPassword) {
                            overlay.prompt(password == null ? "This archive is locked" : "That password didn't work",
                                    password == null ? "Type its password to see what's inside." : "Check it and try again.",
                                    "Password", "", true, "Unlock", new Overlay.Answer() {
                                        @Override
                                        public void got(String text) {
                                            openArchive(file, file == null ? u : null, name, text, then);
                                        }
                                    });
                        } else {
                            overlay.message("Can't open " + name, "It may be damaged, still downloading, or not an archive.\n\n" + reason(failed));
                        }
                    }
                });
            }
        });
    }

    private static String reason(Throwable t) {
        if (t == null) return "";
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }

    private File copyIn(Uri u, String name) throws IOException {
        File out = new File(new File(getCacheDir(), "incoming"), Files.safe(name));
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        try (InputStream in = getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(out)) {
            if (in == null) throw new IOException("The other app didn't hand over the file");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        return out;
    }

    private void closeArc() {
        final Archive a = arc;
        arc = null;
        arcFile = null;
        arcPassword = null;
        arcPicked.clear();
        if (a != null) {
            try {
                jobs.execute(new Runnable() {
                    @Override
                    public void run() {
                        a.close();
                    }
                });
            } catch (Exception e) {
                a.close();
            }
        }
    }

    // ================================================================== extracting

    private File defaultBase() {
        if (arcFile != null && !arcFile.getAbsolutePath().startsWith(getCacheDir().getAbsolutePath())) {
            File parent = arcFile.getParentFile();
            if (parent != null && parent.canWrite()) return parent;
        }
        File d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        d.mkdirs();
        return d;
    }

    private void extractTo(final List<Archive.Node> which) {
        pickFolder(defaultBase(), "Extract here", new FolderPicked() {
            @Override
            public void got(File d) {
                extract(which, d);
            }
        });
    }

    /**
     * Extracts everything (which == null) or a selection. With no folder chosen it goes next to the archive.
     * A whole archive lands in one folder: its own top folder if it has exactly one, otherwise a new folder
     * named after the archive, so files are never sprayed loose into Downloads.
     */
    private void extract(final List<Archive.Node> which, final File chosen) {
        if (arc == null) return;
        final Archive a = arc;
        final List<Archive.Entry> entries = which == null ? null : a.expand(which);
        boolean locked = a.hasEncrypted;
        long need = a.totalSize;
        if (entries != null) {
            locked = false;
            need = 0;
            for (Archive.Entry e : entries) {
                locked |= e.encrypted;
                need += e.size;
            }
        }
        if (locked && arcPassword == null) {
            overlay.prompt("Password needed", "These files are locked.", "Password", "", true, "Extract", new Overlay.Answer() {
                @Override
                public void got(String text) {
                    arcPassword = text;
                    extract(which, chosen);
                }
            });
            return;
        }
        final File base = chosen != null ? chosen : defaultBase();
        if (need > base.getUsableSpace()) {
            overlay.message("Not enough space", "This needs " + Ui.size(need) + " but only " + Ui.size(base.getUsableSpace())
                    + " is free. Free up some space or choose another place.");
            return;
        }
        final File dest, shown;
        final boolean made;
        final String strip;
        if (which == null) {
            String single = a.singleRoot();
            strip = "";
            if (single != null && !new File(base, Files.safe(single)).exists()) {
                dest = base;
                shown = new File(base, Files.safe(single));
                made = false;
            } else {
                dest = Files.unique(new File(base, Files.safe(Files.stem(arcName))));
                shown = dest;
                made = true;
            }
        } else {
            // A search can pick things from different folders, so only strip the folder being looked at.
            strip = query.isEmpty() ? arcDir : "";
            dest = base;
            shown = base;
            made = false;
        }
        if (!dest.isDirectory() && !dest.mkdirs()) {
            overlay.message("Can't write here", "Android won't let apps put files in " + nice(dest) + ". Choose another folder.");
            return;
        }
        final AtomicBoolean cancel = new AtomicBoolean();
        final Overlay.Progress p = overlay.progress("Extracting", new Runnable() {
            @Override
            public void run() {
                cancel.set(true);
            }
        });
        awake(true);
        final String pw = arcPassword;
        jobs.execute(new Runnable() {
            @Override
            public void run() {
                Archive.Result r = null;
                Throwable err = null;
                try {
                    r = a.extract(entries, dest, strip, pw, progressTo(p), cancel);
                } catch (Throwable t) {
                    err = t;
                }
                boolean nothing = err != null || r.files == 0;
                if (made && nothing) Files.delete(dest);
                final Archive.Result result = r;
                final Throwable failed = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        p.close();
                        awake(false);
                        arcPicked.clear();
                        if (arc == a) render();
                        if (failed instanceof Archive.Cancelled) {
                            overlay.toast("Stopped");
                        } else if (failed != null) {
                            overlay.message("Extracting stopped", reason(failed));
                        } else if (result.wrongPassword) {
                            arcPassword = null;
                            overlay.prompt("That password didn't work", "Check it and try again.", "Password", "", true, "Extract", new Overlay.Answer() {
                                @Override
                                public void got(String text) {
                                    arcPassword = text;
                                    extract(which, chosen);
                                }
                            });
                        } else {
                            String msg = Ui.count(result.files, "file", "files") + " in " + nice(shown.isDirectory() ? shown : shown.getParentFile());
                            if (result.failed > 0) {
                                msg += "\n\n" + Ui.count(result.failed, "file", "files") + " couldn't be extracted (damaged or an unsupported kind), starting with " + result.firstFailed + ".";
                            }
                            overlay.menu(result.failed > 0 ? "Extracted, with problems" : "Extracted", msg,
                                    new String[]{"Open the folder", "Stay here"},
                                    new Runnable[]{new Runnable() {
                                        @Override
                                        public void run() {
                                            showFolder(shown.isDirectory() ? shown : shown.getParentFile());
                                        }
                                    }, null});
                        }
                        scan();
                    }
                });
            }
        });
    }

    private Archive.Listener progressTo(final Overlay.Progress p) {
        return new Archive.Listener() {
            @Override
            public void progress(final long done, final long total, final String current) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        p.update(current, total <= 0 ? -1 : (int) (done * 1000 / total));
                    }
                });
            }
        };
    }

    private void awake(boolean on) {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** Opens one file from inside the archive without extracting the rest. */
    private void preview(final Archive.Node n) {
        if (arc == null || n.entry == null) return;
        if (n.entry.encrypted && arcPassword == null) {
            overlay.prompt("Password needed", "This file is locked.", "Password", "", true, "Open", new Overlay.Answer() {
                @Override
                public void got(String text) {
                    arcPassword = text;
                    preview(n);
                }
            });
            return;
        }
        if (n.size > getCacheDir().getUsableSpace()) {
            overlay.message("Not enough space", "Opening this needs " + Ui.size(n.size) + " of free space.");
            return;
        }
        final Archive a = arc;
        final String pw = arcPassword;
        final File out = new File(getCacheDir(), "preview/" + System.nanoTime() + "/" + Files.safe(n.name));
        final AtomicBoolean cancel = new AtomicBoolean();
        final Overlay.Progress p = overlay.progress("Opening " + n.name, new Runnable() {
            @Override
            public void run() {
                cancel.set(true);
            }
        });
        jobs.execute(new Runnable() {
            @Override
            public void run() {
                Archive.Result r = null;
                Throwable err = null;
                try {
                    r = a.extractOne(n.entry, out, pw, progressTo(p), cancel);
                } catch (Throwable t) {
                    err = t;
                }
                final Archive.Result result = r;
                final Throwable failed = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        p.close();
                        if (failed instanceof Archive.Cancelled) return;
                        if (failed != null) {
                            overlay.message("Can't open " + n.name, reason(failed));
                        } else if (result.wrongPassword) {
                            arcPassword = null;
                            overlay.toast("That password didn't work");
                        } else if (result.failed > 0 || !out.isFile()) {
                            overlay.message("Can't open " + n.name, "This file is damaged inside the archive.");
                        } else if (Files.isArchive(n.name)) {
                            openArchive(out, null, n.name, null, null);
                        } else {
                            openOutside(out);
                        }
                    }
                });
            }
        });
    }

    private void testArchive() {
        if (arc == null) return;
        if (arc.hasEncrypted && arcPassword == null) {
            overlay.prompt("Password needed", "The files are locked, so checking them needs the password.", "Password", "", true, "Check", new Overlay.Answer() {
                @Override
                public void got(String text) {
                    arcPassword = text;
                    testArchive();
                }
            });
            return;
        }
        final Archive a = arc;
        final String pw = arcPassword;
        final AtomicBoolean cancel = new AtomicBoolean();
        final Overlay.Progress p = overlay.progress("Checking every file", new Runnable() {
            @Override
            public void run() {
                cancel.set(true);
            }
        });
        awake(true);
        jobs.execute(new Runnable() {
            @Override
            public void run() {
                Archive.Result r = null;
                Throwable err = null;
                try {
                    r = a.test(pw, progressTo(p), cancel);
                } catch (Throwable t) {
                    err = t;
                }
                final Archive.Result result = r;
                final Throwable failed = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        p.close();
                        awake(false);
                        if (failed instanceof Archive.Cancelled) return;
                        if (failed != null) {
                            overlay.message("This archive is damaged", reason(failed));
                        } else if (result.wrongPassword) {
                            arcPassword = null;
                            overlay.toast("That password didn't work");
                        } else if (result.failed > 0) {
                            overlay.message("Some files are damaged", Ui.count(result.failed, "file", "files") + " failed the check, starting with "
                                    + result.firstFailed + ". The other " + result.files + " are fine and can be extracted.");
                        } else {
                            overlay.message("No damage found", "All " + Ui.count(result.files, "file", "files") + " passed the check.");
                        }
                    }
                });
            }
        });
    }

    // ================================================================== making a ZIP

    private void compressSheet(final List<File> items) {
        if (items.isEmpty()) return;
        final File where = items.get(0).getParentFile();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        String suggested = items.size() == 1 ? Files.stem(items.get(0).getName()) : (where == null ? "Archive" : where.getName());
        final EditText name = overlay.field("Name", suggested, false);
        final EditText pass = overlay.field("Password (optional)", "", true);
        final int[] level = {0};
        final TextView levelBtn = Ui.secondary(this, "Compression: " + Zipper.LEVELS[0], null);
        levelBtn.setBackground(Ui.pressable(this, Ui.BG, Ui.CARD_HI, 14));
        levelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                level[0] = (level[0] + 1) % Zipper.LEVELS.length;
                levelBtn.setText("Compression: " + Zipper.LEVELS[level[0]]);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        box.addView(name, lp);
        box.addView(pass, lp);
        box.addView(levelBtn, lp);
        box.addView(Ui.primary(this, "Create ZIP", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String n = Files.safe(name.getText().toString());
                if (n.equals("_")) return;
                String pw = pass.getText().toString();
                overlay.close();
                compress(items, Files.unique(new File(where, n + ".zip")), level[0], pw);
            }
        }), lp);
        overlay.custom("Compress " + (items.size() == 1 ? items.get(0).getName() : items.size() + " items"),
                "A password locks the files with AES-256. There is no way to recover it if you forget it.", box);
    }

    private void compress(final List<File> items, final File out, final int level, final String password) {
        final AtomicBoolean cancel = new AtomicBoolean();
        final Overlay.Progress p = overlay.progress("Making " + out.getName(), new Runnable() {
            @Override
            public void run() {
                cancel.set(true);
            }
        });
        awake(true);
        jobs.execute(new Runnable() {
            @Override
            public void run() {
                Throwable err = null;
                try {
                    Zipper.zip(items, out, level, password, progressTo(p), cancel);
                } catch (Throwable t) {
                    err = t;
                    out.delete();
                }
                final Throwable failed = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        p.close();
                        awake(false);
                        picked.clear();
                        if (mode == HOME) render();
                        if (failed instanceof Archive.Cancelled) {
                            overlay.toast("Stopped");
                        } else if (failed != null) {
                            overlay.message("Couldn't make the ZIP", reason(failed));
                        } else {
                            overlay.menu("ZIP created", out.getName() + " · " + Ui.size(out.length()) + " in " + nice(out.getParentFile()),
                                    new String[]{"Share it", "Done"},
                                    new Runnable[]{new Runnable() {
                                        @Override
                                        public void run() {
                                            share(out);
                                        }
                                    }, null});
                        }
                        scan();
                    }
                });
            }
        });
    }

    // ================================================================== plain file actions

    private void openOutside(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FilesProvider.uri(f), Files.mime(f.getName()));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            overlay.toast("No app on this phone opens ." + Files.ext(f.getName()) + " files");
        } catch (Exception e) {
            overlay.toast("Couldn't open " + f.getName());
        }
    }

    private void share(File f) {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(Files.mime(f.getName()));
        i.putExtra(Intent.EXTRA_STREAM, FilesProvider.uri(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, "Share " + f.getName()));
        } catch (Exception e) {
            overlay.toast("Couldn't share " + f.getName());
        }
    }

    private void rename(final File f) {
        overlay.prompt("Rename", null, "Name", f.getName(), false, "Rename", new Overlay.Answer() {
            @Override
            public void got(String text) {
                File to = new File(f.getParentFile(), Files.safe(text));
                if (to.exists()) overlay.toast("That name is already used here");
                else if (!f.renameTo(to)) overlay.toast("Couldn't rename it");
                picked.clear();
                refreshRows();
                scan();
            }
        });
    }

    private void newFolder(final File parent) {
        overlay.prompt("New folder", null, "Name", "", false, "Create", new Overlay.Answer() {
            @Override
            public void got(String text) {
                File d = new File(parent, Files.safe(text));
                if (!d.mkdirs() && !d.isDirectory()) {
                    overlay.toast("Couldn't create the folder here");
                    return;
                }
                if (mode == PICK) pickDir = d;
                render();
            }
        });
    }

    private void deleteFiles(final List<File> items) {
        String what = items.size() == 1 ? items.get(0).getName() : items.size() + " items";
        overlay.confirm("Delete " + what + "?", "This removes " + (items.size() == 1 ? "it" : "them") + " from your phone for good.", "Delete", true, new Runnable() {
            @Override
            public void run() {
                final Overlay.Progress p = overlay.progress("Deleting", null);
                jobs.execute(new Runnable() {
                    @Override
                    public void run() {
                        int left = 0;
                        for (File f : items) {
                            if (!Files.delete(f) && f.exists()) left++;
                        }
                        final int failed = left;
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                p.close();
                                picked.clear();
                                found.removeAll(items);
                                if (mode == HOME) render();
                                if (failed > 0) overlay.toast(Ui.count(failed, "item", "items") + " couldn't be deleted");
                                scan();
                            }
                        });
                    }
                });
            }
        });
    }

    // ================================================================== choosing a folder

    private void pickFolder(File start, String label, FolderPicked done) {
        pickReturn = mode;
        pickDir = start != null && start.isDirectory() ? start : root;
        pickLabel = label;
        pickDone = done;
        mode = PICK;
        render();
    }

    private void finishPick(boolean ok) {
        FolderPicked cb = pickDone;
        File d = pickDir;
        pickDone = null;
        mode = pickReturn == ARCHIVE && arc == null ? HOME : pickReturn;
        render();
        if (ok && cb != null && d != null) cb.got(d);
    }
}
