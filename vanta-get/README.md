# Vanta Get

A browser for Android phones with a download manager built into it, in the Vanta black-and-violet look.
It began as the download manager alone (Chrome's own downloader fails on big ZIP and ISO files and
corrupts them when a download is paused and resumed) and grew a browser because the sites those files
come from are full of countdowns and pop-up adverts.

## The browser

Pages are drawn by **Firefox's engine, GeckoView**, which travels inside the app. It replaced Android's
built-in WebView in December 2026: on Sudhi's phone the WebView build closed the whole app, even on plain
sites, and nothing on the emulator ever reproduced it. The engine's major version is pinned in
`engine.txt`; every build takes the newest release of that major.

- **Tabs.** One `GeckoSession` per tab, shown one at a time in a single `GeckoView`. Tabs out of sight stay
  open and their scripts keep running, so a countdown is still counting when you come back.
- **Pop-up adverts are kept away without touching the page.** A window a page asks for becomes a tab if it
  is the same site's, a download if it is a file, and is otherwise blocked with a notice and an "Open it"
  button. The rules are in `Popups.java`. A blocked window is still *given* to the page, out of sight, and
  thrown away a few seconds later, because pages that notice a refused pop-up often send the whole tab to
  the advert instead. An empty window is judged by the first address it is sent to.
- **Lock this page** sends anything the page itself navigates to into a new tab. The engine also stops an
  advert's frame from redirecting the whole page, and says so in the same notice.
- **History** (searchable), **bookmarks**, a start page, and a menu when a link, picture or video is held.
- **Downloads are caught** when a site starts one, and offered to the download manager.
- **What this engine leaves to the app**, and so is in `Browser.java`: message boxes, drop-down lists,
  sign-in boxes, error pages, full screen, and what happens when a page's process dies (the page is loaded
  again; three times in a minute and it is left alone with a message).
- It is a layer inside `MainActivity`, not a screen of its own, so looking at the downloads list and coming
  back reloads nothing. The app opens on the browser, and is offered wherever Android offers a browser.

## The download manager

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
- Runs as a foreground service with a progress notification; queue, Wi-Fi only, downloads at once.

## When something goes wrong on the phone

There is no adb in this workflow, so the app collects its own evidence, and one tap copies it:

- **Android's own record of why the app's processes ended** (`App.exits`, Android 11+): crashed in the app's
  code, crashed in native code, stopped responding, killed for memory. It goes back before the installed
  version, so a new build can explain an old build's crashes.
- **The engine's crash notes** (`EngineCrashes`, a service the engine starts in a process of its own): which
  process, and the engine's reason if it gives one. The crash dump is deleted, nothing is sent anywhere.
- A stack trace if the app's own Java crashed, the state of the downloads, and the activity log.

If the app went away by itself, the next launch says so and offers "Copy the report". The same report is
under the downloads list's menu, "Copy the activity log".

## Code map

- `Task.java`, `Http.java`, `Downloader.java`, `Manager.java`, `Log.java`: the download engine. No Android imports.
- `Popups.java` (what a requested window becomes) and `Pages.java` (history and bookmarks): no Android imports.
- `Browser.java`: tabs, the browser's bars and menus, everything a page tells the browser (`Events`), windows
  pages ask for (`window`, `decoy`), catching downloads.
- `MainActivity.java`: the downloads list, every action on a download, and the host of the browser layer.
- `DownloadService.java`: keeps the process alive, notification, wake locks, Wi-Fi-only gate.
- `App.java`: the one `Manager`, the one `GeckoRuntime`, settings, the report. Android starts this class in
  every one of the engine's processes too; only the app's own process sets anything up.
- `EngineCrashes.java`: the engine's crash notes. `Overlay`, `Ui`, `TypeIcon`, `FilesProvider`: shared helpers.

## Test before pushing

```bash
vanta-get/tests/run.sh             # the download engine and the pop-up rules; needs only a JDK
vanta-get/tests/run.sh stress 90   # the timing-sensitive download cases at random sizes and speeds
vanta-get/tests/check-compile.sh   # compiles the app's Java against Android and the browser engine
```

`EngineTest.java` runs the real engine against a local server that drops connections, swaps the file,
forgets how to resume, expires links, allows one connection, works once, answers in slices and lies about
offsets, and compares every finished file byte for byte. `RulesTest.java` checks the pop-up rules and the
history store. The build workflow runs both and fails if they fail.

`check-compile.sh` exists because the APK cannot be built in a session, and a typo in a call to the engine
would otherwise cost a five-minute round trip. It fetches Android's API (`android.jar`, from a public copy on
GitHub) and the engine's (`geckoview-classes.jar`, from this repo's `vanta-get-kit` release, which the
"Vanta Get - engine kit" workflow fills from Mozilla's package server). When writing against the engine, read
its API from that jar (`javap -cp ~/.cache/vanta-get-kit/geckoview-classes.jar org.mozilla.geckoview.GeckoSession`)
or from Mozilla's listing and example browser, not from memory:
`https://raw.githubusercontent.com/mozilla-firefox/firefox/release/mobile/android/geckoview/api.txt` and
`.../mobile/android/geckoview_example/`.

