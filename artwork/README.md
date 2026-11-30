# Artwork

Covers, banners, logos and icons for showing Balatro Royale in a frontend or launcher (Daijisho,
ES-DE, Beacon, Cocoon and the like) or in Steam as a non-Steam game. All of it is this project's
own art (its cards, crown and swirl), with no art from the game. The same images are on
[SteamGridDB](https://www.steamgriddb.com).

The easiest way to get them all at once: `balatro-royale-artwork.zip` on the
[latest release](https://github.com/GOLDKatastrophe/balatro-royale/releases/latest).

![All the artwork](preview.png)

## Styles

| Style | Look |
| --- | --- |
| `swirl` | red, blue and purple swirl, gold serif wordmark, the app icon's cards |
| `felt` | green table felt, poker chips, white wordmark on a red ROYALE badge |
| `arcade` | synthwave grid and sun, pixel crown, blocky neon wordmark |
| `noir` | near-black, minimal gold wordmark, R monogram icon |

## Sizes

| Files | Size | Use |
| --- | --- | --- |
| `grid-*.png` | 600×900 | Covers (vertical) |
| `wide-*.png` | 920×430 | Banners (horizontal) |
| `hero-*.png` | 1920×620 | Backgrounds, no text so a logo can sit on top |
| `logo-*.png` | 1280×520 | Logos, transparent |
| `icon-*.png` | 512×512 | Icons |

To change or re-render them, open `src/art.html?kind=<grid|wide|hero|logo|icon>&style=<swirl|felt|arcade|noir>`
in a browser (headless Chrome works) at the size above, with a transparent background for logos.
