# Balatro Royale

Play **your Steam copy of Balatro** on Android, with your Steam Cloud saves. An unofficial,
open-source launcher built on [LÖVE](https://love2d.org).

> Not affiliated with LocalThunk, Playstack or Valve. Contains no game code or art: you need
> to own Balatro on Steam. Don't own it there? Get the official Android version instead.

## Features

- **Download from Steam.** Sign in with a QR code from the Steam app; no password typed in.
- **Steam Cloud saves** that carry runs to and from your PC or Steam Deck. [More](docs/cloud-saves.md)
- **Smooth on Android:** full refresh rate, controller support, 8× and 16× speeds, skip intro.
- **Second-screen panel** on the AYN Thor and other dual-screen devices. [More](docs/second-screen.md)
- **Optional mods** through Lovely and Steamodded. [More](docs/mods.md)

Needs Android 8.0 or newer. Mods need a 64-bit device.

## Install

Download the APK from [Releases](https://github.com/GOLDKatastrophe/balatro-royale/releases/latest)
and open it. The app checks for updates and installs them for you (About > Check for updates),
or follow releases with Obtainium:

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.balatroroyale%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FGOLDKatastrophe%2Fbalatro-royale%22%2C%22author%22%3A%22GOLDKatastrophe%22%2C%22name%22%3A%22Balatro%20Royale%22%7D"><img src="docs/images/badge_obtainium.png" alt="Get it on Obtainium" height="56"></a>

## FAQ

**Why not the official Android version?** If you only play on your phone, buy that one. This
is for people who already own Balatro on Steam and want those saves, mods, or a second screen.

**Is my Steam account safe?** You sign in by scanning a QR code with the Steam app, so the app
never sees your password. Its sign-in token stays encrypted on your device. Balatro has no
anti-cheat, and mods don't put your account at risk.

**Will it mess up my saves?** Back up `%AppData%\Balatro` on your PC before your first sync.
When both sides changed a save, the app keeps both copies, and Sync history shows every file
it moved. [More](docs/cloud-saves.md)

**Something's wrong.** See [known issues](docs/known-issues.md), or
[open an issue](https://github.com/GOLDKatastrophe/balatro-royale/issues).

## About this project

Balatro Royale was built with help from Claude, Anthropic's AI coding assistant. I designed,
tested and reviewed everything on real hardware. Building it yourself: [development notes](docs/development.md).

## Licence and credits

Free software under the [GNU GPL, version 3 or later](LICENSE), with an additional permission
for the LÖVE project to use the code under zlib. Built on LÖVE and love-android,
[Lovely](https://github.com/ethangreen-dev/lovely-injector) by Ethan Green, and
[JavaSteam](https://github.com/Longi94/JavaSteam) by Long Tran. Full credits and every licence
are in [NOTICE.md](NOTICE.md) and in the app under About.

And thanks to LocalThunk for Balatro. [Buy it on Steam](https://store.steampowered.com/app/2379780/Balatro/).
