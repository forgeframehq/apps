package com.forgeframe.vantaget;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The app's own pop-ups: a sheet that sits at the bottom of the screen over a dimmed page, in the app's
 * colours. Used for menus, questions, text entry, running jobs and short messages.
 */
final class Overlay {
    interface Answer {
        void got(String text);
    }

    /** Handle for a running job's sheet. */
    interface Progress {
        /** permille below 0 means "working, amount unknown". */
        void update(String label, int permille);

        void close();
    }

    private final Activity a;
    private final FrameLayout host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private View current;
    private Runnable onBack;
    private boolean locked;
    private TextView toast;
    private final Runnable hideToast = new Runnable() {
        @Override
        public void run() {
            if (toast != null) {
                host.removeView(toast);
                toast = null;
            }
        }
    };

    private final ViewGroup behind;
    private View focusBefore;
    private Runnable onClosed;

    /** "behind" is the page under the sheets: the remote cannot wander into it while a sheet is open. */
    Overlay(Activity a, FrameLayout host, ViewGroup behind) {
        this.a = a;
        this.host = host;
        this.behind = behind;
    }

    boolean showing() {
        return current != null;
    }

    /** Back closes the sheet; on a running job it asks to cancel instead. */
    boolean back() {
        if (current == null) return false;
        if (locked) {
            if (onBack != null) onBack.run();
            return true;
        }
        close();
        return true;
    }

    void close() {
        if (current == null) return;
        InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(host.getWindowToken(), 0);
        host.removeView(current);
        current = null;
        onBack = null;
        locked = false;
        behind.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (focusBefore != null && focusBefore.isAttachedToWindow()) focusBefore.requestFocus();
        focusBefore = null;
        // Told a moment later, so a button that closed the sheet has done its own work first.
        Runnable gone = onClosed;
        onClosed = null;
        if (gone != null) handler.post(gone);
    }

    /**
     * Runs once after the sheet that is open now has gone, however it went: a button, Back, a tap outside,
     * or another sheet taking its place. For whoever is waiting on an answer and must not wait for ever.
     */
    void whenClosed(Runnable r) {
        if (current == null) handler.post(r);
        else onClosed = r;
    }

