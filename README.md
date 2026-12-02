# Balatro Royale

Play **your Steam copy of Balatro** on Android, with your Steam Cloud saves. An unofficial,
open-source launcher built on [LÖVE](https://love2d.org).

> Not affiliated with LocalThunk, Playstack or Valve. Contains no game code or art: you need
> to own Balatro on Steam. Don't own it yet? Buy it on Steam if you'd like it on PC or Steam Deck
> too, or get the official Android version if you only play on your phone.

<p>
  <img src="docs/images/launcher.png" alt="The launcher on an AYN Thor: Play, Steam Cloud sync and settings" height="260">
  <img src="docs/images/second-screen.png" alt="The second screen during a run: poker hands, the draw pile, jokers and vouchers" height="260">
</p>

<sub>The launcher on an AYN Thor, and its second screen during a run. The cards on the second
screen are made up: this project contains no text or art from the game.</sub>

## Features

- **Download from Steam.** Sign in with a QR code from the Steam app, or with your password
  when Steam is on the same device. [How sign-in works](docs/steam-sign-in.md)
- **Steam Cloud saves** that carry runs to and from your PC or Steam Deck. [More](docs/cloud-saves.md)
- **Smooth on Android:** full refresh rate, controller support, 8× and 16× speeds, skip intro,
  and the game's graphics and accessibility options in the app.
- **Second-screen panel** on the AYN Thor and other dual-screen devices. [More](docs/second-screen.md)
- **Optional mods** through Lovely and Steamodded. [More](docs/mods.md)

Needs Android 8.0 or newer. Mods need a 64-bit device.

## Install

Download the APK from [Releases](https://github.com/GOLDKatastrophe/balatro-royale/releases/latest)
and open it. The app checks for updates and installs them for you (About > Check for updates),
or follow releases with Obtainium:

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.balatroroyale%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2FGOLDKatastrophe%2Fbalatro-royale%22%2C%22author%22%3A%22GOLDKatastrophe%22%2C%22name%22%3A%22Balatro%20Royale%22%7D"><img src="docs/images/badge_obtainium.png" alt="Get it on Obtainium" height="56"></a>

**Using a frontend** like Daijisho or ES-DE? Covers, banners, logos and icons are in
[artwork](artwork/README.md), or as one zip on each release.

## FAQ

**Why not the official Android version?** If you only play on your phone, buy that one. This
is for people who own Balatro on Steam, or would like to, and want one copy and one set of saves
across PC, Steam Deck and Android, or mods, or a second screen.

**Is my Steam account safe?** Scan a QR code with the Steam app and the app never sees your
password. If Steam is on the same device, you can use your password instead: it's encrypted with
Steam's own key, sent only to Steam, and never saved, and Steam Guard still asks you to approve.
Either way, only Steam's sign-in token is kept, encrypted on your device.
[Exactly what happens](docs/steam-sign-in.md). Balatro has no anti-cheat, and mods don't put
your account at risk.

**Will it mess up my saves?** Back up `%AppData%\Balatro` on your PC before your first sync.
When both sides changed a save, the app keeps both copies, and Sync history shows every file
it moved. [More](docs/cloud-saves.md)

**Does it need a dual-screen device?** No. On an ordinary phone or handheld the game runs full
screen. The second-screen panel appears only when there's a second display: the AYN Thor's lower
screen, another dual-screen device, or a monitor connected to your phone. It's only been tested
on the Thor so far, so reports from other devices are very welcome. [More](docs/second-screen.md)

**What about mods?** Optional and off by default, on 64-bit devices. The Lovely mod loader is built
in; you add Steamodded and other mods yourself from their zips, since none are bundled. Start a new run after
turning mods on: a run started without Steamodded can crash when continued with it.
[More](docs/mods.md)

**Half the screen is black.** Some phones (Pixel 6 and later, some MediaTek devices) can't draw
Balatro's CRT effect and show a black oval instead. Turn on Simple screen
shader in the app (Graphics section).

**iPhone? Play Store?** Android only (8.0 or newer), and only from
[GitHub releases](https://github.com/GOLDKatastrophe/balatro-royale/releases/latest). It
updates itself from inside the app, or you can follow it with Obtainium.

**Something's wrong.** See [known issues](docs/known-issues.md), or
[report a bug](https://github.com/GOLDKatastrophe/balatro-royale/issues/new/choose). Never post
your password, a Steam Guard code or save files in an issue.

## Contributing

Contributions are very welcome: bug reports, testing on devices we don't have, fixes, features
and docs. See [CONTRIBUTING.md](CONTRIBUTING.md) for how to get started.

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
