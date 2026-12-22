# Lessons

Newest first. One entry per thing that cost real time. Say what happened, why, and what to do instead.

## 2026-11-22 — Reps

**Get the references before designing.** The first build was functional but generic and was called "meh". The redesign from eight reference screenshots landed immediately. Ask for references at the start.

**Pick the framework by the kind of product.** We built it three times: Expo, then Godot, then Expo again. Godot worked and exported an APK from the session, but a form-heavy app wants native lists and keyboards. For apps: Expo. For games: Godot.

**Standalone first.** The first design needed a deployed server before the app did anything, and the server could not be deployed from the session. Making the app local-first removed the blocker and made it better.

**An Expo APK cannot be built in a Claude session.** Google's Maven repository and Expo's servers are blocked. GitHub Actions builds it in about 22 minutes: `expo prebuild` then `./gradlew assembleRelease`.

**Attach the APK to a release, not only an artifact.** Artifacts need a GitHub login, arrive zipped, and cannot be fetched from the session. A release asset is a plain link.

**Android merges asset names that differ only in punctuation.** Exercise ids such as `3_4_Sit-Up` are unsafe as file names. Bundled images use numbers.

**Expo's file-system and notifications APIs had changed.** SDK 58 uses `new File(Paths.document, name)`; the older function-style API throws. Read the `.d.ts` in `node_modules` first.

**Do not let the default tab depend on a setting.** `initialRouteName` on the tab navigator was not accepted. Making the opening tab the `index` route is simpler and always works.

**Test typing at human speed.** `selectTextOnFocus` selects the text a moment after focus on web; a script that types instantly loses the first character. Wait 200 ms after clicking a field. This is a test artefact, not an app bug.

**Per-keystroke saves are fine; per-keystroke full redraws are not.** Keep clocks and timers in their own small components.

**Cloudflare D1 limits shape the code.** A statement can bind at most 100 values, and free plans cap queries per request. Insert many rows per statement and keep the number of statements per request low.

**A server that seeds itself beats a setup script.** Loading 876 library rows through the dashboard was impractical from a phone; loading them on first request needs nothing from the user.

**Background commands that wait on input hang the session.** `cat > file` with no input, or `curl` with no timeout against a dead server, blocks until killed. Always give `curl` a `-m` timeout.

**Stale data models bite quietly.** When the app moved to local-first, the old online-only client was left in the zip and no longer matched. Remove what a change makes obsolete.

## 2026-11-22 — Exercise names

**Rename by rule, then curate.** The open dataset's names were inconsistent ("Barbell Bench Press - Medium Grip", "Pullups"). `reps/tools/exercise_names.py` turns them into "Movement - Variation (Equipment)" with rules plus an overrides table. Reviewing the full output by equipment group caught what rules alone got wrong.

**Keep ids and file numbering stable when renaming.** Pictures are numbered by the dataset's original order, so a rename changes two JSON files and no images. Saved routines and workouts refresh their stored names from the library on launch, and the server re-seeds its library when a name differs.

## 2026-11-22 — Reps: Coach tab replaces Connectors

- **A setup screen is not a tab.** Connectors was used once and then sat in the tab bar. Tabs are for things opened every session; setup goes one level down (Coach → Connect an assistant, also in Settings).
- **Make the feature work offline first, then let the assistant add to it.** Coach (check-in, review, next targets, weekly view) is plain arithmetic on local history in `src/lib/coach.ts`. The assistant is an extra, so the tab is never empty for someone who connects nothing.
- **One MCP server serves Claude, ChatGPT and Gemini.** All three accept a custom remote MCP address, so there is one connector address and three sets of instructions, not three integrations. ChatGPT and Gemini are untested here and have plan/region limits; say so in the app.
- **New per-workout data without a schema change:** the check-in is stored on the phone as its own field and appended to the workout notes when uploaded (`notesWithCheckin` in `sync.ts`), so the server and the assistant see it with no backend change.
- **Renaming a route:** grep for the old path in `router.push`, the root `Stack.Screen` names, and the e2e test; TypeScript does not catch a stale route string.

## 2026-11-23 — Reps: offline coach and the Reps-branded connector

