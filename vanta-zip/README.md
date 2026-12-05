# Vanta Zip

An archive extractor for Android phones, in the Vanta black-and-violet look. The goal is to be better than
ZArchiver, RAR and WinZip: no ads, nothing to configure, and it never overwrites or scatters files.

- **Archives tab**: every archive on the phone (Downloads, WhatsApp, Telegram...), newest first, found automatically.
- **Opens** ZIP, RAR (including RAR5), 7z, TAR, GZ, BZ2, XZ, ISO, CAB and more, password-protected and split
  archives (`.001`, `.part1.rar`). `.tar.gz` and friends open straight to their contents.
- **Look inside first**: browse folders, search the whole archive, open one file without extracting the rest.
- **Extract** everything, a selection, or one file. A whole archive always lands in a single folder (its own top
  folder, or a new one named after the archive). Existing files are never overwritten: the new one becomes `name (2)`.
- **Check for damage** without extracting.
- **Make ZIPs** from files and folders, with optional AES-256 password and four compression levels.
- **Open with / Share** from any other app.
- No `INTERNET` permission, so nothing can leave the phone.

## Build

Plain Java on the Android framework (no AndroidX in our code, no Kotlin, no layout files).
`.github/workflows/vanta-zip-android.yml` builds with Gradle 8.11.1 / AGP 8.10.1 and puts the APK on the
`vanta-zip-latest` release:
`https://github.com/forgeframehq/apps/releases/download/vanta-zip-latest/VantaZip.apk`

If a build fails, the compiler output is on the `vanta-zip-errors` release as `build-error.txt`.

Libraries: `7-Zip-JBinding-4Android` (the native 7-Zip engine, LGPL) for reading every format, `zip4j`
(Apache 2.0) for writing ZIPs.

## Code map

- `Archive.java`: one open archive: entry tree, extract, test. All 7-Zip callbacks live here.
- `Zipper.java`: ZIP creation.
- `MainActivity.java`: the four screens (Archives, Files, inside an archive, folder chooser) and every action.
- `Overlay.java`: bottom sheets (menu, confirm, prompt, progress, toast). No system dialogs.
- `Files.java`, `Ui.java`, `TypeIcon.java`, `FilesProvider.java`: helpers.

## Not done yet

- Jobs stop if Android kills the app in the background (no foreground service or notification yet).
- Creating 7z / TAR; adding to or deleting from an existing archive.
- SD card browsing in the Files tab (SD archives do show in the Archives tab).
- Play Store: "All files access" needs a declaration form, and the signing key must change from the debug key.