    private LinearLayout open(String title, String sub, boolean lock) {
        close();
        focusBefore = a.getCurrentFocus();
        behind.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        FrameLayout scrim = new FrameLayout(a);
        scrim.setBackgroundColor(0xB8000000);
        scrim.setClickable(true);
        if (!lock) {
            scrim.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    close();
                }
            });
        }
        ScrollView scroll = new ScrollView(a);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.CARD);
        float r = Ui.dp(a, 22);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        scroll.setBackground(bg);
        scroll.setClickable(true);
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 20);
        panel.setPadding(pad, pad, pad, pad);
        scroll.addView(panel, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scrim.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        if (title != null) {
            panel.addView(Ui.text(a, title, 19, Ui.TEXT, true));
        }
        if (sub != null && !sub.isEmpty()) {
            TextView s = Ui.text(a, sub, 14, Ui.DIM, false);
            s.setPadding(0, Ui.dp(a, 6), 0, 0);
            s.setLineSpacing(Ui.dp(a, 3), 1f);
            panel.addView(s);
        }
        space(panel, 12);
        host.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        current = scrim;
        locked = lock;
        return panel;
    }

    private void space(LinearLayout panel, int dp) {
        panel.addView(new View(a), new LinearLayout.LayoutParams(1, Ui.dp(a, dp)));
    }

    private LinearLayout.LayoutParams full() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(a, 8);
        return lp;
    }

    // ------------------------------------------------------------ kinds of sheet

    /** A list of choices. Labels starting with "Delete" are drawn in red. */
    void menu(String title, String sub, String[] labels, final Runnable[] runs) {
        LinearLayout panel = open(title, sub, false);
        for (int i = 0; i < labels.length; i++) {
            final Runnable run = runs[i];
            TextView t = Ui.text(a, labels[i], 16, labels[i].startsWith("Delete") ? Ui.DANGER : Ui.TEXT, false);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMinHeight(Ui.dp(a, 52));
            t.setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 14), 0);
            t.setBackground(Ui.pressable(a, 0x00000000, Ui.CARD_HI, 12));
            t.setClickable(true);
            t.setFocusable(true);
            if (i == 0) focus(t);
            t.setContentDescription(labels[i]);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    close();
                    if (run != null) run.run();
                }
            });
            panel.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    void confirm(String title, String message, String ok, boolean danger, final Runnable onOk) {
        LinearLayout panel = open(title, message, false);
        TextView yes = Ui.primary(a, ok, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                close();
                onOk.run();
            }
        });
        if (danger) yes.setBackground(Ui.pressable(a, 0xFFC93A5A, 0xFFA02C47, 14));
        panel.addView(yes, full());
        focus(yes);
        panel.addView(Ui.secondary(a, "Cancel", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                close();
            }
        }), full());
    }

    void message(String title, String message) {
        LinearLayout panel = open(title, message, false);
        TextView ok = Ui.primary(a, "OK", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                close();
            }
        });
        panel.addView(ok, full());
        focus(ok);
    }

    private void focus(final View v) {
        v.post(new Runnable() {
            @Override
            public void run() {
                v.requestFocus();
            }
        });
    }

    EditText field(String hint, String initial, boolean password) {
        EditText e = new EditText(a);
        e.setSingleLine(true);
        e.setText(initial);
        e.setHint(hint);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.DIM);
        e.setTextSize(16);
        e.setBackground(Ui.round(a, Ui.BG, 12));
        e.setPadding(Ui.dp(a, 14), Ui.dp(a, 13), Ui.dp(a, 14), Ui.dp(a, 13));
        e.setInputType(password
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setSelection(e.getText().length());
        return e;
    }

    void prompt(String title, String sub, String hint, String initial, boolean password, String ok, final Answer answer) {
        LinearLayout panel = open(title, sub, false);
        final EditText e = field(hint, initial, password);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        panel.addView(e, full());
        final Runnable done = new Runnable() {
            @Override
            public void run() {
                String text = e.getText().toString();
                if (text.trim().isEmpty()) return;
                close();
                answer.got(text);
            }
        };
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                done.run();
                return true;
            }
        });
        panel.addView(Ui.primary(a, ok, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                done.run();
            }
        }), full());
        keyboard(e);
    }

    /** A sheet with the caller's own controls in it. */
    void custom(String title, String sub, View body) {
        LinearLayout panel = open(title, sub, false);
        panel.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    void keyboard(final EditText e) {
        e.requestFocus();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                InputMethodManager imm = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null && e.isAttachedToWindow()) imm.showSoftInput(e, 0);
            }
        }, 200);
    }

    Progress progress(String title, final Runnable onCancel) {
        LinearLayout panel = open(title, null, true);
        final View mine = current;
        final TextView label = Ui.line(a, "Starting…", 14, Ui.DIM, false);
        label.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        panel.addView(label);
        final ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setIndeterminate(true);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        panel.addView(bar, full());
        final TextView percent = Ui.text(a, "", 13, Ui.ACCENT_SOFT, true);
        panel.addView(percent);
        if (onCancel != null) {
            final TextView stop = Ui.secondary(a, "Cancel", null);
            stop.setBackground(Ui.pressable(a, Ui.BG, Ui.CARD_HI, 14));
            stop.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    stop.setText("Stopping…");
                    onCancel.run();
                }
            });
            panel.addView(stop, full());
            onBack = new Runnable() {
                @Override
                public void run() {
                    stop.setText("Stopping…");
                    onCancel.run();
                }
            };
        }
        return new Progress() {
            @Override
            public void update(String text, int permille) {
                if (current != mine) return;
                if (text != null && !text.isEmpty()) label.setText(text);
                if (permille < 0) {
                    bar.setIndeterminate(true);
                    percent.setText("");
                } else {
                    bar.setIndeterminate(false);
                    bar.setProgress(Math.min(1000, permille));
                    percent.setText((Math.min(1000, permille) / 10) + "%");
                }
            }

            @Override
            public void close() {
                if (current == mine) Overlay.this.close();
            }
        };
    }

    /** A short line that shows for a moment at the bottom and goes away by itself. */
    void toast(String text) {
        handler.removeCallbacks(hideToast);
        hideToast.run();
        toast = Ui.text(a, text, 14, Ui.TEXT, false);
        toast.setBackground(Ui.round(a, 0xFF2E2547, 22));
        toast.setPadding(Ui.dp(a, 18), Ui.dp(a, 11), Ui.dp(a, 18), Ui.dp(a, 11));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Ui.dp(a, 96);
        lp.leftMargin = lp.rightMargin = Ui.dp(a, 24);
        host.addView(toast, lp);
        handler.postDelayed(hideToast, 2800);
    }
}
