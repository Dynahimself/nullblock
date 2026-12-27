# NullBlock

Three native Kotlin and Jetpack Compose puzzles in one app for Android 8.0+ (`dev.dyna.nullblock`): a block puzzle, a match-3 and a word search, with five modes each. No ads, no rigged deals. Every run comes from a seed you can copy and replay.

**Block** drops pieces on an 8×8 board.

| Mode | Rules |
| --- | --- |
| Pure | The classic game |
| Daily | One shared seed a day |
| Flux | Special tiles, chain reactions and Surge abilities |
| Zen | No game over: a full board clears itself some breathing room |
| Blitz | 90 seconds, with time back for every line |

**Crystal** swaps six cuts of gem. Four in a row forge a Beam, an L or T a Nova, five a Prism, and any two specials swapped together set off one of six mega combos.

| Mode | Rules |
| --- | --- |
| Classic | 30 moves |
| Daily | One shared seed a day |
| Zen | Endless |
| Blitz | 75 seconds, with time back for chains |
| Arcane | 35 moves, plus Shatter and Transmute |

**Words** hides words in all eight directions. Swipe from either end; the selection snaps to the nearest line. Pick one of six categories or a mix.

| Mode | Rules |
| --- | --- |
| Classic | Ten words on a 10×10 grid |
| Daily | One shared seed a day |
| Zen | Endless waves, and a wrong swipe costs nothing |
| Blitz | 90 seconds on a 9×9 grid, with time back for every word |
| Cipher | Clues in place of the words, 2× runes, and Surge hints that point but never solve |

Only the game on screen runs its clock. The other two, a paused app and a still board use no frames at all.

## Telemetry

Every move stays in SQLite on your phone. The Telemetry tab covers all three games: score trends, heatmaps, decision time, piece, gem, combo and word mastery, and a post-mortem of each run with its seed ready to replay. The Word Compass compares how fast you read in each of the eight directions. Export the completed runs of any game, with your filters applied, as streaming JSON or CSV.

## Look and feel

Catppuccin Mocha is the default of ten themes: Sakura Cream, Latte, Matcha Garden and Ocean Breeze are bright, while AMOLED, Nord, High Contrast, Sunset Arcade and Starlight Berry are dark. The pieces have their own choices. Blocks come in eight textures, letters on four kinds of tile and boards in three surfaces. Gems come in six finishes, and each of the six takes any of sixteen shapes. Every colour, down to the facets of the gems, is a token in [`Palette.kt`](app/src/main/kotlin/dev/dyna/nullblock/ui/theme/Palette.kt), and a test keeps it that way. Each game has its own effects setting: Block FX runs Full, Reduced or Minimal, while Crystal FX and Word FX run Off, Subtle, Rich or Hyper. All sounds are synthesised on the device.

## Track releases in Obtainium

1. In Obtainium settings, add a GitHub personal access token with read access to this private repository. Keep the token out of the URL.
2. Choose **Add app**, paste this repository’s GitHub URL and select the [GitHub source](https://wiki.obtainium.imranr.dev/sources/#github).
3. Track releases tagged `vX.Y.Z`. Install the signed `NullBlock-vX.Y.Z.apk` asset, for example `NullBlock-v3.0.0.apk`.

## Build and verify

From the project on the Pi, run the laptop build over SSH. The script uses the laptop’s Android SDK and Gradle, keeps the signing key outside the checkout, and verifies the release signature.

```sh
./scripts/laptop-build.sh testDebugUnitTest --rerun assembleDebug assembleRelease -PcomposeCompilerReports=true
```

The signed APK returns to `app/build/outputs/apk/release/app-release.apk`. Use the same key and increase the version code for each update. Compiler reports, rendered screens and benchmark output are under `app/build/compose_compiler/`, `app/build/screenshots/` and `app/build/test-results/`.
