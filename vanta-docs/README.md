# Vanta Docs

A document reader for Android phones and Fire TV / Android TV, in the Vanta black-and-violet look.
It only reads: it has the read-storage permission, no write permission and no `INTERNET` permission.

| Kind | Endings | How it is shown |
| --- | --- | --- |
| PDF | pdf | Real pages (pdf.js), password PDFs, find across all pages, pinch zoom that re-sharpens |
| Word | docx, docm | Reading view (text fits the screen) or page layout (as printed) |
| Spreadsheets | xlsx, xls, xlsm, ods, csv, tsv | Grid with sheet tabs, frozen row and column labels, merged cells |
| PowerPoint | pptx, ppsx | Drawn slides; falls back to each slide's words if a file cannot be drawn |
| Ebooks | epub | One continuous book with pictures |
| OpenDocument | odt, odp | Text, lists, tables and pictures; slides as words |
| Old Office | doc, ppt | Text only (xls is shown fully) |
| Text | txt, md, json, xml, rtf, logs, code | Markdown is formatted, JSON is indented, RTF is text only |
| Pictures, web pages | png, jpg, gif, webp, svg, html | As they are (scripts in web pages never run) |

Home screen: every document on the device newest first, filters by kind, Recent, and a folder browser.
Other apps can hand documents over with "Open with" or Share.

On a TV: up/down scroll, left/right change page (or move across a spreadsheet), Play/Pause zooms, OK or the
menu button opens the options (find, go to page, zoom, dark pages, next sheet).

## How it is built

- `app/app/src/main/assets/www/` is the viewer: one page (`viewer.html`, `viewer.js`, `viewer.css`) that draws
  every kind of document. It runs in a WebView with network loads blocked. It reaches the open document only
  through the `Host` bridge (`Host.read(offset, length)` returns base64), so files are never copied or exposed.
- `tools/fetch-libs.sh` downloads the rendering libraries at exact versions from npm into `www/lib/` (not kept
  in the repo): pdf.js 3.11 (Apache 2.0), docx-preview (Apache 2.0), SheetJS (Apache 2.0), JSZip (MIT),
  marked (MIT), pptx-preview (ISC).
- The Java side (`ViewerActivity`, `MainActivity`, `DocSource`) is plain Android framework code like Vanta Zip:
  no AndroidX, no Kotlin, no layout files, and the same `Overlay` sheets instead of system dialogs.
- `targetSdk` is 29 on purpose (see `vanta-files/README.md`): one APK then reads storage on both Fire OS and phones.

## Test before pushing

```bash
vanta-docs/tests/run.sh        # needs Chrome, node playwright, and the Python packages named in make_samples.py
```

It writes a made-up document of every kind, opens each one in the viewer page in headless Chrome with a
stand-in for `Host`, and checks the type, page count, words on the page, PDF password flow, PDF find, the
big-file path, and that scripts inside documents did not run. Screenshots land in the samples folder.
This proves the drawing code. It does not prove the Android side (the bridge, keys, focus, printing).

## Build

`.github/workflows/vanta-docs-android.yml` puts the APK on the `vanta-docs-latest` release:
`https://github.com/forgeframehq/apps/releases/download/vanta-docs-latest/VantaDocs.apk`
A failed build's compiler output is on `vanta-docs-errors` as `build-error.txt`.

## Not done yet

- Editing, filling PDF forms, PDF links and outlines.
- Old .doc and .ppt show text only. Password-protected Word and Excel files do not open.
- An ebook is one long scroll with no table of contents or saved position.
- Play Store needs targetSdk 35 and a different way to reach storage (the system file picker).