- **"AI" features that are really arithmetic should stay arithmetic.** The monthly report, muscle balance, plateau and deload detection are plain rules over local history (`src/lib/coach.ts`). Free, offline, instant, and testable. Save a real model for conversation.
- **A Claude subscription cannot power chat inside our app.** Chat in-app means an API key billed per message. The free route is the connector: the user talks in the Claude app and our server only supplies data and actions. Claude's free plan allows one custom connector (checked 2026-11-23).
- **Branding a custom connector without directory approval:** `serverInfo.title`, the `instructions` string returned by `initialize` (this is where the coaching behaviour lives), tool titles, and MCP `prompts` as conversation starters. A logo and one-tap connect need a directory listing, which needs real sign-in (OAuth) on the server.
- **Give the assistant one "briefing" tool.** `get_coach_briefing` returns recent workouts, a 30-day summary and routines in one call, so the assistant does not need five calls before it can say anything useful.
- **Compare a month in progress with the same number of days of the month before**, not the whole month, or every report on the 10th says you are down 60%.
- **Expo adds permissions the app does not use** (draw over other apps, external storage). Remove them with `android.blockedPermissions` in `app.json` and check the built APK's manifest.

## 2026-11-23 — Reps: themes, Hevy import, editing history

- **Theme without a rewrite:** keep colours in one mutable object (`src/lib/theme.ts`), read it at render time (never inside `StyleSheet.create` or a module-level table), and put `key={accent}` on the root `Stack` so every screen remounts on a change. Text on the accent needs its own colour (`onAccent`): white on orange worked, white on volt green does not.
- **Importing another app's export:** match exercise names by a normalised word set (order, punctuation, plural and "bicep/biceps" ignored). Never map to the "nearest" name: a wrong link corrupts history. Unmatched names become custom exercises under the user's own name with a muscle guessed from keywords.
- **Deterministic ids for imported rows** (hash of start time + title) make a second import a no-op.
- **An export has no routines.** Rebuild them from the latest run of each workout name used at least twice, and link old workouts to them, or the coach has nothing to compare.
- **Recompute records in one chronological pass** after an import, an edit or a reset; the per-workout version is quadratic.
- **Assisted lifts invert "heavier is better".** Leave them out of records, targets and trend arrows until they are modelled properly.
- **Real data finds what seed data cannot:** 153-rep typos, a workout left running for 4 hours, one-off workout names, timed sets with no reps. Test with a real export (kept outside the repo), then write a made-up CSV for the automated test.
- **A new native module** (`expo-document-picker`) means `npm install` at the version in `node_modules/expo/bundledNativeModules.json` and committing `package-lock.json`, because CI runs `npm ci`.
- **Puppeteer and uppercase:** `Caption` upper-cases its text, so match rendered text case-insensitively.

## 2026-11-23 — Reps 1.3: closing the import gaps

- **Assisted lifts:** score them as body weight minus the help (`loadOf` in `store.ts`), so every record, trend and target rule works unchanged. Without a logged body weight they stay unscored. Leave them out of volume, which is what Hevy does and what the user's totals were compared against.
- **Borrow pictures, never history.** A custom exercise shows the photos of a library exercise with the same movement words and main muscle (`lookalike` in `names.ts`), and says so. Its history stays its own.
- **Compare totals with the app the data came from.** Volume was 2,230 lb higher than Hevy's for one workout; the difference was exactly the assisted sets.
- **Default workout names** ("Evening workout") repeat, so "used twice" is not enough to call something a routine.
- **A deploy workflow should pass when its secrets are missing** and say what to add, so pushing it never turns the repo red.
- **Test helper:** `type()` only replaces text in fields with `selectTextOnFocus`; elsewhere it appends.

## 2026-11-23 — Investors Club

