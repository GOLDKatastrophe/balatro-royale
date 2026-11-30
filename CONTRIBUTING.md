# Contributing

Thanks for wanting to help. Every kind of contribution is welcome, big or small:

- **Bug reports.** Something broke, looks wrong or is confusing.
- **Testing on other devices.** Other phones, handhelds, dual-screen devices or Android
  versions. Even "it works on my device" is useful to hear.
- **Fixes and features.** Code, big or small.
- **Docs.** Clearer wording, missing steps, typos.

If you're not sure whether something fits, open an issue and ask. There are no wrong questions.

## Reporting a bug

[Open an issue](https://github.com/GOLDKatastrophe/balatro-royale/issues) with:

- your device and Android version,
- the Balatro Royale version (About in the launcher),
- what you did, what you expected, and what happened instead.

For a sync problem, also say what Sync history shows for it. Check
[known issues](docs/known-issues.md) first, in case it's already there.

**Security problems**, especially anything to do with Steam sign-in, please report privately
through [Report a vulnerability](https://github.com/GOLDKatastrophe/balatro-royale/security/advisories/new)
rather than in a public issue.

## Making a change

1. For anything bigger than a small fix, open an issue first so we can agree on the approach.
2. Build it: [development notes](docs/development.md) has the setup, the layout of the code,
   and how each part works.
3. Test it on a device, or for the second screen on the emulator set up like an AYN Thor in
   [tools/emulator](tools/emulator/README.md).
4. Open a pull request. Say what it changes, why, and how you tested it, with a screenshot for
   anything you can see.

Keep text in the app short and plain, like the rest of it.

Everyone taking part is asked to follow the [code of conduct](CODE_OF_CONDUCT.md).

## Ground rules

- **Nothing from the game goes in the repo**: no game files, code, art, or text such as joker
  names and descriptions. Use made-up examples instead, like the test snapshots and screenshots.
  Players need their own copy of Balatro.
- **No mods bundled.** The app can run mods the player installs, but it doesn't ship them.
- **Steam sign-in stays safe.** Never log, store or send a password, code or token anywhere but
  Steam. [How sign-in works](docs/steam-sign-in.md) describes what players are promised.
- **Licence.** Balatro Royale is under the GNU GPL, version 3 or later, with an additional
  permission for the LÖVE project ([NOTICE.md](NOTICE.md)). By contributing, you agree that your
  contribution is under those same terms.
