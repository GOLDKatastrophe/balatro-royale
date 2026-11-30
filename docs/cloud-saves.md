# Steam Cloud and your saves

**Back up your PC saves (`%AppData%\Balatro`) before the first sync.** The app is careful:

- Balatro rewrites save files even when nothing in them changed (opening a profile is enough).
  The app compares what's inside the saves, so a rewrite never counts as a change and never
  wins over real progress from another device.
- When this device and the cloud have both changed a save, it keeps both. The older copy
  goes into the app's backups and the launcher tells you.
- Those copies are a few KB each. The app keeps the last 30 days of them, and always the
  newest 10, so they never pile up.
- Saves → **Back up saves to a file** makes a zip you can restore here or copy to a PC.
- Steam Cloud → **Sync history** lists every upload and download, file by file, with a short
  fingerprint of what this device and the cloud had.

## How syncing works

Profiles 1–3 (`meta`, `profile` and `save` files) are pulled from Steam Cloud before the game
starts and pushed in the background when you pause or quit. Offline, the game plays the saves
on the device and they're pushed next time. Game settings (`settings.jkr`) stay on each device and
aren't synced.

## Your Steam account

You sign in by scanning a QR code with the Steam app, or with your password if Steam is on the
same device ([how sign-in works](steam-sign-in.md)). Steam gives the app a sign-in token, which
is encrypted with a key held by Android's keystore and never leaves the device. **Sign out** in the Steam Cloud section removes
it. The app connects to Steam, and to GitHub to check for its own updates (you can turn that off
in About).
