# Dev setup (Linux)

## Android
1. JDK 17: `sudo apt install openjdk-17-jdk`  (this PC only has a JRE, no `javac`)
2. Android Studio: https://developer.android.com/studio  (bundles the SDK, Gradle and `adb`)
3. On each test phone: Settings → About phone → tap *Build number* 7 times → Developer options → enable *USB debugging*.
4. `adb devices` should list the phone. The emulator can't do Bluetooth, so use real phones (3 for mesh tests).
5. If `adb` can't see the phone, add a udev rule or run `sudo apt install android-sdk-platform-tools-common`.

## iOS (no Mac)
See `docs/sideload.md` (written in M0b).

## Git identity
Commits inside `~/Vox` use the personal identity (see `~/.gitconfig-personal`). Check with `git config user.email`.