- **Check what the free data plan really includes before designing around it.** Finnhub's free plan gives live quotes and company metrics but not price history ("candles" answer 403). Graphs come from Twelve Data's free plan instead (8 requests a minute, 800 a day). Both free plans are personal-use only: a product sold to schools needs a paid display licence.
- **A shared key needs a shared cache.** Thirty students opening the app would each fetch thirty prices. The server keeps one copy, and a row in the database acts as a lock so only one request at a time refreshes it; the rest get the copy already there.
- **Share rules between app and server by importing the same file.** The Worker imports `../../app/src/lib/rules.ts` and `provider.ts`. Wrangler bundles files outside its folder without complaint. Those files must not import React Native, and type-only `@/` imports need the same path alias in the backend's `tsconfig.json`.
- **Serve the website from the Worker.** `assets` with `not_found_handling: "single-page-application"` and `run_worker_first: ["/api/*"]` puts the web app and the API on one address, so the website needs no server setting. `build.command` in `wrangler.jsonc` builds the web export before each deploy; `SKIP_WEB_BUILD=1` skips it for tests.
- **Make a two-step write safe without transactions.** D1 batches cannot be conditional. Give the row a random `stamp`: the first statement updates it only if the old stamp still matches, and every later statement in the batch runs only if the new stamp is there. Two trades arriving together cannot both apply.
- **Sign-in for children without accounts:** class code + first name and last initial + a PIN they choose. Hash the PIN with the class and name, lock after ten wrong tries, and let the teacher reset it.
- **Test with a made-up market.** A `MOCK_MARKET` variable makes the server invent steady prices, so the end-to-end test needs no keys or network. It also means the real provider calls are untested until someone uses real keys: say so.
- **A value that rounds to 0.00% should not be coloured.** Floating-point leftovers showed "-$0.00" in red on a portfolio that had not moved.
- **Rewards shape behaviour.** Badges and levels pay for learning and diversifying, not for the number of trades, so the game does not teach children to trade often.
- **`wrangler dev` outlives a plain `kill`.** It starts `workerd` children, so killing the shell job left a server on the port and the next test run talked to the old one and failed everywhere. Start it with `setsid` and kill the process group, refuse to start if the port already answers, and wait for `/api/health` instead of sleeping.

## 2026-11-29 — Vanta Files (Fire TV file explorer)

- **Fire TV's installer fails on updates when the APK comes from Downloader or Send Files To TV** ("App not installed", no reason), even with the same signature and a higher versionCode. `adb install -r` of the same file works. Vanta Files installs through a `PackageInstaller` session instead and shows `EXTRA_STATUS_MESSAGE`, so the real reason is visible.
- **Fire OS has no "All files access" settings screen.** Target SDK 29 with `requestLegacyExternalStorage` and the normal storage permission instead of `MANAGE_EXTERNAL_STORAGE`.
- **Neither Google's Maven nor Maven Central is reachable from the session**, so Java cannot be compile-checked against `android.jar` here. Syntax is checked with `javalang`, and the workflow publishes compiler output to the `vanta-files-errors` release, because action artifacts cannot be downloaded from the session.
- **Fire TV ignores `android:banner` for sideloaded apps.** The home screen shows the square launcher icon with grey bars at the sides, whatever the banner is. Full-width tiles (and the big picture above the row) come from the app's Amazon Appstore listing, which sideloaded apps do not have. A full-bleed banner was tried in Vanta 1.6 and Vanta Files 1.0.3 and made no difference.

## 2026-12-04 — Vanta Zip (archive extractor)

- **Reading every archive format needs the native 7-Zip engine**: `com.sorrowblue.sevenzipjbinding:7-Zip-JBinding-4Android` on Maven Central (16 KB page aligned, package still `net.sf.sevenzipjbinding`). Pure-Java libraries cannot read RAR5. `zip4j` writes ZIPs, including AES passwords, and needs minSdk 26.
- **That library forces the toolchain**: it demands compileSdk 36 (so AGP 8.10 and Gradle 8.11) and its classes are Java 21 (so the workflow uses JDK 21). `targetSdk` can stay lower.
- **A native library is stored uncompressed by default.** The 7-Zip engine is 18 MB per ABI, which made a 32 MB APK. `packaging { jniLibs { useLegacyPackaging true } }` compresses it: 11 MB. Stripping did not help; the size is real code.
- **Feed 7-Zip through a `FileChannel`**, not a path: the same stream class then reads normal files, files handed over by other apps (`content://`), and `.001` pieces joined together.
- **Check the built APK from the session** with Python's `zipfile`: list `lib/`, read the ELF `LOAD` alignment, and grep `classes.dex` for class names. It proves what was packaged, not that it runs.

## 2026-12-05 — Vanta Docs (document reader)

