# Balatro Royale: licence and credits

## This project

Balatro Royale is free software: you can redistribute it and/or modify it under
the terms of the GNU General Public License as published by the Free Software
Foundation, either version 3 of the License, or (at your option) any later version.
It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR
PURPOSE. See [LICENSE](LICENSE) for the full text.

Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors.

**What the GPL covers:** the app's own code and art:

- `app/src/main/java/dev/balatroroyale/` (the launcher, Steam and cloud code, the game
  patch, the second-screen panel and the swirl shader)
- the launcher icon (`app/src/main/res/drawable/ic_launcher_*.xml`,
  `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`)
- `tools/build-lovely.sh` and `tools/grep`
- this file, `README.md` and `docs/` (except `docs/images/badge_obtainium.png`, below)

Everything else came from other projects and keeps its own licence (below). That
includes the build files, manifests and `love.png` icons under `app/`, which came from
love-android. Our changes to files from those projects are offered under that file's
original licence, so they can flow back upstream unchanged.

### Additional permission for LÖVE (GNU GPL version 3, section 7)

As an additional permission under section 7 of the GNU General Public License,
version 3, the copyright holders of Balatro Royale give the LÖVE project
(<https://love2d.org>) and its Android port love-android
(<https://github.com/love2d/love-android>) permission to use, modify and distribute
any part of Balatro Royale's code under the terms of the zlib licence, as part of
LÖVE, love-android or works based on them. Anyone who receives that code through
those projects may use it under the same terms.

If you modify Balatro Royale, you may extend this additional permission to your
version, but you are not obliged to do so. If you do not wish to, delete this
section from your version.

## Not affiliated with Balatro

Balatro is a game by LocalThunk, published by Playstack. "Balatro" is their
trademark. Balatro Royale is an unofficial fan project, not affiliated with or
endorsed by LocalThunk, Playstack or Valve. It contains no game code or art: you need
your own copy of Balatro, which the app downloads from your Steam account or reads
from a file you already have. Steam and Steam Cloud are trademarks of Valve Corporation.

## Built with

Bundled in the app (full licence texts in [`licenses/`](licenses), also shipped
inside the app under About > Licences and credits):

| Project | Use | Licence |
| --- | --- | --- |
| [LÖVE](https://love2d.org) 11.5, LÖVE Development Team | The game engine Balatro runs on | zlib |
| [love-android](https://github.com/love2d/love-android) 11.5a, Martin Felis, Miku AuahDark and contributors | The Android build of LÖVE this app is based on | zlib |
| Libraries bundled with LÖVE: ENet, FreeType, GLAD, glslang, lua-compat-5.3, lua-enet, LuaSocket, LZ4, mpg123, OpenAL Soft, Box2D, PhysicsFS, stb, utf8-cpp and others | Engine parts | See `licenses/LOVE-and-bundled-libraries.txt` |
| [SDL2](https://libsdl.org), Sam Lantinga and contributors | Windowing, input, audio | zlib |
| [Oboe](https://github.com/google/oboe), Google | Low-latency audio | Apache-2.0 |
| [libogg, libvorbis, libtheora](https://xiph.org), Xiph.Org Foundation | Audio and video decoding | BSD-3-Clause |
| [libmodplug](https://github.com/Konstanty/libmodplug) | Tracker music | Public domain |
| [mpg123](https://www.mpg123.de) | MP3 decoding | LGPL-2.1 |
| [OpenAL Soft](https://openal-soft.org), Chris Robinson and contributors | 3D audio | LGPL-2.1 |
| [LuaJIT](https://luajit.org), Mike Pall | Lua runtime | MIT |
| [Lovely](https://github.com/ethangreen-dev/lovely-injector), Ethan Green and contributors | Mod loader, built into LuaJIT (used only when mods are on) | MIT |
| [JavaSteam](https://github.com/Longi94/JavaSteam), Long Tran and contributors; a port of [SteamKit2](https://github.com/SteamRE/SteamKit) and [DepotDownloader](https://github.com/SteamRE/DepotDownloader) by SteamRE | Steam sign-in, game download, Steam Cloud | MIT |
| [Bouncy Castle](https://www.bouncycastle.org) | Cryptography for Steam's connection | MIT |
| [Protocol Buffers](https://protobuf.dev), Google | Steam's message format | BSD-3-Clause |
| [XZ for Java](https://tukaani.org/xz/java.html) | Decompressing game downloads | 0BSD |
| [zstd-jni](https://github.com/luben/zstd-jni), Luben Karavelov; [Zstandard](https://github.com/facebook/zstd), Meta | Decompressing game downloads | BSD-2-Clause / BSD-3-Clause |
| [OkHttp and Okio](https://square.github.io/okhttp/), Square | HTTP for downloads and Steam Cloud | Apache-2.0 |
| [Ktor](https://ktor.io), JetBrains | Networking used by JavaSteam | Apache-2.0 |
| [Kotlin, kotlinx.coroutines, kotlinx.serialization, kotlinx-io](https://kotlinlang.org), JetBrains | Language and libraries | Apache-2.0 |
| [AndroidX](https://developer.android.com/jetpack/androidx) (AppCompat, Activity, Lifecycle, WorkManager, MultiDex), Google | App framework, background sync | Apache-2.0 |
| [ZXing](https://github.com/zxing/zxing) | QR code for Steam sign-in | Apache-2.0 |
| [Apache Commons Lang](https://commons.apache.org/lang/), Guava ListenableFuture, JetBrains Annotations | Used by the libraries above | Apache-2.0 |
| [SLF4J](https://www.slf4j.org) | Logging used by the libraries above | MIT |

Lovely and LuaJIT are linked into one library, and the arm64 LuaJIT carries Lovely's
`luajit.patch` plus our change so that Lovely starts only when mods are turned on. The
OpenAL Soft and mpg123 libraries ship as separate shared libraries (`libopenal.so`,
`libmpg123.so`), as the LGPL expects; their sources are in `love/src/jni`.

## Mods (not bundled)

The app can load mods you add yourself. It ships none of them.

- [Steamodded](https://github.com/Steamodded/smods) (GPL-3.0), the mod framework most
  Balatro mods are built on. The launcher links to its releases.

## Other files

- `docs/images/badge_obtainium.png`: the "Get it on Obtainium" badge from
  [Obtainium](https://github.com/ImranR98/Obtainium) by Imran Remtulla (GPL-3.0), used as
  Obtainium's docs suggest.

## Thanks and inspiration

Ideas only, no code taken from these:

- [balatro-dualscreen](https://github.com/rosbean/balatro-dualscreen) by rosbean
  showed Balatro on the AYN Thor's two screens and inspired the second-screen panel.
- [Lovely Mobile Maker](https://github.com/WilsontheWolf/lovely-mobile-maker) showed
  that Lovely can run inside Balatro on Android.
- The Balatro modding community, whose work makes mods on Android worth having.
- [SteamGridDB](https://www.steamgriddb.com), where this project's own artwork is shared.
