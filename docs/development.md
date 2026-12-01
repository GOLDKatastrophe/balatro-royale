# Development

The app's own code is in `app/src/main/java/dev/balatroroyale`. Upstream love-android code is left alone apart from two
fields in `GameActivity` made `protected`, and the arm64 LuaJIT, which carries Lovely's loader
patch so that it starts only when mods are on.

## Layout

| Path | What |
| --- | --- |
| `app/src/main/java/dev/balatroroyale/SetupActivity.kt` | Launcher (main process): Play, Steam Cloud, game and save tools, settings |
| `app/src/main/java/dev/balatroroyale/BalatroActivity.java` | `GameActivity` subclass in the `:game` process; asks for cloud pushes, returns to the launcher on quit |
| `app/src/main/java/dev/balatroroyale/GamePatch.kt` | The Lua patch added to the local game copy |
| `app/src/main/java/dev/balatroroyale/Bridge.kt` | App → game messages (UDP on loopback; LÖVE ships LuaSocket) |
| `app/src/main/java/dev/balatroroyale/CompanionPanel.kt` | Second-screen panel (AYN Thor's lower display): run info and tools |
| `app/src/main/java/dev/balatroroyale/GameInstaller.kt` | `.exe` / `.app` zip / `.love` → `Balatro.love` |
| `app/src/main/java/dev/balatroroyale/steam/` | JavaSteam session, QR and password login, token store, depot download, cloud sync (`SaveContent.kt` compares saves by contents; tests in `app/src/test`) |
| `app/src/main/java/dev/balatroroyale/CloudPushWorker.kt` | WorkManager push that survives the process dying |
| `app/src/main/java/dev/balatroroyale/Mods.kt` | Mod install and removal, cloud choices with mods on, the copy of saves from before mods |
| `app/src/main/java/dev/balatroroyale/Housekeeping.kt` | Clears the downloaded update, old backup copies and Lovely logs when the launcher opens |
| `app/src/main/java/dev/balatroroyale/Updater.kt` | Update check, download and install from GitHub releases |
| `app/src/main/java/dev/balatroroyale/Legal.kt` | Credits screen text (from `NOTICE.md`, copied into the APK at build time) |
| `love/src/jni/lovely/` | Prebuilt Lovely (`liblovely.a`, arm64), rebuilt by `tools/build-lovely.sh` |

## Build

Needs JDK 17, Android SDK 34, and NDK 25.2.9519653.

```bash
git submodule update --init --recursive
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export PATH="$PWD/tools:$JAVA_HOME/bin:$PATH"   # tools/grep: love-android's scripts need `grep -P`
./gradlew :app:assembleNormalNoRecordRelease
```

### Signing

Every build must be signed with the same key, or Android refuses to update the
app and an uninstall deletes the game and saves. The key is kept out of the repo:

- Locally: add `signing.properties=/path/to/keystore.properties` to `local.properties`
  (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).
- CI: repo secrets `SIGNING_KEYSTORE_B64` (base64 of the .jks) and `SIGNING_PASSWORD`.
  Without them CI falls back to a throwaway debug key.

### Processes

The game runs in its own `:game` process: LÖVE can start only once per process,
so that process ends when the game quits, and the launcher (main process) comes
back. Cloud pushes always run in the main process (`SyncReceiver` → WorkManager).

### Game patch

When installing, the app adds `balatro_royale_patch.lua` to the local copy of the game
(`main.lua` requires it). On Android it turns `love.window.updateMode` into a
no-op apart from vsync. Otherwise Balatro's video settings rebuild the GL context,
which freezes the game, and "Windowed" shrinks the frame and leaves an unpainted strip.
It also guards `engine/controller.lua` against a controller press that arrives before
the game's first frame (crash: `bad argument #1 to 'ipairs'`), and skips the tutorial
when the profile (e.g. pulled from Steam Cloud) has already played rounds; the tutorial
flag lives in the per-device `settings.jkr`, which isn't synced. Launcher settings reach it
through `save/Balatro/royale_config.lua`: skip the intro, B opens the pause menu, sync
notes in game. It also adds 8× and 16× game speeds.

### Second screen

On devices with a second display (the AYN Thor's lower screen), the game process
shows a `Presentation` there that never takes focus, so the controller stays on the
game. Twice a second the patch sends a JSON snapshot over UDP to the port the panel
writes to `save/Balatro/royale_companion_port` (and resends it unchanged every 3 s):
poker hand levels, the draw pile (`card|enhancement|seal|edition` per card, e.g.
`S14|glass|Red|foil`, `X` for a stone card), jokers and consumables with their descriptions
(the same numbers and colours as the in-game tooltips) and vouchers (`key|name`). The panel's corner
menu sends `speed|N` and `quit` back through `Bridge` (the game still accepts `pause`);
its Sync now asks for a cloud push. Use `127.0.0.1` explicitly: Android's `InetAddress.getLoopbackAddress()` is `::1`,
which the game's IPv4 socket never sees.

The panel only exists on a second display: the Thor's lower screen, another dual-screen
device, or a monitor connected to a phone. On an ordinary phone the game simply runs
full screen without it, and the Second screen settings are hidden. The game always plays
in landscape, either way up (`userLandscape`, so the system rotation lock is respected);
portrait is never used, even when the engine asks for it.

The launcher and the panel share a theme (Settings: Midnight, Felt, Red deck, Blue deck,
Purple, OLED black) drawn over our own slowly turning swirl, an AGSL shader written for this
app (Android 13+; older versions get a still gradient). The panel redraws it only 8 times a
second and stops it while dimmed.

Its look is set in the launcher's Second screen section (read when the game starts): hiding the
poker hands or card descriptions, dimming after a minute with no change in the game (a tap or a
change wakes it; background sync notes don't), and a CRT overlay of scanlines and a vignette
that follows the game's CRT slider. Accessibility adds Large and Extra large text, which hide the
draw pile (Extra large also forces Compact hands). Each column's text then grows or shrinks in
0.05 steps until it fits (`CompanionPanel.fit`); once a column is at its smallest, the draw
pile shrinks on its own, down to 70%.

To test the panel without a Thor, see [tools/emulator](../tools/emulator/README.md): an
emulator set up like one, and a stub game that feeds the panel test snapshots.

### Mods

Lovely is built as a static library and linked into the arm64 LuaJIT
(`love/src/jni/LuaJIT-2.1/Android.mk`). `lovely_init` runs only when the game process sets
`LOVELY_MOD_DIR`, which `BalatroActivity` does when mods are on; with mods off, the patched
LuaJIT behaves like the stock one. Rebuild both with `tools/build-lovely.sh` (needs rustup and
the NDK). Mod folders aren't synced or included in save backups. With mods on, `Mods.syncedSlots`
decides which profile slots `CloudSaves` may pull or push, and `files/before_mods` holds the copy
of profiles 1–3. The sync record is `files/cloud_log.txt` (newest 400 lines).


## Updates

`Updater.kt` asks the GitHub API for the latest release (`/releases/latest`, so drafts and
pre-releases are skipped) at most once a day while "Check for updates automatically" is on, or
when the player presses Check for updates. It takes the first `.apk` asset, downloads it into the
cache, checks that it is this app's package, and hands it to Android's `PackageInstaller`, which
asks the player to confirm. Android only accepts an update signed with the same key. Debug builds
can point the check at a test server by writing its URL to `files/update_api_url.txt`.

## Releases

1. Bump `app.version_name` in `gradle.properties` and add 1 to `app.version_code` (Android only
   installs an update whose code is higher).
2. Build and sign with the project key: `./gradlew :app:assembleNormalNoRecordRelease`.
3. Tag with a plain tag, `git tag vX.Y.Z` (not `-a`: an annotated tag records the computer's
   name and address), and publish a GitHub release with one APK named `balatro-royale-X.Y.Z.apk`
   and the changes in the release notes (the app shows them before updating). Keep the notes
   short: what changed, then one line pointing newcomers to the README. One APK per
   release keeps Obtainium's automatic updates working. Also attach `balatro-royale-artwork.zip`
   (the images in `artwork/` plus its README and preview); the updater only looks at `.apk` files.
