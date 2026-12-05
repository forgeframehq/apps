package com.forgeframe.vantadocs;

import android.webkit.MimeTypeMap;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Which files count as documents, and which group each belongs to. */
final class Docs {
    static final int ALL = 0, PDF = 1, WORD = 2, SHEET = 3, SLIDES = 4, BOOK = 5, TEXT = 6, OTHER = 7;
    static final String[] GROUPS = {"All", "PDF", "Word", "Sheets", "Slides", "Books", "Text"};

    private static final Set<String> WORDS = set("doc", "docx", "docm", "dotx", "rtf", "odt");
    private static final Set<String> SHEETS = set("xls", "xlsx", "xlsm", "xlsb", "csv", "tsv", "ods");
    private static final Set<String> DECKS = set("ppt", "pptx", "ppsx", "pps", "pptm", "odp");
    private static final Set<String> TEXTS = set("txt", "md", "markdown", "json", "xml", "log", "html", "htm", "srt",
            "yml", "yaml", "ini", "conf", "cfg", "nfo");
    private static final Set<String> IMAGES = set("png", "jpg", "jpeg", "gif", "webp", "svg", "bmp");
    /** What the search of the whole device collects. Loose text files are left out: phones are full of them. */
    private static final Set<String> LISTED = set("pdf", "doc", "docx", "docm", "rtf", "odt", "xls", "xlsx", "xlsm",
            "csv", "ods", "ppt", "pptx", "ppsx", "odp", "epub", "txt", "md");

    private Docs() {
    }

    private static Set<String> set(String... s) {
        return new HashSet<>(Arrays.asList(s));
    }

    static String ext(String name) {
        int dot = name.lastIndexOf('.');
        return dot <= 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.US);
    }

    static int group(String name) {
        String e = ext(name);
        if (e.equals("pdf")) return PDF;
        if (WORDS.contains(e)) return WORD;
        if (SHEETS.contains(e)) return SHEET;
        if (DECKS.contains(e)) return SLIDES;
        if (e.equals("epub")) return BOOK;
        if (TEXTS.contains(e)) return TEXT;
        return OTHER;
    }

    static boolean listed(String name) {
        return LISTED.contains(ext(name));
    }

    /** True if Vanta Docs should try to open it itself when it is tapped in the file browser. */
    static boolean opens(String name) {
        return group(name) != OTHER || IMAGES.contains(ext(name));
    }

    static String mime(String name) {
        String e = ext(name);
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(e);
        return m != null ? m : "application/octet-stream";
    }
}
