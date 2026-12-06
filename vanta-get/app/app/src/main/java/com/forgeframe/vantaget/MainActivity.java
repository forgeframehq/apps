package com.forgeframe.vantaget;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The list of downloads, and everything you can do to one. The downloading itself lives in {@link Manager}. */
public final class MainActivity extends Activity implements Manager.Listener {
    private static final class Holder {
        ImageView icon;
        TextView title, sub, action;
        ProgressBar bar;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private List<Task> tasks = new ArrayList<>();
    private final Rows adapter = new Rows();
    private Overlay overlay;
    /** Holds the downloads list and, over it, the browser. Only one is in front; neither is ever rebuilt. */
    private FrameLayout behind;
    private Browser browser;
    private TextView subtitle;
    private ListView list;
    private LinearLayout empty;
    private boolean resumed;
    private volatile boolean dirty;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            if (dirty || App.manager.count(Task.RUNNING) > 0) render();
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        buildUi();
        if (App.manager.busy()) DownloadService.ensure(this); // downloads that were cut off carry on
        // It is a browser first: unless a link was shared to it, the app opens on the browser, and the list of
        // downloads is one tap away.
        if (!handle(getIntent())) showBrowser(null);
        showLastExit();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (browser != null) App.runtime().configurationChanged(c); // dark mode, text size, language
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handle(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        App.manager.listen(this);
        render();
        ui.removeCallbacks(refresh);
        ui.postDelayed(refresh, 500);
    }

    @Override
    protected void onPause() {
        resumed = false;
        App.manager.unlisten(this);
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (browserShowing()) browser.shown();
    }

    @Override
    protected void onStop() {
        if (browser != null) browser.hidden();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (browser != null) browser.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (overlay.back()) return;
        if (browserShowing()) {
            if (!browser.back()) hideBrowser(); // nothing left to go back to: the downloads list comes forward
            return;
        }
        super.onBackPressed();
    }

    // ================================================================== the browser

    private boolean browserShowing() {
        return browser != null && browser.view().getVisibility() == View.VISIBLE;
    }

