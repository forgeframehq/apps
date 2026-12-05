# Vanta Get

A download manager for Android phones, in the Vanta black-and-violet look. Built because Chrome's own
downloader fails on big ZIP and ISO files and corrupts them when a download is paused and resumed.

- **Safe resume.** A connection may only continue a file if the server answers `206` with a `Content-Range`
  that starts exactly where we asked and gives the same total size, and its `Last-Modified` (or, with no date,
  its `ETag`) still matches. Otherwise the download stops and says why. It never writes bytes it cannot place.
- **Servers that can't resume** are never "resumed": those downloads start again from zero, and the app warns
  before pausing one.
- **Split downloading**: up to 16 connections per file; when one finishes it takes over half of the biggest
  remaining piece. Backs off by itself when a site limits connections.
- **Auto-retry** with growing waits; progress is saved to disk every two seconds, after the bytes themselves.
- **Fresh link**: when a link expires, paste a new one to the same file and it continues.
- **Checks at the end**: any checksum the server publishes (`x-goog-hash`, `Repr-Digest`, `Digest`), a ZIP's
  index, and SHA-256 on demand. The file keeps a `.vget` ending until it is complete.
- **Two ways in**: Share a link from Chrome, or use the built-in browser, which catches downloads together
  with the site's cookies (logins, countdown pages).
- Runs as a foreground service with a progress notification; queue, Wi-Fi only, downloads at once.

## Code map

- `Task.java`, `Http.java`, `Downloader.java`, `Manager.java`: the engine. No Android imports.
- `DownloadService.java`: keeps the process alive, notification, wake locks, Wi-Fi-only gate.
- `MainActivity.java`: the list and every action. `BrowserActivity.java`: the catching browser.
- `App.java`: the one `Manager`, settings, status wording. `Overlay`, `Ui`, `TypeIcon`, `FilesProvider`: shared helpers.

## Test before pushing

```bash
vanta-get/tests/run.sh      # needs only a JDK
```

`EngineTest.java` runs the real engine against a local server that drops connections, swaps the file,
forgets how to resume, expires links, limits connections and lies about offsets, and compares every finished
file byte for byte. The build workflow runs it too and fails if it fails. It does not cover the Android side
(service, notification, browser, writing into the public Download folder).

## Build

`.github/workflows/vanta-get-android.yml` puts the APK on the `vanta-get-latest` release:
`https://github.com/forgeframehq/apps/releases/download/vanta-get-latest/VantaGet.apk`
A failed build's output is on `vanta-get-errors` as `build-error.txt`.

## Not done yet

- Downloads are not restarted after the phone reboots until the app is opened.
- No choice of download folder (always Download), no speed limit, no scheduling.
- Video-site streams (HLS/DASH) and `blob:` downloads cannot be captured.
- `targetSdk` is 34: from 35 Android limits a data-sync service to 6 hours a day.
