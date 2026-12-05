package com.forgeframe.vantadocs;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The home screen: every document on the device (newest first, filtered by kind), recently opened ones, and a
 * plain folder browser. Works with touch and with a TV remote. Opening a row starts {@link ViewerActivity}.
 */
public final class MainActivity extends Activity {
    private static final int GATE = 0, HOME = 1;
    private static final int TAB_DOCS = 0, TAB_FILES = 1;
    private static final int RECENT = -1;

    private static final class Row {
        Drawable icon;
        String title = "", sub = "";
        File file;
    }

    private static final class Holder {
        ImageView icon;
        TextView title, sub, more;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService scanner = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private boolean tv;

    private int mode = GATE, tab = TAB_DOCS, group = Docs.ALL;
    private File root, dir;
    private List<File> found = new ArrayList<>();
    private boolean scanning;
    private long lastScan;
    private String query = "";
    private boolean settingSearch;

    private final List<Row> rows = new ArrayList<>();
    private final Rows adapter = new Rows();
    private Overlay overlay;
    private LinearLayout page, chips, bottom, empty;
    private HorizontalScrollView chipScroll;
    private TextView title, subtitle, backBtn, menuBtn, emptyTitle, emptyText, emptyButton;
    private EditText search;
    private ListView list;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("docs", MODE_PRIVATE);
        tv = ViewerActivity.isTv(this);
        buildUi();
        // Copies of documents handed over by other apps are only needed while they are open.
        File incoming = new File(getCacheDir(), "incoming");
        File[] old = incoming.listFiles();
        if (old != null) {
            for (File f : old) f.delete();
        }
        if (hasAccess()) enterHome();
        else render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mode == GATE) {
            if (hasAccess()) enterHome();
            return;
        }
        if (!overlay.showing()) {
            if (System.currentTimeMillis() - lastScan > 20000) scan();
            if (recents().isEmpty() && group == RECENT) group = Docs.ALL;
            render();
        }
    }

    @Override
    protected void onDestroy() {
        scanner.shutdown();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (mode == GATE && hasAccess()) enterHome();
        else if (mode == GATE) {
            overlay.message("Access wasn't allowed", "Without it Vanta Docs can't list your documents. You can still open a document from another app with \"Open with\".");
        }
    }

    @Override
    public void onBackPressed() {
        if (overlay.back()) return;
        if (mode == HOME) {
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

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        // The remote's menu button opens the options for the highlighted row.
        if (code == KeyEvent.KEYCODE_MENU && !overlay.showing() && list.hasFocus()) {
            int pos = list.getSelectedItemPosition();
            if (pos >= 0 && pos < rows.size()) {
                fileMenu(rows.get(pos).file);
                return true;
            }
        }
        return super.onKeyUp(code, e);
    }

    private boolean hasAccess() {
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void enterHome() {
        root = Environment.getExternalStorageDirectory();
        dir = root;
        mode = HOME;
        if (!recents().isEmpty()) group = RECENT;
        scan();
        render();
    }

    // ================================================================== building the screen

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private TextView glyph(String g, float sp, String label, View.OnClickListener l) {
        TextView t = Ui.text(this, g, sp, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.pressable(this, 0x00000000, Ui.CARD_HI, 24));
        t.setClickable(true);
        t.setFocusable(true);
        t.setContentDescription(label);
        t.setOnClickListener(l);
        return t;
    }

    private void buildUi() {
        FrameLayout rootView = new FrameLayout(this);
        rootView.setBackgroundColor(Ui.BG);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        // TVs cut off the edges of the picture, so keep everything away from them.
        int side = tv ? dp(40) : 0;
        page.setPadding(side, tv ? dp(20) : 0, side, tv ? dp(16) : 0);
        page.setFocusable(!tv);
        page.setFocusableInTouchMode(!tv);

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
        title = Ui.line(this, "Vanta Docs", 21, Ui.TEXT, true);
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
        search.setBackground(Ui.pressable(this, Ui.CARD, Ui.CARD, 14));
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

        chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(12), 0, dp(12), dp(8));
        chipScroll.addView(chips);
        page.addView(chipScroll);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(Ui.round(this, Ui.CARD_HI, 14));
        list.setFastScrollEnabled(!tv);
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
                if (pos < rows.size()) fileMenu(rows.get(pos).file);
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
        empty.addView(emptyButton, new LinearLayout.LayoutParams(tv ? dp(320) : ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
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
        overlay = new Overlay(this, host, page);
        setContentView(rootView);
    }

    private void resetSearch() {
        query = "";
        settingSearch = true;
        search.setText("");
        settingSearch = false;
    }

    // ================================================================== drawing the current state

    private void render() {
        bottom.removeAllViews();
        chips.removeAllViews();
        if (mode == GATE) {
            title.setText("Vanta Docs");
            subtitle.setText("Opens PDF, Word, Excel, PowerPoint, ebooks and more");
            backBtn.setVisibility(View.GONE);
            menuBtn.setVisibility(View.GONE);
            search.setVisibility(View.GONE);
            chipScroll.setVisibility(View.GONE);
            bottom.setVisibility(View.GONE);
            refreshRows();
            return;
        }
        boolean files = tab == TAB_FILES;
        boolean deep = files && dir != null && !dir.equals(root);
        title.setText(files ? (deep ? dir.getName() : "Files") : "Documents");
        subtitle.setText(files ? nice(dir) : (scanning && found.isEmpty() ? "Looking through your storage…"
                : Ui.count(found.size(), "document", "documents") + " on this device"));
        backBtn.setVisibility(deep ? View.VISIBLE : View.GONE);
        menuBtn.setVisibility(View.VISIBLE);
        search.setVisibility(View.VISIBLE);
        search.setHint(files ? "Search this folder" : "Search documents");
        chipScroll.setVisibility(files ? View.GONE : View.VISIBLE);
        bottom.setVisibility(View.VISIBLE);
        if (!files) {
            if (!recents().isEmpty()) chips.addView(chip("Recent", RECENT));
            for (int g = 0; g < Docs.GROUPS.length; g++) chips.addView(chip(Docs.GROUPS[g], g));
        }
        addBottom(tabButton("Documents", TAB_DOCS));
        addBottom(tabButton("Files", TAB_FILES));
        refreshRows();
    }

    private View chip(String label, final int which) {
        TextView t = Ui.secondary(this, label, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                group = which;
                render();
                focusList();
            }
        });
        boolean on = group == which;
        t.setTextSize(14);
        t.setMinHeight(dp(40));
        t.setMinimumHeight(dp(40));
        t.setTextColor(on ? Ui.TEXT : Ui.DIM);
        t.setBackground(Ui.pressable(this, on ? Ui.ACCENT : Ui.CARD, on ? Ui.ACCENT_DOWN : Ui.CARD_HI, 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), 0, dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }

    /** After the remote presses a filter or tab, put it back on the rows. */
    private void focusList() {
        if (!tv) return;
        list.post(new Runnable() {
            @Override
            public void run() {
                if (list.getVisibility() == View.VISIBLE) list.requestFocus();
            }
        });
    }

    private void addBottom(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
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
                focusList();
            }
        });
        boolean on = tab == which;
        t.setTextColor(on ? Ui.TEXT : Ui.DIM);
        t.setBackground(Ui.pressable(this, on ? Ui.CARD_HI : 0x00000000, Ui.CARD_HI, 14));
        return t;
    }

    private List<File> recents() {
        List<File> out = new ArrayList<>();
        for (String p : prefs.getString("recent", "").split("\n")) {
            if (p.isEmpty()) continue;
            File f = new File(p);
            if (f.isFile()) out.add(f);
        }
        return out;
    }

    private void refreshRows() {
        rows.clear();
        String q = query.toLowerCase(Locale.US);
        if (mode == HOME && tab == TAB_DOCS) {
            List<File> source = group == RECENT ? recents() : found;
            for (File f : source) {
                if (group > Docs.ALL && Docs.group(f.getName()) != group) continue;
                if (!q.isEmpty() && !f.getName().toLowerCase(Locale.US).contains(q)) continue;
                Row r = fileRow(f);
                File parent = f.getParentFile();
                r.sub = Ui.size(f.length()) + " · " + Ui.date(f.lastModified()) + (parent == null ? "" : " · " + parent.getName());
                rows.add(r);
            }
        } else if (mode == HOME) {
            File[] kids = dir == null ? null : dir.listFiles();
            List<File> sorted = new ArrayList<>();
            if (kids != null) {
                for (File k : kids) {
                    if (k.getName().startsWith(".")) continue;
                    if (!q.isEmpty() && !k.getName().toLowerCase(Locale.US).contains(q)) continue;
                    sorted.add(k);
                }
            }
            Collections.sort(sorted, (x, y) -> x.isDirectory() != y.isDirectory() ? (x.isDirectory() ? -1 : 1)
                    : x.getName().compareToIgnoreCase(y.getName()));
            for (File f : sorted) rows.add(fileRow(f));
        }
        adapter.notifyDataSetChanged();

        boolean none = rows.isEmpty();
        list.setVisibility(none ? View.GONE : View.VISIBLE);
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        if (!none) {
            if (tv && !overlay.showing() && !search.hasFocus() && getCurrentFocus() == null) list.requestFocus();
            return;
        }
        emptyButton.setVisibility(View.GONE);
        if (mode == GATE) {
            emptyTitle.setText("Let Vanta Docs see your files");
            emptyText.setText("It needs this to list your documents. It can only read them, never change them.\n\n"
                    + "Nothing leaves this device: the app has no internet access at all.");
            emptyButton.setText("Allow access");
            emptyButton.setVisibility(View.VISIBLE);
            emptyButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
                }
            });
            emptyButton.requestFocus();
        } else if (!q.isEmpty()) {
            emptyTitle.setText("Nothing found");
            emptyText.setText("No name contains \"" + query + "\".");
        } else if (tab == TAB_DOCS) {
            emptyTitle.setText(scanning ? "Looking for documents…" : group > Docs.ALL ? "None of this kind" : "No documents yet");
            emptyText.setText(scanning ? "Checking Downloads, WhatsApp, Telegram and the rest of your storage."
                    : tv ? "Send a PDF or Word file to this TV with Vanta Send, or plug in a USB drive and look under Files."
                    : "PDF, Word, Excel and PowerPoint files on this phone show up here by themselves.");
        } else {
            emptyTitle.setText("Empty folder");
            emptyText.setText("There is nothing here.");
        }
    }

    private Row fileRow(File f) {
        Row r = new Row();
        boolean d = f.isDirectory();
        r.icon = d ? TypeIcon.folder() : TypeIcon.file(f.getName());
        r.title = f.getName();
        r.sub = d ? "Folder · " + Ui.date(f.lastModified()) : Ui.size(f.length()) + " · " + Ui.date(f.lastModified());
        r.file = f;
        return r;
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
                h.more = Ui.text(MainActivity.this, "⋮", 22, Ui.DIM, false);
                h.more.setGravity(Gravity.CENTER);
                h.more.setFocusable(false);
                h.more.setBackground(Ui.pressable(MainActivity.this, 0x00000000, Ui.CARD_HI, 24));
                h.more.setVisibility(tv ? View.GONE : View.VISIBLE); // the remote uses a long press or the menu button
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
            h.more.setContentDescription("Options for " + r.title);
            h.more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    fileMenu(r.file);
                }
            });
            convert.setContentDescription(r.title);
            return convert;
        }
    }

    // ================================================================== actions

    private void rowClick(Row r) {
        File f = r.file;
        if (f.isDirectory()) {
            dir = f;
            resetSearch();
            render();
            list.setSelection(0);
        } else {
            open(f);
        }
    }

    private void open(File f) {
        Intent i = new Intent(this, ViewerActivity.class);
        i.putExtra(ViewerActivity.EXTRA_PATH, f.getAbsolutePath());
        startActivity(i);
    }

    private void fileMenu(final File f) {
        if (f == null) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        labels.add("Open");
        runs.add(new Runnable() {
            @Override
            public void run() {
                if (f.isDirectory()) {
                    dir = f;
                    tab = TAB_FILES;
                    resetSearch();
                    render();
                } else {
                    open(f);
                }
            }
        });
        if (!f.isDirectory() && !tv) {
            labels.add("Share");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(Docs.mime(f.getName()));
                    i.putExtra(Intent.EXTRA_STREAM, FilesProvider.uri(f));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try {
                        startActivity(Intent.createChooser(i, "Share " + f.getName()));
                    } catch (Exception e) {
                        overlay.toast("Couldn't share " + f.getName());
                    }
                }
            });
        }
        if (tab == TAB_DOCS && f.getParentFile() != null) {
            labels.add("Show in its folder");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    tab = TAB_FILES;
                    dir = f.getParentFile();
                    resetSearch();
                    render();
                }
            });
        }
        labels.add("Details");
        runs.add(new Runnable() {
            @Override
            public void run() {
                overlay.message(f.getName(), (f.isDirectory() ? "Folder" : Ui.size(f.length())) + "\nChanged " + Ui.date(f.lastModified())
                        + "\n" + nice(f.getParentFile()));
            }
        });
        overlay.menu(f.getName(), f.isDirectory() ? "Folder" : Ui.size(f.length()), labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void headerMenu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        labels.add("Look for documents again");
        runs.add(new Runnable() {
            @Override
            public void run() {
                scan();
                render();
            }
        });
        if (!recents().isEmpty()) {
            labels.add("Clear the Recent list");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    prefs.edit().remove("recent").apply();
                    if (group == RECENT) group = Docs.ALL;
                    render();
                }
            });
        }
        labels.add("About Vanta Docs");
        runs.add(new Runnable() {
            @Override
            public void run() {
                String v = "";
                try {
                    v = " " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                } catch (Exception ignored) {
                }
                overlay.message("Vanta Docs" + v, "Opens PDF, Word, Excel, PowerPoint, OpenDocument, ebooks, text and pictures.\n\n"
                        + "No ads. No account. No internet access: your documents stay on this device, and the app can only read them.");
            }
        });
        overlay.menu(null, null, labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    // ================================================================== finding documents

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
                    // USB drives and SD cards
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
                        if (mode != HOME || tab != TAB_DOCS) return;
                        // Only the count and the rows change: rebuilding the buttons would pull the remote's focus away.
                        subtitle.setText(Ui.count(found.size(), "document", "documents") + " on this device");
                        refreshRows();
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
            } else if (Docs.listed(name) && k.length() > 0) {
                out.add(k);
            }
        }
    }
}
