# Vanta Files

A file explorer for Fire TV and Android TV, built for the remote. It sits beside Vanta and uses the same black-and-violet look.

- **Browse** internal storage and USB drives. Copy, move, rename, delete, new folder, select several, sort, hidden files, picture and text viewers.
- **APK files**: every APK on the TV, with *Not installed / Update a → b / Installed / Older* status. Installs through an Android install session, which also works for updates and reports Android's real reason when an install fails (Fire TV's own installer only says "App not installed").
- **Apps**: open, app settings (to clear cache or data), uninstall, save a copy of the APK.
- **Send from phone**: while Vanta Files is open it runs a small server on the Wi-Fi, protected by a fixed 4-digit code, and announces itself as `_vantafiles._tcp`. Phones use either the web page at the TV's address or the **Vanta Send** phone app (`phone/`), which finds the TV, remembers the code, and appears in the Share menu. Received APKs get an install prompt on any screen.
- **Clean up**: free space per drive, leftover APKs, largest files, empty folders, thumbnails.

## Build

Plain Java on the Android framework (no AndroidX, no Kotlin). `.github/workflows/vanta-files-android.yml` builds it with Gradle 8.9 / AGP 8.5.2 and puts both APKs on the `vanta-files-latest` release:
`https://github.com/forgeframehq/apps/releases/download/vanta-files-latest/VantaFiles.apk` (TV)
`https://github.com/forgeframehq/apps/releases/download/vanta-files-latest/VantaSend.apk` (phone)

Pop-ups are drawn by the app (`Overlay.java`), not `AlertDialog`: Fire OS paints system dialogs in its own grey and cyan.

If a build fails, the compiler output is on the `vanta-files-errors` release as `build-error.txt`.

`targetSdk` is 29 on purpose: Fire OS has no "All files access" screen, so the app uses `requestLegacyExternalStorage` with the normal storage permission.

Builds are signed with the public Android debug key from Expo's template (`expo-template-bare-minimum@52.0.79`, the same key Reps uses). The workflow fetches it from npm, so nothing secret is in the repo, and every build has the same signature so updates install over each other. Changing the key means the next build will not install over the old one.
