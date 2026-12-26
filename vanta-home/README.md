# Vanta Home

A minimalist Android launcher, made for a Lenovo Tab M10 Plus (3rd Gen, 3 GB of memory). A clock, a few app names, and a searchable list of every app. Words only, no icons, no internet permission, no libraries.

- Swipe up (or tap Apps) for the list; swipe down, back or home closes it.
- Hold a name: put on or take off the home screen, move, hide, app info, uninstall.
- Hold an empty part of the home screen for the options.
- `HomeActivity.build()` lays the screen out again when the tablet turns: clock beside the names sideways, above them upright.

`tests/check-compile.sh` compile-checks the Java in a session. The workflow builds the APK, uses it on an emulator at the tablet's screen size (`DeviceTest.java`), puts screenshots on the `vanta-home-device` release, and publishes `releases/download/vanta-home-latest/VantaHome.apk` only if that passes.