    /** Brings the browser forward, creating it the first time. Its pages stay loaded while it is hidden. */
    private void showBrowser(String url) {
        if (browser == null) {
            browser = new Browser(this, overlay, new Browser.Host() {
                @Override
                public void showDownloads() {
                    hideBrowser();
                }
            });
            behind.addView(browser.view(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        browser.view().setVisibility(View.VISIBLE);
        browser.shown();
        if (url != null) browser.show(url);
    }

    private void hideBrowser() {
        if (browser == null) return;
        browser.view().setVisibility(View.GONE);
        browser.hidden();
        render();
    }

    private void copy(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    /** If the app went away by itself last time, say so and offer the report, ready to paste. */
    private void showLastExit() {
        final String what = App.lastBadExit();
        if (what == null) return;
        overlay.confirm("Vanta Get closed by itself last time", what + " A report of what Android and the app recorded is ready. Copy it and paste it to whoever is fixing the app.",
                "Copy the report", false, new Runnable() {
                    @Override
                    public void run() {
                        copy("Vanta Get report", App.report());
                        overlay.toast("Report copied: paste it into the chat");
                    }
                });
    }

    /** Called from download threads: just note that the screen is out of date. */
    @Override
    public void changed() {
        dirty = true;
    }

    /**
     * What another app sent: a link to open (the app is offered wherever a browser is), or a link shared to be
     * downloaded. Chrome's Share sends the link as plain text, sometimes with the page title around it.
     * True if there was something and it has been dealt with.
     */
    private boolean handle(Intent i) {
        if (i == null) return false;
        if (Intent.ACTION_VIEW.equals(i.getAction())) {
            String url = i.getDataString();
            i.setAction(Intent.ACTION_MAIN); // don't open the same link again when the screen is rebuilt
            if (url == null || !Popups.isWeb(url)) return false;
            showBrowser(url);
            return true;
        }
        if (!Intent.ACTION_SEND.equals(i.getAction())) return false;
        String text = i.getStringExtra(Intent.EXTRA_TEXT);
        i.setAction(Intent.ACTION_MAIN); // don't offer the same link again when the screen is rebuilt
        if (browserShowing()) hideBrowser();
        String url = firstUrl(text);
        if (url == null) overlay.message("No link found", "What was shared doesn't contain a web address.");
        else addSheet(url);
        return true;
    }

    private static String firstUrl(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile("https?://[^\\s\"'<>]+", Pattern.CASE_INSENSITIVE).matcher(text);
        return m.find() ? m.group() : null;
    }

    static void askPermissions(Activity a) {
        List<String> want = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            want.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT <= 29 && a.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            want.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (!want.isEmpty()) a.requestPermissions(want.toArray(new String[0]), 1);
    }

    // ================================================================== the screen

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
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(12), dp(8), dp(8));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.line(this, "Vanta Get", 22, Ui.TEXT, true));
        subtitle = Ui.line(this, "", 13, Ui.DIM, false);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(glyph("⋮", 24, "Settings and more", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                headerMenu();
            }
        }), new LinearLayout.LayoutParams(dp(44), dp(48)));
        page.addView(header);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(Ui.round(this, Ui.CARD, 0));
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos >= tasks.size()) return;
                Task t = tasks.get(pos);
                if (t.state == Task.DONE) open(t);
                else taskMenu(t);
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                if (pos < tasks.size()) taskMenu(tasks.get(pos));
                return true;
            }
        });
        body.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        empty = new LinearLayout(this);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), 0, dp(32), dp(40));
        TextView et = Ui.text(this, "No downloads yet", 20, Ui.TEXT, true);
        et.setGravity(Gravity.CENTER);
        TextView ex = Ui.text(this, "In Chrome, hold your finger on a download link, tap Share, and pick Vanta Get.\n\n"
                + "For sites with a download button, a countdown or a login, open them in the Browser here and download as normal: Vanta Get takes it over.", 15, Ui.DIM, false);
        ex.setGravity(Gravity.CENTER);
        ex.setLineSpacing(dp(3), 1f);
        ex.setPadding(0, dp(10), 0, 0);
        empty.addView(et);
        empty.addView(ex);
        body.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(dp(12), dp(8), dp(12), dp(12));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3);
        a.setMargins(dp(4), 0, dp(4), 0);
        bottom.addView(Ui.primary(this, "Add a link", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addSheet(clipboardUrl());
            }
        }), a);
        LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2);
        b.setMargins(dp(4), 0, dp(4), 0);
        bottom.addView(Ui.secondary(this, "Browser", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showBrowser(null);
            }
        }), b);
        page.addView(bottom);

        behind = new FrameLayout(this);
        behind.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(behind, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout host = new FrameLayout(this);
        root.addView(host, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new Overlay(this, host, behind);
        setContentView(root);
    }

    private void render() {
        dirty = false;
        tasks = App.manager.list();
        adapter.notifyDataSetChanged();
        list.setVisibility(tasks.isEmpty() ? View.GONE : View.VISIBLE);
        empty.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
        int running = 0, waiting = 0;
        long speed = 0;
        for (Task t : tasks) {
            if (t.state == Task.RUNNING) {
                running++;
                speed += t.speed;
            } else if (t.state == Task.QUEUED) {
                waiting++;
            }
        }
        if (running > 0) subtitle.setText(running + " downloading · " + App.speed(speed) + (waiting > 0 ? " · " + waiting + " waiting" : ""));
        else if (waiting > 0) subtitle.setText(App.networkOk() ? waiting + " waiting to start" : "Waiting for Wi-Fi");
        else subtitle.setText("Saves to your Download folder");
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return tasks.size();
        }

        @Override
        public Object getItem(int position) {
            return tasks.get(position);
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
                row.setPadding(dp(16), dp(10), dp(6), dp(10));
                row.setMinimumHeight(dp(72));
                h = new Holder();
                h.icon = new ImageView(MainActivity.this);
                row.addView(h.icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
                LinearLayout texts = new LinearLayout(MainActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(14), 0, dp(6), 0);
                h.title = Ui.line(MainActivity.this, "", 16, Ui.TEXT, false);
                h.title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                h.sub = Ui.text(MainActivity.this, "", 13, Ui.DIM, false);
                h.sub.setMaxLines(3);
                h.sub.setEllipsize(TextUtils.TruncateAt.END);
                h.bar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
                h.bar.setMax(1000);
                h.bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.EDGE));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
                bp.topMargin = dp(6);
                texts.addView(h.title);
                texts.addView(h.sub);
                texts.addView(h.bar, bp);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                h.action = Ui.text(MainActivity.this, "", 18, Ui.TEXT, true);
                h.action.setGravity(Gravity.CENTER);
                h.action.setFocusable(false);
                h.action.setBackground(Ui.pressable(MainActivity.this, 0x00000000, Ui.CARD_HI, 24));
                row.addView(h.action, new LinearLayout.LayoutParams(dp(52), dp(52)));
                row.setTag(h);
                convert = row;
            } else {
                h = (Holder) convert.getTag();
            }
            final Task t = tasks.get(position);
            String name = t.name.isEmpty() ? t.url : t.name;
            h.icon.setImageDrawable(new TypeIcon(t.name));
            h.title.setText(name);
            h.sub.setText(App.status(t));
            h.sub.setTextColor(t.state == Task.FAILED ? Ui.DANGER : Ui.DIM);
            boolean live = t.state != Task.DONE && t.state != Task.FAILED;
            h.bar.setVisibility(live ? View.VISIBLE : View.GONE);
            if (live) {
                boolean unknown = t.total <= 0;
                h.bar.setIndeterminate(unknown && t.state == Task.RUNNING);
                h.bar.setProgress(unknown ? 0 : (int) (t.done() * 1000 / t.total));
                int tint = t.state == Task.RUNNING ? Ui.ACCENT : Ui.DIM;
                h.bar.setProgressTintList(ColorStateList.valueOf(tint));
                h.bar.setIndeterminateTintList(ColorStateList.valueOf(tint));
            }
            String glyph, say;
            if (t.state == Task.RUNNING || t.state == Task.QUEUED) {
                glyph = "❙❙";
                say = "Pause " + name;
            } else if (t.state == Task.PAUSED) {
                glyph = "▶";
                say = "Resume " + name;
            } else if (t.state == Task.FAILED) {
                glyph = "↻";
                say = "Try " + name + " again";
            } else {
                glyph = "⋮";
                say = "Options for " + name;
            }
            h.action.setText(glyph);
            h.action.setTextSize(t.state == Task.RUNNING || t.state == Task.QUEUED ? 13 : 20);
            h.action.setContentDescription(say);
            h.action.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    quick(t);
                }
            });
            convert.setContentDescription(name + ", " + App.status(t));
            return convert;
        }
    }

    // ================================================================== adding

    private String clipboardUrl() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData d = cm == null ? null : cm.getPrimaryClip();
            if (d == null || d.getItemCount() == 0) return "";
            String u = firstUrl(String.valueOf(d.getItemAt(0).coerceToText(this)));
            return u == null ? "" : u;
        } catch (Exception e) {
            return "";
        }
    }

    private void addSheet(String url) {
        overlay.prompt("Download a link", url.isEmpty() ? "Paste the address of the file." : "Check the address, then start.",
                "https://…", url, false, "Download", new Overlay.Answer() {
                    @Override
                    public void got(String text) {
                        String u = firstUrl(text.trim());
                        if (u == null) {
                            overlay.message("That isn't a web address", "A link starts with http:// or https://");
                            return;
                        }
                        for (Task t : App.manager.list()) {
                            if (t.url.equals(u) && t.state != Task.DONE) {
                                overlay.toast("That link is already in the list");
                                if (t.state != Task.RUNNING) resume(t);
                                return;
                            }
                        }
                        askPermissions(MainActivity.this);
                        App.add(u, "", "", "");
                        render();
                    }
                });
    }

    // ================================================================== acting on a download

    private void work(final Runnable r) {
        new Thread(r, "vget-ui").start(); // pausing waits for connections to close: never on the screen's thread
    }

    private void pause(final Task t) {
        if (t.state == Task.RUNNING && !t.ranges && t.done() > 0) {
            overlay.confirm("Pausing will lose progress", "This server can't resume downloads. If you pause, " + Manager.size(t.done())
                    + " starts again from zero when you continue.", "Pause anyway", true, new Runnable() {
                        @Override
                        public void run() {
                            work(new Runnable() {
                                @Override
                                public void run() {
                                    App.manager.pause(t.id);
                                }
                            });
                        }
                    });
            return;
        }
        work(new Runnable() {
            @Override
            public void run() {
                App.manager.pause(t.id);
            }
        });
    }

    private void resume(Task t) {
        askPermissions(this);
        App.manager.resume(t.id);
        DownloadService.ensure(this);
        render();
    }

    private void restart(final Task t) {
        work(new Runnable() {
            @Override
            public void run() {
                App.manager.restart(t.id);
                DownloadService.ensure(MainActivity.this);
            }
        });
    }

    /** The button on the right of a row. */
    private void quick(Task t) {
        if (t.state == Task.RUNNING || t.state == Task.QUEUED) pause(t);
        else if (t.state == Task.PAUSED) resume(t);
        else if (t.state == Task.DONE) taskMenu(t);
        else if (t.error.contains("web page")) browse(t.url);
        else if (t.needsLink) freshLink(t);
        else if (t.changed) confirmRestart(t);
        else resume(t);
    }

    /** The link was a page, not a file: open that page in the catching browser so the real download can be pressed. */
    private void browse(String url) {
        showBrowser(url);
    }

    private void confirmRestart(final Task t) {
        overlay.confirm("Start again from the beginning?", "The file on the server is no longer the one this download started with, so the part already downloaded ("
                + Manager.size(t.done()) + ") can't be used.", "Start again", false, new Runnable() {
                    @Override
                    public void run() {
                        restart(t);
                    }
                });
    }

    private void freshLink(final Task t) {
        overlay.prompt("Paste a fresh link", "Download links often expire. Get a new link to the same file from the site and paste it here: the "
                + Manager.size(t.done()) + " already downloaded is kept.", "https://…", clipboardUrl(), false, "Continue", new Overlay.Answer() {
                    @Override
                    public void got(String text) {
                        final String u = firstUrl(text.trim());
                        if (u == null) {
                            overlay.message("That isn't a web address", "A link starts with http:// or https://");
                            return;
                        }
                        overlay.toast("Checking the new link…");
                        work(new Runnable() {
                            @Override
                            public void run() {
                                final String problem = App.manager.relink(t.id, u);
                                ui.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (problem != null) overlay.message("That link can't continue this download", problem);
                                        else DownloadService.ensure(MainActivity.this);
                                    }
                                });
                            }
                        });
                    }
                });
    }

    private void taskMenu(final Task t) {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (t.state == Task.DONE) {
            labels.add("Open");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    open(t);
                }
            });
            labels.add("Share");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    share(t);
                }
            });
            labels.add("Show checksum (SHA-256)");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    checksum(t);
                }
            });
        } else {
            if (t.state == Task.RUNNING || t.state == Task.QUEUED) {
                labels.add("Pause");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        pause(t);
                    }
                });
            } else {
                labels.add(t.state == Task.FAILED ? "Try again" : "Resume");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        resume(t);
                    }
                });
            }
            labels.add("Open this link in the browser");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    browse(t.url);
                }
            });
            if (t.done() > 0) {
                labels.add("Paste a fresh link");
                runs.add(new Runnable() {
                    @Override
                    public void run() {
                        freshLink(t);
                    }
                });
            }
            labels.add("Start again from the beginning");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    restart(t);
                }
            });
        }
        labels.add("Copy the link");
        runs.add(new Runnable() {
            @Override
            public void run() {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("link", t.url));
                overlay.toast("Link copied");
            }
        });
        labels.add("Details");
        runs.add(new Runnable() {
            @Override
            public void run() {
                overlay.message(t.name.isEmpty() ? "Download" : t.name,
                        "Size: " + Manager.size(t.total)
                                + "\nCan resume: " + (t.segs.isEmpty() ? "not checked yet" : t.ranges ? "yes" : "no, this server starts over every time")
                                + "\nConnections: " + (t.ranges ? t.connections : 1)
                                + "\nSaved in: " + t.dir
                                + "\n\n" + t.url);
            }
        });
        labels.add(t.state == Task.DONE ? "Remove from this list" : "Delete this download");
        runs.add(new Runnable() {
            @Override
            public void run() {
                if (t.state == Task.DONE) {
                    work(new Runnable() {
                        @Override
                        public void run() {
                            App.manager.remove(t.id, false);
                        }
                    });
                    return;
                }
                overlay.confirm("Delete this download?", "The part already downloaded is deleted too.", "Delete", true, new Runnable() {
                    @Override
                    public void run() {
                        work(new Runnable() {
                            @Override
                            public void run() {
                                App.manager.remove(t.id, true);
                            }
                        });
                    }
                });
            }
        });
        if (t.state == Task.DONE) {
            labels.add("Delete the file");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    overlay.confirm("Delete " + t.name + "?", "This removes the file from your phone for good.", "Delete", true, new Runnable() {
                        @Override
                        public void run() {
                            work(new Runnable() {
                                @Override
                                public void run() {
                                    App.manager.remove(t.id, true);
                                }
                            });
                        }
                    });
                }
            });
        }
        overlay.menu(t.name.isEmpty() ? "Download" : t.name, App.status(t), labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void open(Task t) {
        File f = t.finalFile();
        if (!f.isFile()) {
            overlay.message("The file is gone", "It was moved or deleted after it finished downloading.");
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FilesProvider.uri(f), App.mime(f.getName()));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            overlay.toast("No app on this phone opens ." + App.ext(f.getName()) + " files");
        } catch (Exception e) {
            overlay.toast("Couldn't open " + f.getName());
        }
    }

    private void share(Task t) {
        File f = t.finalFile();
        if (!f.isFile()) {
            overlay.message("The file is gone", "It was moved or deleted after it finished downloading.");
            return;
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(App.mime(f.getName()));
        i.putExtra(Intent.EXTRA_STREAM, FilesProvider.uri(f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, "Share " + f.getName()));
        } catch (Exception e) {
            overlay.toast("Couldn't share " + f.getName());
        }
    }

    /** For comparing with the checksum a site lists next to its download. */
    private void checksum(final Task t) {
        final File f = t.finalFile();
        if (!f.isFile()) {
            overlay.message("The file is gone", "It was moved or deleted after it finished downloading.");
            return;
        }
        final Overlay.Progress p = overlay.progress("Working out the checksum", null);
        work(new Runnable() {
            @Override
            public void run() {
                String out;
                try (InputStream in = new FileInputStream(f)) {
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    byte[] buf = new byte[1 << 16];
                    long done = 0, total = Math.max(1, f.length()), last = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        md.update(buf, 0, n);
                        done += n;
                        if (System.currentTimeMillis() - last > 150) {
                            last = System.currentTimeMillis();
                            final int permille = (int) (done * 1000 / total);
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    p.update(f.getName(), permille);
                                }
                            });
                        }
                    }
                    StringBuilder hex = new StringBuilder();
                    for (byte b : md.digest()) hex.append(String.format("%02x", b));
                    out = hex.toString();
                } catch (Exception e) {
                    out = null;
                }
                final String sum = out;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        p.close();
                        if (sum == null) {
                            overlay.message("Couldn't read the file", "");
                            return;
                        }
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("sha256", sum));
                        overlay.message("SHA-256 (copied)", sum + "\n\nIf the site lists a SHA-256 for this file, it should be exactly this.");
                    }
                });
            }
        });
    }

    // ================================================================== settings

    private void headerMenu() {
        List<String> labels = new ArrayList<>();
        List<Runnable> runs = new ArrayList<>();
        if (App.manager.busy()) {
            labels.add("Pause everything");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    work(new Runnable() {
                        @Override
                        public void run() {
                            App.manager.pauseAll();
                        }
                    });
                }
            });
        }
        if (App.manager.count(Task.PAUSED) > 0) {
            labels.add("Resume everything");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    for (Task t : App.manager.list()) if (t.state == Task.PAUSED) App.manager.resume(t.id);
                    DownloadService.ensure(MainActivity.this);
                }
            });
        }
        labels.add("Connections per file: " + App.connections());
        runs.add(new Runnable() {
            @Override
            public void run() {
                choose("Connections per file", "More is usually faster on big files. Some sites allow only a few; Vanta Get backs off by itself when they refuse. Applies to new downloads.",
                        new int[]{1, 2, 4, 8, 16}, "connections");
            }
        });
        labels.add("Downloads at the same time: " + App.manager.maxActive);
        runs.add(new Runnable() {
            @Override
            public void run() {
                choose("Downloads at the same time", "The rest wait their turn.", new int[]{1, 2, 3, 5}, "atOnce");
            }
        });
        final boolean wifi = App.prefs.getBoolean("wifiOnly", false);
        labels.add(wifi ? "Wi-Fi only: on" : "Wi-Fi only: off");
        runs.add(new Runnable() {
            @Override
            public void run() {
                App.prefs.edit().putBoolean("wifiOnly", !wifi).apply();
                overlay.toast(!wifi ? "Downloads will wait for Wi-Fi" : "Downloads may use mobile data");
                App.manager.pump();
            }
        });
        if (App.manager.count(Task.DONE) > 0) {
            labels.add("Clear finished from the list");
            runs.add(new Runnable() {
                @Override
                public void run() {
                    work(new Runnable() {
                        @Override
                        public void run() {
                            for (Task t : App.manager.list()) if (t.state == Task.DONE) App.manager.remove(t.id, false);
                        }
                    });
                }
            });
        }
        labels.add("Copy the activity log (for reporting a problem)");
        runs.add(new Runnable() {
            @Override
            public void run() {
                copy("Vanta Get log", App.report());
                overlay.toast("Log copied: paste it into the chat");
            }
        });
        labels.add("About Vanta Get");
        runs.add(new Runnable() {
            @Override
            public void run() {
                String v = "";
                try {
                    v = " " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                } catch (Exception ignored) {
                }
                overlay.message("Vanta Get" + v, "A browser with a download manager in it. Pop-up adverts are kept away without touching the page you are on. "
                        + "Downloads resume only when the server proves it is the same file at the same place, retry by themselves when the connection drops, "
                        + "and are split across several connections.\n\nNo ads. No account.\n\nPages are drawn by Mozilla's " + App.engine()
                        + ", the engine of Firefox, used under the Mozilla Public License 2.0. Its source is at github.com/mozilla-firefox/firefox.");
            }
        });
        overlay.menu(null, null, labels.toArray(new String[0]), runs.toArray(new Runnable[0]));
    }

    private void choose(String title, String sub, final int[] values, final String key) {
        String[] labels = new String[values.length];
        Runnable[] runs = new Runnable[values.length];
        for (int i = 0; i < values.length; i++) {
            final int v = values[i];
            labels[i] = String.valueOf(v);
            runs[i] = new Runnable() {
                @Override
                public void run() {
                    App.prefs.edit().putInt(key, v).apply();
                    if (key.equals("atOnce")) {
                        App.manager.maxActive = v;
                        App.manager.pump();
                    }
                }
            };
        }
        overlay.menu(title, sub, labels, runs);
    }
}
