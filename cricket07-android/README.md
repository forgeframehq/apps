# Cricket 07 on Android (personal use)

Porting code only. Builds an Android app from **your own** PC copy of Cricket 07, using
[cricket07-browser](https://github.com/Dhaiwat10/cricket07-browser) (MIT), on Linux without a Mac.

**This repository is public. Never commit or publish game files, the translated code or the APK.** They stay in
`work/`, which git ignores. There is no GitHub Actions build for the same reason.

- `build-apk.sh <Cricket07.exe>`: translates, compiles and packages. The executable must have no SafeDisc protection.
- `port.patch`: the changes to cricket07-browser for Linux and Android (Vulkan window, SDL sound, signed `char`).
- `java/`: the first screen (copies the game folder into the app), the game screen, and the touch controls.
- `phone-test/build.sh`: an APK with a small made-up program instead of the game, to check a phone.

Not tried on a real phone yet. If the game fails, its log is `Android/data/com.forgeframe.cricket07/files/log.txt`.