## Tried on an Android emulator by the build

The workflow's second job, `device`, installs a debug build of the app on an Android 14 emulator and uses it
the way a person would, with real taps: `app/app/src/androidTest/java/com/forgeframe/vantaget/DeviceTest.java`
(UiAutomator). The site it uses is a pretend one that runs on the build machine, `tests/device/site.py`: a
countdown page whose button first pops an advert from another address and then gives the file, links that
ask for new windows, an advert that takes over the tab, a page with a drop-down list, a message box and an
advert sent to an empty window, and files that are slow, work once, or allow one connection at a time.
`tests/device/run-on-emulator.sh` runs the walk-through and collects what it produced.

It covers: the app opens on the browser; a pop-up is blocked and the page keeps its session number (so
nothing reloaded it and its countdown stands); "Open it"; a link to another site that asks for a new window
(held back, one tap from opening) and one to the same site (a tab); tabs; a held link; a locked page; the
download is caught and the file in the public Download folder matches the site byte for byte; the page is
still there after a visit to the downloads list; history; the page's process crashing; a drop-down list and
a message box; pause half way and resume; a link shared from another app.

The results go on the `vanta-get-device` release, which a session can download:

```bash
mkdir -p /tmp/dev && cd /tmp/dev
for a in $(gh api repos/forgeframehq/apps/releases/tags/vanta-get-device --jq '.assets[].name'); do
  curl -sL -o "$a" "https://github.com/forgeframehq/apps/releases/download/vanta-get-device/$a"
done
```

- `which-run.txt` says which run and commit the files are from. Check it first: the release is reused.
- `notes.txt` lists each step and ends with `ALL STEPS PASSED`; on a failure it holds what was on screen and
  the app's activity log, which in a debug build records every load a page asks for.
- Then look at the screenshots. A step can pass on text while the screen is wrong.
- `app-activity-log.txt` is the app's own log, `engine-crashes.txt` the engine's crash notes, `logcat.txt`
  the device's, `site-log.txt` the pretend site's.

**The APK reaches the download link only if this job passes** (the third job, `publish`, needs both others).
A build that fails the walk-through leaves the previous APK where it was.

What it does not prove: the emulator runs the debug build with the engine's x86_64 code, and the phone gets
the same Java with the engine's arm64 code, which runs for the first time on the phone. The site is made up.
When a real site gets past the browser, put its trick in `site.py` first, watch the walk-through fail, then
fix the app. A run can also fail for the emulator's own reasons (its launcher hanging on a busy machine):
read the screenshot before believing a failure.

## Build

`.github/workflows/vanta-get-android.yml` puts the APK on the `vanta-get-latest` release:
`https://github.com/forgeframehq/apps/releases/download/vanta-get-latest/VantaGet.apk`
A failed build's output is on `vanta-get-errors` as `build-error.txt`.

- The APK is about 98 MB: the engine is 180 MB of native code per kind of processor, compressed inside the
  APK. The release build carries arm64 only (phones); the debug build carries x86_64 only (the emulator).
- The engine and the libraries it brings need Android Gradle plugin 9.1 or later, Gradle 9.3.1 and
  `compileSdk 37`. `targetSdk` stays 34: from 35 Android limits a data-sync service to 6 hours a day.
- **Raise the engine about once a month**: change the number in `engine.txt` to the newest release (the kit
  workflow's `packages.txt` on the `vanta-get-kit` release lists it), read the "GeckoView" changelog for
  changes to what `Browser.java` uses, run `check-compile.sh`. The engine's security fixes only reach the
  phone when a new APK is installed, so this is not optional for an app that is used as a browser.
- GeckoView is Mozilla's, under the Mozilla Public License 2.0; its source is at
  `https://github.com/mozilla-firefox/firefox`. The app's About box says so.

## Not done yet

- **The download manager does not have the browser's cookies.** A download that only works while signed in
  to the site may be refused. The fix is to fetch through the engine's own network stack (`GeckoWebExecutor`).
- **A link that opens another site in a new window is held back like a pop-up** (one tap on "Open it"): the
  engine asks the same question for a tapped link and for a script, so the app cannot yet tell them apart.
  A small built-in extension that reports what was tapped would restore it.
- A download the browser catches has already been asked for once by the page before the app gets its
  address, so a link that works exactly once can arrive spent. Holding the link and choosing "Download this
  link with Vanta Get" avoids the page's request. Not tried on the emulator.
- No advert blocker beyond the menu's "Trackers and their adverts" switch (Firefox's own lists). uBlock
  Origin runs on this engine and is the next step.
- Sending a file to a site (upload), and asking before a site uses the camera, microphone, location or
  notifications: refused for now. Date and colour pickers are not drawn.
- No private tabs, desktop-site switch or find in page yet.
- No list of harmful sites: the engine's Safe Browsing needs a key from Google that the app does not have.
- Open tabs come back after a restart with their address only, not their back-and-forward pages.
- Downloads are not restarted after the phone reboots until the app is opened.
- No choice of download folder (always Download), no speed limit, no scheduling.
- Video-site streams (HLS/DASH) and `blob:` downloads cannot be captured.
- Phones with 32-bit-only processors cannot install the APK.
