# Luftspiel logo

State: final artwork, chosen on 2026-12-23. The setting "App icon" switches between the versions: one `activity-alias` for each, see `AppIcon.kt`.

The mark is a screen that is open at the bottom, with a play shape that comes up into it. The second mark is a screen with a sun in the corner.

## Versions

| Version | Icon | TV banner | Sources here |
|---|---|---|---|
| Play (default) | `ic_launcher` | `banner` | `icon-play.svg`, `banner-play.svg` |
| Sun | `ic_launcher_sun` | `banner_sun` | `icon-sun.svg`, `banner-sun.svg` |
| Minimal: no name in the banner | `ic_launcher` | `banner_minimal` | `banner-minimal.svg` |
| Light: black on white | `ic_launcher_light` | `banner_light` | `icon-light.svg`, `banner-light.svg` |
| Light minimal: no name in the banner | `ic_launcher_light` | `banner_light_minimal` | `banner-light-minimal.svg` |
| Dark: white on black | `ic_launcher_dark` | `banner_dark` | `icon-dark.svg`, `banner-dark.svg` |
| Dark minimal: no name in the banner | `ic_launcher_dark` | `banner_dark_minimal` | `banner-dark-minimal.svg` |

`feature-graphic.svg` is the source of the store picture `featureGraphic.png`. `icon.png` comes from `icon-play.svg` (the visible 72 of 108 units), and `tvBanner.png` from `banner-play.svg`.

## Colours

| Name | Hex | Use |
|---|---|---|
| Deep teal | `#17393B` | field |
| Off-white | `#E9F4F2` | screen |
| Yellow | `#F5C24B` | play shape, sun |
| White | `#FFFFFF` | the name in the banner |

The light and dark versions use only `#000000` and `#FFFFFF`.

## Drawing rules

- The icon canvas is 108 units. The mark stays inside the centred circle with a diameter of 66 units.
- Play mark: line 8, screen 56 wide, play shape 41 wide and 25 high.
- Flat colours only. Some Fire OS and old Android versions do not draw gradients in launcher icons.
- Change the SVG and the Android drawable together. They hold the same path data.

## Font and licence

- The name is set in Figtree Bold, copyright 2022 The Figtree Project Authors (<https://github.com/erikdkennedy/figtree>), SIL Open Font License 1.1. The files hold outlines of the letters, not the font.
- The marks are original drawings for this project. They have the licence of this repository.
