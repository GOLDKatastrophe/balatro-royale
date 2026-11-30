# Emulator testing

The second-screen panel can be tested without an AYN Thor, on an emulator set
up like one: Android 13, a 1080x1920 main screen and a 1240x1080 second screen,
both at 369 dpi, with gesture navigation.

## The emulator

Create it once (Android SDK command-line tools, arm64 Mac):

```sh
sdkmanager "system-images;android-33;google_apis;arm64-v8a"
avdmanager create avd -n ayn_thor -k "system-images;android-33;google_apis;arm64-v8a" -d pixel_4
```

Then, with the emulator stopped, set these in `~/.android/avd/ayn_thor.avd/config.ini`:

```ini
hw.lcd.width = 1080
hw.lcd.height = 1920
hw.lcd.density = 369
hw.initialOrientation = landscape
hw.display1.width = 1240
hw.display1.height = 1080
hw.display1.density = 369
hw.display1.flag = 1227
hw.keyboard = yes
```

`hw.display1.flag = 1227` is a public presentation display with touch and no
system decorations. The emulator's default (1739) adds a navigation bar the
Thor's second screen doesn't have.

Start it headless:

```sh
emulator -avd ayn_thor -no-window -no-audio -port 5556
```

## The test stub

No game files are in this repo. `stub/` is a tiny LÖVE program that stands in
for `Balatro.love`. The launcher patches it like the real game, the panel opens
on the second screen as usual, and the stub sends the panel whatever snapshot
is in `snapshots/`. The cards and vouchers in those snapshots are made up, because this repo
holds no text or art from the game. `readme.json` is the one behind the screenshot in the
README.

```sh
./gradlew :app:assembleNormalNoRecordDebug   # run-as needs the debug build
tools/emulator/emu.sh setup                  # or: setup path/to/your/Balatro.love
tools/emulator/emu.sh prefs 0 0              # Normal text, Full poker hands
tools/emulator/emu.sh play
tools/emulator/emu.sh snap late
tools/emulator/emu.sh panel /tmp/panel.png
```

With your own `Balatro.love` (from your copy of the game) the game runs as on
a device and the panel shows the live run; `snap` does nothing then.
