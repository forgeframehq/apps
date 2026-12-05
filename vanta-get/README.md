# Vanta Get

A download manager for Android phones, in the Vanta black-and-violet look. Built because Chrome's own
downloader fails on big ZIP and ISO files and corrupts them when a download is paused and resumed.

- **Safe resume.** A connection may only continue a file if the server answers `206` with a `Content-Range`
  that starts exactly where we asked and gives the same total size, and its `Last-Modified` (or, with no date,
  its `ETag`) still matches. Otherwise the download stops and says why. It never writes bytes it cannot place.
- **Servers that can't resume** are never "resumed": those downloads start again from zero, and the app warns
  before pausing one.
- **Behaves like a browser on strict sites.** The first request is a plain "file from byte 0" and is also the
  one that downloads, so a link that works once sees one request. Extra connections are only tried once that
  one is delivering; if the site turns them away (403, 429, an error page, silence) they leave quietly and the
  first connection reads on through their share. Only a connection working alone can declare a download dead.
- **Split downloading** where the site allows it: up to 16 connections; a connection that finishes takes over
  half of the biggest remaining piece.
- **Auto-retry** with growing waits; progress is saved to disk every two seconds, after the bytes themselves.
- **Fresh link**: when a link expires, paste a new one to the same file and it continues.
- **Checks at the end**: any checksum the server publishes (`x-goog-hash`, `Repr-Digest`, `Digest`), a ZIP's
  index, and SHA-256 on demand. The file keeps a `.vget` ending until it is complete.
- **A real browser inside**, built for download sites:
  - Tabs. A page is never replaced by a window it asked for: that becomes a new tab, or is blocked if it is a
    pop-up advert (a script opening another site's page on a tap). The page underneath and its countdown stay.
    The rules are in `Popups.java`.
  - The window is always *given* to the page and then discarded out of sight, because pages that detect a
    refused pop-up often send the whole tab to the advert instead.
  - "Lock this page" sends anything the page itself navigates to into a new tab.
  - History (searchable), bookmarks, a start page, long-press on a link (new tab, download, copy).
  - It is a layer inside `MainActivity`, not a screen of its own, so looking at the downloads list and coming
    back reloads nothing. Tabs that are out of sight are paused for sound and video only; scripts keep running.
  - If the page's process dies (heavy pages run out of memory) only that page is reloaded.
- Runs as a foreground service with a progress notification; queue, Wi-Fi only, downloads at once.
- A crash report and an activity log can be copied from the app, because there is no adb in this workflow.

## Code map

- `Task.java`, `Http.java`, `Downloader.java`, `Manager.java`, `Log.java`: the download engine. No Android imports.
- `Popups.java` (what a requested window becomes) and `Pages.java` (history and bookmarks): no Android imports.
- `Browser.java`: tabs, the browser's bars and menus, catching downloads.
- `MainActivity.java`: the downloads list, every action on a download, and the host of the browser layer.
- `DownloadService.java`: keeps the process alive, notification, wake locks, Wi-Fi-only gate.
- `App.java`: the one `Manager`, settings, status wording, crash catcher. `Overlay`, `Ui`, `TypeIcon`, `FilesProvider`: shared helpers.

## Test before pushing

```bash
vanta-get/tests/run.sh             # needs only a JDK
vanta-get/tests/run.sh stress 90   # the timing-sensitive download cases at random sizes and speeds
```

`EngineTest.java` runs the real engine against a local server that drops connections, swaps the file,
forgets how to resume, expires links, allows one connection, works once, answers in slices and lies about
offsets, and compares every finished file byte for byte. `RulesTest.java` checks the pop-up rules and the
history store. The build workflow runs both and fails if they fail. Nothing here covers the Android side
(the browser's WebView behaviour, the service, the notification, writing into the public Download folder).

## Build

`.github/workflows/vanta-get-android.yml` puts the APK on the `vanta-get-latest` release:
`https://github.com/forgeframehq/apps/releases/download/vanta-get-latest/VantaGet.apk`
A failed build's output is on `vanta-get-errors` as `build-error.txt`.

## Not done yet

- Downloads are not restarted after the phone reboots until the app is opened.
- No choice of download folder (always Download), no speed limit, no scheduling.
- Video-site streams (HLS/DASH) and `blob:` downloads cannot be captured.
- A download a site starts with a form (POST) is caught as an address only; the engine's own GET may be refused.
- The browser has no full-screen video, file upload, find in page or desktop-site switch.
- An advert that takes over the tab itself (not a pop-up) still replaces the page unless the page was locked first.
- `targetSdk` is 34: from 35 Android limits a data-sync service to 6 hours a day.