- **Draw documents in a WebView page, and test that page in headless Chrome.** A native APK cannot run in a session, but the viewer page can: `vanta-docs/tests/run.sh` opens made-up files of every kind with a stand-in for the app's bridge. It caught three real bugs before the first build.
- **`hidden` does nothing on an element whose CSS sets `display`.** `#status{display:flex}` kept the loading screen on top of every document. Add `[hidden]{display:none!important}`. The test passed on text alone; only the screenshot showed it, so look at the screenshots.
- **Load UMD libraries one after another when one needs the other.** docx-preview and pptx-preview read the global `JSZip` at the moment they load; two script tags added together race.
- **Pass the file to the page through a JavaScript bridge, not a fake URL.** `Host.read(offset, length)` returning base64 needs no network stack, works with no INTERNET permission, and gives pdf.js random access to big PDFs (`PDFDataRangeTransport`). The pdf.js worker is started from a Blob built from the bundled file, because a `file://` page cannot start a worker from a path.
- **One APK for phone and Fire TV:** `LEANBACK_LAUNCHER` plus `LAUNCHER`, a banner, `touchscreen` not required, every button focusable with a visible focused state, and `FOCUS_BLOCK_DESCENDANTS` on the page while a sheet is open so the remote cannot wander behind it.

## 2026-12-05 — Vanta Get (download manager)

- **Keep the engine free of Android and test it with a JDK.** `vanta-get/tests/run.sh` runs the real `Downloader` against `com.sun.net.httpserver` set up to misbehave. It found two bugs no review had: two downloads started together picked the same file name (claim the name with `createNewFile` under a lock), and a server that can't resume plus a dropping connection looped for ever (count restarts and give up with a reason).
- **Why resumed downloads get corrupted, and the rule that prevents it:** only continue when the reply is `206` and its `Content-Range` starts exactly at the byte asked for with the same total. A `200` to a ranged request means "here is the whole file again"; appending that is the classic corruption.
- **Do not trust ETag alone.** Sites that serve one file from several machines give it a different ETag on each. Compare size and `Last-Modified` first; fall back to ETag only when there is no date.
- **Set `Accept-Encoding: identity`** on every request. `HttpURLConnection` otherwise asks for gzip and silently unpacks it, and byte offsets stop matching the file.
- **Save progress after the bytes.** `channel.force()` first, then write the task record to a temp file, sync it and rename it over the old one. The test stages a crash by copying the record before the data.
- **Thread.sleep(millis, nanos) throws if nanos is over 999,999.** In a test server that turned every response into a dropped connection.
- **Put a crash catcher and a copyable activity log in the first build, not the second.** Sudhi has no adb and reports from his phone, so "it crashes" arrives with nothing to go on. `App.catchCrashes()` writes the stack trace to a file, the next launch offers "Copy the report", and the menu has "Copy the activity log". Do the same in every new app.
- **Handle `onRenderProcessGone` in any WebView.** If the page's process dies (heavy ad pages run out of memory) and the app does not handle it, Android closes the whole app.

## 2026-12-05 — Vanta Get: the browser, and trying a build on an emulator

- **Use the app on an Android emulator in the build, and read what it saw, before sending the link.** The first two Vanta Get builds went to Sudhi having run on no Android at all, and both came back as "it doesn't work". GitHub's Linux runners can run an emulator: `reactivecircus/android-emulator-runner@v2`, API 34 `google_apis` x86_64, with KVM opened up by a udev rule. The `device` job in `vanta-get-android.yml` installs the app, drives it with real taps (UiAutomator, `DeviceTest.java`) against a pretend download site started on the runner (`vanta-get/tests/device/site.py`), and puts its notes, screenshots and logcat on the `vanta-get-device` release, because a session can download release assets but not artifacts. About five minutes. Copy it for any app where the question is how it behaves on a phone.
- **It is still not his phone.** The emulator's WebView is the one baked into the image (113 on API 34; a phone has a current one) and the site is made up. Say so with the link. When a real site beats the app, add its trick to `site.py`, watch the walk-through fail, then fix it.
- **From the emulator, `10.0.2.2` is the build machine.** A second "site" (an advert has to come from another address to count as a pop-up advert) is the same server reached by the machine's own network address, which the emulator can also reach.
- **Look at the screenshots, not only `ALL STEPS PASSED`.** The first run's opening screenshot was black: taken before the first frame was drawn. A file meant to be paused half way has to be served slowly, or it has finished before the test's finger gets there.
- **`chrome://crash` kills a WebView's page process on purpose.** That is how recovering from a dead page (`onRenderProcessGone`) got tested instead of assumed.
- **`setSupportMultipleWindows(false)` does not block pop-ups: it loads them over the page.** That was "the advert covers the finished countdown, and going back starts the timer again". Turn multiple windows on and decide in `onCreateWindow` what each requested window becomes.
- **Give a pop-up its window, then throw the window away.** A page can tell when `window.open` was refused, and advert scripts that notice send the whole tab to the advert instead. So `onCreateWindow` always hands over a hidden WebView, the first address it tries to load is judged (`Popups.decide`: a file is offered as a download; the link under the finger, or the same site, becomes a tab; anything else is blocked), and the hidden view is destroyed. The pretend site's page reports that it believes its window opened.
- **Keep a browser's pages in the activity the user comes back to.** An Activity of its own is destroyed, countdowns included, when the user goes back to the downloads list. As a layer inside `MainActivity` that is shown and hidden, pages stay as they were; the walk-through compares a page's session number before and after. For pages out of sight call `onPause()` on that WebView only: `pauseTimers()` stops scripts in every WebView in the app, including the countdown being waited for.
- **Make the first request the download.** A separate "what is this file?" request spends a link that works once, and strict sites refuse the second. Ask for `bytes=0-` and keep reading that same answer; add connections only once it is delivering; and let a connection that is turned away (403, 429, an error page) leave quietly. Only a connection working alone may declare the download dead. `EngineTest` has a server for each case.

