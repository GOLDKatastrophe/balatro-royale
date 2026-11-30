# Signing in to Steam

Balatro Royale needs one sign-in to Steam to download your copy of Balatro and to sync your
saves. There are two ways to do it.

## With a QR code (recommended)

Scan the code with the Steam app on another phone or tablet, then tap Approve. You never type
your password into Balatro Royale.

## With your password (when Steam is on this same device)

Steam's app can't scan a code shown on its own screen, and Steam has no other way to approve
a sign-in on the same device. If this is the only device you have the Steam app on, tap
**No second device? Use your password** under the QR code.

This is exactly what happens to your password:

- **It goes only to Steam.** The app asks Steam for the public key Steam uses for your account,
  encrypts your password with it, and sends it to Steam over the same encrypted connection the
  Steam desktop app uses. Only Steam can decrypt it. It isn't sent anywhere else.
- **It's never kept.** Nothing saves it: not the app, not a file, not a log. The field is
  cleared as soon as you tap Sign in, and the app drops it once Steam has it.
- **Your keyboard doesn't learn it.** The fields switch off keyboard suggestions and learning.
  Password managers can still fill them in.
- **It can't be captured from the screen.** The sign-in screens are hidden from screenshots,
  screen recordings and the recent-apps view.
- **Steam Guard still protects you.** After the password, Steam asks you to approve the
  sign-in in the Steam app, or to type a Steam Guard code (from the app, or emailed to you).
  Someone with only your password still can't get in.

## What the app keeps

Either way, Steam gives back a sign-in token, the same kind the Steam desktop app keeps so
you don't have to sign in every time. Balatro Royale encrypts it with a key held in Android's
keystore, which never leaves the device. It's used for two things only: downloading Balatro
and syncing its saves.

To remove it:

- **On the device:** Steam Cloud > **Sign out** in Balatro Royale, or uninstall the app.
- **From Steam:** the sign-in appears in your Steam account's authorized devices, named after
  your device with "(Balatro)" at the end. Removing it there signs the app out.

## Check for yourself

Balatro Royale is open source. The code that does all of this:

- [`SteamSession.kt`](../app/src/main/java/dev/balatroroyale/steam/SteamSession.kt):
  `qrLogin` and `passwordLogin`, the only places the app talks to Steam's sign-in service.
  Password encryption is done by [JavaSteam](https://github.com/Longi94/JavaSteam), the same
  open-source library many Steam tools use.
- [`TokenStore.kt`](../app/src/main/java/dev/balatroroyale/steam/TokenStore.kt): how the
  token is encrypted and stored.
- [`SetupActivity.kt`](../app/src/main/java/dev/balatroroyale/SetupActivity.kt):
  `showPasswordSignIn`, the sign-in screens.
