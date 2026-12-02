# Artwork

Covers, banners, logos and icons for showing Balatro Royale in a frontend or launcher (Daijisho,
ES-DE, Beacon, Cocoon and the like) or in Steam as a non-Steam game. All of it is this project's
own art (its cards, crown, suits, chips and swirl), with no art from the game.

The easiest way to get them all at once: `balatro-royale-artwork.zip` on the
[latest release](https://github.com/GOLDKatastrophe/balatro-royale/releases/latest).

![All the artwork](preview.png)

## Styles

| Style | Look |
| --- | --- |
| `swirl` | red, blue and purple swirl, gold serif wordmark, the app icon's cards |
| `felt` | green table felt, a fan of card backs and poker chips, white wordmark on a red ROYALE badge |
| `arcade` | synthwave grid and sun, pixel spade, blocky neon wordmark |
| `noir` | near-black, minimal gold wordmark, R monogram in a gold ring |
| `suits` | cream card stock, the four suits, navy and red wordmark |
| `chips` | dark table, stacks of poker chips, gold serif wordmark; red chip icon |
| `ace` | deep red, a tilted ace of spades, condensed cream and gold wordmark |
| `neon` | brick wall, neon-tube suits, pink script and cyan ROYALE |
| `felt-crown` | the earlier felt: the app icon's crown card with chips |
| `arcade-crown` | the earlier arcade: a pixel crown over the sun |
| `noir-crown` | the earlier noir: the crown card, small gold crown over the R icon |

The preview shows them in this order, left to right and top to bottom.

## Sizes

The categories match SteamGridDB's, so each file goes where its name says.

| Files | Size | Background | Use |
| --- | --- | --- | --- |
| `grid-*.png` | 600×900 | solid | Grid, vertical: the cover in a library grid |
| `wide-*.png` | 920×430 | solid | Grid, horizontal: banners and "recent" rows |
| `square-*.png` | 1024×1024 | solid | Square: square tiles in launchers and frontends |
| `hero-*.png` | 1920×620 | solid | Hero: the wide banner on a game's page. No text, so a logo can sit on top (the subject stays clear of the bottom-left, where Steam puts the logo) |
| `logo-*.png` | varies, up to 1600 wide | transparent | Logo: the title, laid over a hero. Trimmed to the artwork |
| `icon-*.png` | 512×512 | transparent | Icon: library lists, shortcuts and the taskbar. Emblem only, so it reads at 16–32 px |

To change or re-render them, open `src/art.html?kind=<grid|wide|square|hero|logo|icon>&style=<swirl|felt|arcade|noir|suits|chips|ace|neon>`
in a browser (headless Chrome works) at the size above, with a transparent background for logos
and icons. Logos are drawn on a 1280×520 canvas: render them at 2.5× scale, then trim to the
visible artwork plus a small margin. The `-crown` styles were drawn by an earlier version of `src/art.html`
(commit 6b110491); check that out to re-render them.