## 2026-12-06 — Vanta Get moves to Firefox's engine (GeckoView)

- **The emulator passing did not mean the phone would.** The WebView browser passed all 19 emulator steps and still closed the whole app on Sudhi's phone, even on plain sites. Ask what he sees with tappable choices (he answers those; he does not paste logs), and put Android's own exit record in the app: `ActivityManager.getHistoricalProcessExitReasons` (Android 11+) says why each of the app's processes ended and goes back before the installed version, so a new build can report an old build's crashes. See `App.exits`.
- **Java for an Android app can be compile-checked in a session.** Only the APK cannot be built. `raw.githubusercontent.com` is reachable, and the Soot project keeps `android.jar` for every API level there (`Sable/android-platforms`). `javac -cp android.jar` plus a one-line stand-in for `R` finds the compiler's errors in seconds. `vanta-get/tests/check-compile.sh` does it.
- **A library from a server the session cannot reach: have a workflow put its class files on a release.** `vanta-get-kit.yml` fetches GeckoView from `maven.mozilla.org`, takes `classes.jar` out of the AAR and attaches it (with the POM and the AAR's manifest) to the `vanta-get-kit` release. With that jar, 1,900 lines against an API never used before compiled first time in CI.
- **Read a library's API from its files, not from memory.** `javap -cp classes.jar <class>`, Mozilla's `api.txt` and their example browser (`mozilla-firefox/firefox` on GitHub, `mobile/android/geckoview_example`) answered every question. The `release` branch can be one version ahead of what is on their package server: pin the version the server has.
- **GeckoView's requirements decide the toolchain:** `compileSdk 37`, Android Gradle plugin 9.1+, Gradle 9.3.1 (the build's AAR-metadata check says exactly what it wants). With plugin 9 write `abiFilters.add('arm64-v8a')` and `url = uri(...)`: the old space-separated forms are going away.
- **The engine is 180 MB of native code per kind of processor.** Carry one kind per build type (arm64 in release for phones, x86_64 in debug for the emulator) and compress it in the APK (`useLegacyPackaging`): 98 MB. Keep `omni.ja` uncompressed (`androidResources { noCompress 'ja' }`).
- **Android starts the `Application` class in every one of the engine's processes.** Check the process name first and set nothing up outside the app's own process, or each page process gets its own download manager and log.
- **The engine announces that a page is starting before it asks whether the load may go ahead.** A rule in `onPageStart` that unlocked a locked page "because the user went somewhere else" therefore unlocked it for the very navigation the lock was meant to stop. Decide navigation only in `onLoadRequest`.
- **`window.open('')` arrives in `onLoadRequest` with an empty address.** Treating empty as "not a web address" refused every empty window, which pages then noticed.
- **A new window must be answered with a session that is not open yet;** the engine opens it and loads the address itself. A blocked pop-up gets such a session too, with scripts off, shown to nobody and closed after eight seconds, so the page cannot tell it was blocked.
- **A tapped link and a script's pop-up look the same to the app** (`onLoadRequest` with target "new window", then `onNewSession`, both with a user gesture). Until a content script reports what was tapped, a link to another site that asks for a new window is held back like a pop-up.
- **Whatever a page asks the app to draw must always get an answer.** Message boxes, drop-down lists and sign-in boxes each hold a `GeckoResult` the page is waiting on. `Overlay.whenClosed` completes it however the sheet went away.
- **The engine's crash handler is started as a foreground service:** it must call `startForeground` at once, be declared `foregroundServiceType="specialUse"` with its property and permission, and run in its own process (`EngineCrashes`).
- **For UiAutomator to read a GeckoView page,** set `runtime.getSettings().setForceEnableAccessibility(true)` and `fullAccessibilityTree(true)` on the session (debug builds only). A closed drop-down list still has no text: the test taps it by position. `about:crashcontent` crashes a page's process on purpose.
- **Do not publish what failed.** The APK used to be attached to the download link whether or not the walk-through passed. Now a third job needs both the build and the walk-through, so a broken build cannot replace the one Sudhi has. Six of the eight builds this day failed the walk-through; none reached him.
- **An emulator run can fail for the emulator's own reasons.** One run "failed at step 1" with the app open and working behind Android's "Pixel Launcher isn't responding" box. The screenshot showed it in a second. The test now dismisses that box, and the script sets `hide_error_dialogs`.

