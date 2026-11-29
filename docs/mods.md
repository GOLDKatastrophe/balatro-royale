# Mods

Mods are off by default and need a 64-bit (arm64) device. Turn them on in the launcher's **Mods** section, add Steamodded's release zip
and any other mods with **Add a mod from a zip**, and remove them from the same list. Mods live
in the same folder layout as `%AppData%\Balatro\Mods` on a PC. The app ships no mods; they're
separate projects you add yourself.

Balatro has no anti-cheat, so mods carry no risk to your Steam account. The question is what
happens to your saves: Steamodded writes its own data into the open profile as soon as the game
starts, and a run started with mods may not continue on a device without them. So when you turn
mods on while signed in, the app asks what Steam Cloud should do, and explains the risks of each:

- **Pause sync** (recommended): nothing goes to or from the cloud while mods are on.
- **Don't sync profile 3**: profiles 1 and 2 keep syncing; use profile 3 for modded play.
- **Keep syncing everything**: modded saves reach your other devices too.

Turning mods on keeps a copy of your saves from before. Turning them off lets you keep your
current saves or go back to that copy. Start a new run after turning mods on: a run started
without Steamodded can crash when continued with it.

## Where things are

Mods go in the app's `save/Balatro/Mods` folder, the same layout as `%AppData%\Balatro\Mods`
on a PC, so a mod folder from a PC works as it is. Mod folders aren't synced to Steam Cloud or
included in save backups.

## Credits

Mods load through [Lovely](https://github.com/ethangreen-dev/lovely-injector) (MIT), built into
the app's LuaJIT and started only when mods are on. Most mods need
[Steamodded](https://github.com/Steamodded/smods) (GPL-3.0), which you download yourself. The
launcher's **Get Steamodded** opens its releases page.

