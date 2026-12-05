package com.forgeframe.vantaget;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * A small browser whose only job is catching downloads. Use the site as normal; when it starts a download,
 * Vanta Get takes it, along with the site's cookies, so links that need a login or a countdown page work.
 */
public final class BrowserActivity extends Activity {
    static final String EXTRA_URL = "url";
    private static final String HOME = "https://www.google.com/";

    private WebView web;
    private EditText address;
    private ProgressBar bar;
    private Overlay overlay;
    private FrameLayout root;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(6), dp(6), dp(6));
        top.addView(glyph("✕", 17, "Close the browser", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }), new LinearLayout.LayoutParams(dp(42), dp(44)));
        address = new EditText(this);
        address.setSingleLine(true);
        address.setHint("Search or type a web address");
        address.setTextColor(Ui.TEXT);
        address.setHintTextColor(Ui.DIM);
        address.setTextSize(14);
        address.setSelectAllOnFocus(true);
        address.setBackground(Ui.round(this, Ui.CARD, 12));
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
        top.addView(glyph("↻", 20, "Reload", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                web.reload();
            }
        }), new LinearLayout.LayoutParams(dp(42), dp(44)));
        page.addView(top);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        page.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportMultipleWindows(false); // pop-up windows open in this same view instead of nowhere
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        // Sites treat an in-app browser differently; present as ordinary mobile Chrome.
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "").replaceAll("Version/\\d+\\.\\d+ ", ""));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                // Only web pages load here. Links that try to open other apps (intent:, market:) are ignored.
                return !("http".equals(scheme) || "https".equals(scheme));
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (!address.hasFocus()) address.setText(url);
                bar.setVisibility(View.VISIBLE);
            }

            @Override
            public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                // The page's own process died (usually a heavy page running out of memory). Without this the
                // whole app is closed. Close just the browser instead.
                Log.add("BROWSER page process died, crashed=" + detail.didCrash() + " at " + Log.where(view.getUrl()));
                App.prefs.edit().remove("lastPage").apply();
                android.widget.Toast.makeText(BrowserActivity.this, "That page was too heavy and stopped. Open the browser again.", android.widget.Toast.LENGTH_LONG).show();
                finish();
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                bar.setVisibility(View.INVISIBLE);
                App.prefs.edit().putString("lastPage", url).apply();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int progress) {
                bar.setProgress(progress);
            }
        });
        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String disposition, String mime, long length) {
                caught(url, userAgent, disposition, length);
            }
        });
        page.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(8), dp(4), dp(8), dp(8));
        bottom.addView(glyph("‹", 28, "Back", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (web.canGoBack()) web.goBack();
            }
        }), new LinearLayout.LayoutParams(dp(56), dp(46)));
        bottom.addView(glyph("›", 28, "Forward", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (web.canGoForward()) web.goForward();
            }
        }), new LinearLayout.LayoutParams(dp(56), dp(46)));
        bottom.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        bottom.addView(Ui.secondary(this, "My downloads", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        }));
        page.addView(bottom);

        root.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout host = new FrameLayout(this);
        root.addView(host, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new Overlay(this, host, page);
        setContentView(root);

        String start = getIntent().getStringExtra(EXTRA_URL);
        if (saved != null) web.restoreState(saved);
        else web.loadUrl(start != null ? start : App.prefs.getString("lastPage", HOME));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onDestroy() {
        CookieManager.getInstance().flush();
        web.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (overlay.back()) return;
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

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

    private void go(String text) {
        if (text.isEmpty()) return;
        String url;
        if (text.matches("(?i)^https?://.*")) url = text;
        else if (!text.contains(" ") && text.contains(".")) url = "https://" + text;
        else url = "https://www.google.com/search?q=" + Uri.encode(text);
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        address.clearFocus();
        web.requestFocus();
        web.loadUrl(url);
    }

    /** The site started a download: offer to take it. */
    private void caught(final String url, final String userAgent, String disposition, long length) {
        Log.add("BROWSER caught a download: " + Log.where(url) + " length=" + length + " disposition=" + disposition);
        if (url == null || !url.matches("(?i)^https?://.*")) {
            overlay.message("This download can't be taken over", "The site builds the file inside the page instead of linking to it, so there is no address to download from.");
            return;
        }
        final String referer = web.getUrl();
        final String cookie = CookieManager.getInstance().getCookie(url);
        String name = Http.fileName(disposition, Uri.parse(url).getPath());
        overlay.confirm("Download " + name + "?", (length > 0 ? Manager.size(length) + " · " : "") + "It will be saved to your Download folder.",
                "Download", false, new Runnable() {
                    @Override
                    public void run() {
                        MainActivity.askPermissions(BrowserActivity.this);
                        App.add(url, cookie, referer, userAgent);
                        overlay.toast("Added. Tap My downloads to watch it.");
                    }
                });
    }
}