## Over & Out (Godot cricket game)

**A Godot APK builds in the session in 20 seconds.** Export templates come from GitHub releases, `apksigner` from dl.google.com (allowed in this environment). No Gradle, no Actions run.

**Software rendering is slow, so draw only what you keep.** The self-playing test sets `RenderingServer.render_loop_enabled = false` and turns it on for the frames it saves: a full over with 60 pictures takes about 45 seconds instead of many minutes. Use `--fixed-fps 60` so game time does not depend on drawing speed.

**Pose sport movements with IK and a few numbers, not keyframed bones.** Hands follow the bat and the bat is aimed at the ball's real position, so contact always looks right whatever the delivery.

**A Control inside a CanvasLayer has no size by itself.** Anchors did nothing and every control drew at 0,0. Set `size` from the viewport and on `size_changed`.

**Godot on the Android emulator in Actions: use `-gpu swangle_indirect`.** With `swiftshader_indirect` every shader fails ("active uniforms exceed GL_MAX_FRAGMENT_UNIFORM_VECTORS (261)") and the screen stays white, though the same APK is fine on a phone. Software drawing gives about a frame a second: shrink the screen with `wm size`, wait longer between taps, and tap Wait when `dumpsys window windows` lists "Application Not Responding": that box covers the game, and the test's own taps would press "Close app". (`hide_error_dialogs` is worse: Android then closes the game without asking.)

**On a new emulator the first launch can close by itself.** Android changes its configuration just after the first start, the activity is made again, and Godot quits. Wait after boot, check `pidof`, and start it a second time.

**A session may not create or edit releases** (`gh api` answers 403). A workflow with `contents: write` does it, started by pushing a small file (`over-and-out/release/publish.txt`).

**Do not turn a light's shadow off to save time in Godot's Compatibility renderer.** Lights with shadows are drawn in a second pass and added differently, so the whole scene goes visibly darker without them. Shorten the shadow distance and shrink the shadow map instead. Do not change the shadow mode during play either: it rebuilds every shader, and on the emulator that froze the game long enough for Android to close it.

**Build a player like a studio does: one skeleton, a body, and separate items.** One-piece generated models fall apart when they move (gear fused to skin). Separate items on one rig can be fixed, recoloured and reused one at a time.

**A broken-looking wrist is usually the bat's fault.** Bending came from the bat's face pointing the wrong way while it was raised, not from the hands. Turn the face through the swing as a real one does, fix the grip (both Vs between the spine and the off edge), then solve elbow and hand together with a cost for bent wrists. Print the angles; do not judge by eye.

**Leg pads are rigid and belong to the shin.** Weighting the top of a pad to the thigh makes it wrap round the leg. Weight all of it to the calf.

**Skin showing through clothes:** leave out the faces that are well covered. Shrinking them is not enough where cloth folds.

**In Godot, give a shadow-only copy its material per surface.** `material_override` on shared skinned meshes gave "material is null" errors when a player was removed, then a crash. And rename nodes before `reparent`: a clash of names renames them silently, and code that looks for the old name then does nothing.

**Automatic LOD tears thin stripes.** Raise `lod_bias` on the clothes of the player closest to the camera.

- **Character movement (Over & Out):** posing a cricket shot by hand from key positions looked wrong however many keys were tuned. Tracking a side-on video clip and fitting the skeleton to every frame gave a believable drive on the first try. See `over-and-out/tools/capture/README.md`. Even out the chosen elbow and grip over time, or an almost straight arm snaps from one frame to the next.
