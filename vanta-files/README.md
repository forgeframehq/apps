# Vanta Files

A file explorer for Fire TV and Android TV, built for the remote. It sits beside Vanta and uses the same black-and-violet look.

- **Browse** internal storage and USB drives. Copy, move, rename, delete, new folder, select several, sort, hidden files, picture and text viewers.
- **APK files**: every APK on the TV, with *Not installed / Update a → b / Installed / Older* status. Installs through an Android install session, which also works for updates and reports Android's real reason when an install fails (Fire TV's own installer only says "App not installed").
- **Apps**: open, app settings (to clear cache or data), uninstall, save a copy of the APK.
- **Send from phone**: a small web page on the TV's Wi-Fi address, protected by a 4-digit code. Upload files to Download and take files off the TV.
- **Clean up**: free space per drive, leftover APKs, largest files, empty folders, thumbnails.

## Build

Plain Java on the Android framework (no AndroidX, no Kotlin). `.github/workflows/vanta-files-android.yml` builds it with Gradle 8.9 / AGP 8.5.2 and puts the APK on the `vanta-files-latest` release:
`https://github.com/forgeframehq/apps/releases/download/vanta-files-latest/VantaFiles.apk`

If a build fails, the compiler output is on the `vanta-files-errors` release as `build-error.txt`.

`targetSdk` is 29 on purpose: Fire OS has no "All files access" screen, so the app uses `requestLegacyExternalStorage` with the normal storage permission.

Builds are signed with the public Android debug key from Expo's template (`expo-template-bare-minimum@52.0.79`, the same key Reps uses). The workflow fetches it from npm, so nothing secret is in the repo, and every build has the same signature so updates install over each other. Changing the key means the next build will not install over the old one.
