package com.forgeframe.cricket07;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** First screen: copies the player's own game folder into the app once, then starts the game. */
public class ImportActivity extends Activity {
    static final String EXE = "Cricket07.exe";
    private String exe = EXE;
    private TextView text;
    private Button choose, play;
    private volatile boolean copying;
    private long copied, shown;

    static File gameDir(Activity a) { return new File(a.getExternalFilesDir(null), "game"); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int p = (int) (24 * getResources().getDisplayMetrics().density);
        box.setPadding(p, p, p, p);
        text = new TextView(this);
        text.setTextSize(18);
        text.setGravity(Gravity.CENTER);
        play = button("Play", () -> startActivity(new Intent(this, GameActivity.class)));
        choose = button("Choose game folder", () ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 1));
        box.addView(text);
        box.addView(play);
        box.addView(choose);
        setContentView(box);
        String problem = null;
        try { unpackTest(); } catch (IOException e) { problem = e.toString(); }
        refresh(problem);
    }

    /** The phone-test build carries its little test program inside; the real app has nothing here. */
    private void unpackTest() throws IOException {
        InputStream in;
        try { in = getAssets().open("game.exe"); } catch (java.io.FileNotFoundException none) { return; }
        File dir = gameDir(this);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No storage for the test.");
        try (in; OutputStream out = new FileOutputStream(new File(dir, "game.exe"))) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        exe = "game.exe";
        setTitle("Phone test");
        choose.setVisibility(android.view.View.GONE);
    }

    private Button button(String label, Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setContentDescription(label);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void refresh(String problem) {
        boolean ready = new File(gameDir(this), exe).exists();
        play.setEnabled(ready && !copying);
        choose.setEnabled(!copying);
        if (problem != null) text.setText(problem);
        else if (ready && !exe.equals(EXE)) text.setText("Phone test: no cricket yet. Tap Play, move the square with the pad, "
                + "and press the buttons: each should change its colour and beep.");
        else text.setText(ready ? "Your game files are ready."
                : "Choose the folder that holds " + EXE + ". It is copied into this app once.");
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != 1 || result != RESULT_OK || data == null || data.getData() == null || copying) return;
        Uri tree = data.getData();
        copying = true;
        copied = shown = 0;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh("Copying...");
        new Thread(() -> {
            String problem = null;
            try { importFrom(tree); }
            catch (Exception e) { problem = e.getMessage() == null ? e.toString() : e.getMessage(); }
            String said = problem;
            runOnUiThread(() -> {
                copying = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                refresh(said);
            });
        }).start();
    }

    private static class Doc {
        String id, name;
        boolean dir;
    }

    private List<Doc> list(Uri tree, String id) throws IOException {
        List<Doc> out = new ArrayList<>();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        String[] cols = { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE };
        try (Cursor c = getContentResolver().query(kids, cols, null, null, null)) {
            if (c == null) throw new IOException("That folder could not be read.");
            while (c.moveToNext()) {
                Doc d = new Doc();
                d.id = c.getString(0);
                d.name = c.getString(1);
                d.dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2));
                out.add(d);
            }
        }
        return out;
    }

    private void importFrom(Uri tree) throws IOException {
        String root = DocumentsContract.getTreeDocumentId(tree);
        boolean found = false;
        for (Doc d : list(tree, root)) if (!d.dir && d.name.equalsIgnoreCase(EXE)) found = true;
        if (!found) throw new IOException("There is no " + EXE + " directly in that folder. Choose the folder that holds it.");
        /* copy beside the current files and swap at the end, so a failed copy leaves the old ones working */
        File dest = gameDir(this), part = new File(dest.getPath() + ".part");
        delete(part);
        copyDir(tree, root, part);
        delete(dest);
        if (!part.renameTo(dest)) throw new IOException("The copied files could not be put in place.");
    }

    private void copyDir(Uri tree, String id, File to) throws IOException {
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("Could not create " + to.getName() + ".");
        ContentResolver cr = getContentResolver();
        byte[] buf = new byte[1 << 20];
        for (Doc d : list(tree, id)) {
            if (d.name.contains("/") || d.name.equals("..")) continue;
            File f = new File(to, d.name.equalsIgnoreCase(EXE) ? EXE : d.name);
            if (d.dir) { copyDir(tree, d.id, f); continue; }
            try (InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id));
                 OutputStream out = new FileOutputStream(f)) {
                if (in == null) throw new IOException("Could not read " + d.name + ".");
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    copied += n;
                    if (copied - shown > (10 << 20)) {
                        shown = copied;
                        long mb = copied >> 20;
                        runOnUiThread(() -> text.setText("Copying... " + mb + " MB"));
                    }
                }
            }
        }
    }

    private static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        f.delete();
    }
}
