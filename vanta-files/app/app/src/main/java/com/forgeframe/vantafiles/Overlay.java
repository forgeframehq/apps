package com.forgeframe.vantafiles;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The app's own pop-ups: a panel that slides in from the right over a dimmed screen, in the app's colours.
 * Replaces the system dialogs, which Fire OS draws in its own grey and cyan. The remote stays inside the
 * panel until an option is picked or Back is pressed.
 */
final class Overlay {
    interface Answer {
        void got(String text);
    }

    /** Handle for a running job's panel. */
    interface Progress {
        void update(String label, int permille);

        void close();
    }

    private final Activity a;
    private final FrameLayout host;
    private final ViewGroup content;
    private View current;
    private View returnFocus;
    private Runnable onBack;
    private boolean stayOnBack;

    Overlay(Activity a, FrameLayout host, ViewGroup content) {
        this.a = a;
        this.host = host;
        this.content = content;
    }

    boolean showing() {
        return current != null;
    }

    /** Back closes the panel (and runs its cancel action, if any). */
    boolean back() {
        if (current == null) return false;
        Runnable r = onBack;
        if (stayOnBack) {
            if (r != null) r.run();
            return true;
        }
        close();
        if (r != null) r.run();
        return true;
    }

    void close() {
        if (current == null) return;
        host.removeView(current);
        current = null;
        onBack = null;
        stayOnBack = false;
        content.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (returnFocus != null && returnFocus.isAttachedToWindow() && returnFocus.isShown()) returnFocus.requestFocus();
        returnFocus = null;
    }

    // ------------------------------------------------------------ kinds of panel

    void menu(String title, String[] labels, Runnable[] runs) {
        choose(title, null, labels, runs, -1, 0);
    }

    void message(String title, String text) {
        choose(title, text, new String[]{"OK"}, new Runnable[]{null}, -1, 0);
    }

    /** OK first and focused; danger paints it red (for deletes). */
    void confirm(String title, String text, String ok, boolean danger, Runnable yes) {
        choose(title, text, new String[]{ok, "Cancel"}, new Runnable[]{yes, null}, danger ? 0 : -1, 0);
    }

    void choose(String title, String text, String[] labels, Runnable[] runs, int danger, int focus) {
        LinearLayout body = open(title, null);
        if (text != null && !text.isEmpty()) {
            TextView t = Ui.text(a, text, 16, Ui.DIM, false);
            t.setLineSpacing(0, 1.15f);
            t.setPadding(0, 0, 0, dp(18));
            body.addView(t);
        }
        View first = null;
        for (int i = 0; i < labels.length; i++) {
            final Runnable run = runs[i];
            TextView row = option(labels[i], i == danger);
            row.setOnClickListener(v -> {
                close();
                if (run != null) run.run();
            });
            body.addView(row, rowParams());
            if (i == focus) first = row;
        }
        show(first);
    }

    void ask(String title, String start, Answer answer) {
        LinearLayout body = open(title, null);
        EditText input = new EditText(a);
        input.setText(start);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setTextColor(Ui.TEXT);
        input.setHintTextColor(Ui.DIM);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        input.setBackground(Ui.focusable(a, 12));
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        int dot = start.lastIndexOf('.');
        input.setSelection(0, dot > 0 ? dot : start.length());
        body.addView(input, rowParams());
        Runnable submit = () -> {
            String s = input.getText().toString();
            close();
            answer.got(s);
        };
        input.setOnEditorActionListener((v, action, ev) -> {
            if (action == EditorInfo.IME_ACTION_DONE || ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                submit.run();
                return true;
            }
            return false;
        });
        TextView ok = option("Save", false);
        ok.setOnClickListener(v -> submit.run());
        body.addView(ok, rowParams());
        TextView cancel = option("Cancel", false);
        cancel.setOnClickListener(v -> close());
        body.addView(cancel, rowParams());
        TextView tip = Ui.text(a, "Press OK on the name to type. You can also type from the Fire TV app on your phone.", 13, Ui.DIM, false);
        tip.setPadding(0, dp(12), 0, 0);
        body.addView(tip);
        show(input);
    }

    Progress progress(String title, Runnable cancel) {
        LinearLayout body = open(title, cancel);
        TextView label = Ui.line(a, title + " …", 15, Ui.TEXT, false);
        body.addView(label);
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF2A2438));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        lp.setMargins(0, dp(14), 0, dp(20));
        body.addView(bar, lp);
        TextView stop = option("Cancel", false);
        stop.setOnClickListener(v -> {
            stop.setText("Stopping …");
            if (cancel != null) cancel.run();
        });
        body.addView(stop, rowParams());
        final View panel = current;
        stayOnBack = true;
        onBack = () -> stop.performClick();
        show(stop);
        return new Progress() {
            @Override
            public void update(String text, int permille) {
                label.setText(text);
                bar.setProgress(permille);
            }

            @Override
            public void close() {
                if (current == panel) Overlay.this.close();
            }
        };
    }

    // ------------------------------------------------------------ building blocks

    /** Builds the dim layer and the side panel; returns the column the options go in. */
    private LinearLayout open(String title, Runnable back) {
        if (current != null) {
            View keep = returnFocus;
            close();
            returnFocus = keep;
        } else {
            returnFocus = a.getCurrentFocus();
        }
        FrameLayout scrim = new FrameLayout(a);
        scrim.setBackgroundColor(0xC0000000);
        scrim.setClickable(true);

        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.round(a, Ui.RAIL, 0x408B3DFF, 0, 1));
        panel.setPadding(dp(34), dp(34), dp(34), dp(24));
        View bar = new View(a);
        bar.setBackgroundColor(Ui.ACCENT);
        panel.addView(bar, new LinearLayout.LayoutParams(dp(44), dp(4)));
        TextView t = Ui.text(a, title, 24, Ui.TEXT, true);
        t.setMaxLines(2);
        t.setPadding(0, dp(14), 0, dp(18));
        panel.addView(t);

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFillViewport(false);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(500), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        scrim.addView(panel, plp);
        current = scrim;
        onBack = back;
        return body;
    }

    private void show(View focus) {
        content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        host.addView(current, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View panel = ((ViewGroup) current).getChildAt(0);
        panel.setTranslationX(dp(70));
        panel.setAlpha(0f);
        panel.animate().translationX(0).alpha(1f).setDuration(160).start();
        current.setAlpha(0f);
        current.animate().alpha(1f).setDuration(160).start();
        View target = focus;
        if (target == null) {
            ViewGroup body = (ViewGroup) ((ViewGroup) ((ViewGroup) panel).getChildAt(2)).getChildAt(0);
            for (int i = 0; i < body.getChildCount(); i++) {
                if (body.getChildAt(i).isFocusable()) {
                    target = body.getChildAt(i);
                    break;
                }
            }
        }
        if (target != null) target.requestFocus();
    }

    private TextView option(String label, boolean danger) {
        TextView v = Ui.line(a, label, 17, danger ? Ui.DANGER : Ui.TEXT, false);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setBackground(Ui.focusable(a, 12));
        v.setPadding(dp(18), 0, dp(18), 0);
        v.setMinHeight(dp(52));
        v.setFocusable(true);
        v.setClickable(true);
        return v;
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(8));
        return lp;
    }

    private int dp(float v) {
        return Ui.dp(a, v);
    }
}
