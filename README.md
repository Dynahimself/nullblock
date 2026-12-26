# NullBlock

Two native Kotlin and Jetpack Compose puzzles in one app for Android 8.0+ (`dev.dyna.nullblock`): a block puzzle and a match-3. No ads, no rigged deals. Every run comes from a seed you can copy and replay.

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

Only the game on screen runs its clock. The other one, a paused app and a still board use no frames at all.

## Telemetry

Every move stays in SQLite on your phone. The Telemetry tab covers both games: score trends, heatmaps, decision time, piece, gem and combo mastery, and a post-mortem of each run with its seed ready to replay. Export completed runs of either game as streaming JSON or CSV.

## Look and feel

Catppuccin Mocha is the default, with AMOLED, Nord and High Contrast beside it. Every colour, down to the facets of the gems, lives in [`Palette.kt`](app/src/main/kotlin/dev/dyna/nullblock/ui/theme/Palette.kt), and a test keeps it that way. Crystal FX has four levels: Off, Subtle, Rich and Hyper. All sounds are synthesised on the device.

## Track releases in Obtainium

1. In Obtainium settings, add a GitHub personal access token with read access to this private repository. Keep the token out of the URL.
2. Choose **Add app**, paste this repository’s GitHub URL and select the [GitHub source](https://wiki.obtainium.imranr.dev/sources/#github).
3. Track releases tagged `vX.Y.Z`. Install the signed `NullBlock-vX.Y.Z.apk` asset, for example `NullBlock-v2.0.0.apk`.

## Build and verify

From the project on the Pi, run the laptop build over SSH. The script uses the laptop’s Android SDK and Gradle, keeps the signing key outside the checkout, and verifies the release signature.

```sh
./scripts/laptop-build.sh testDebugUnitTest --rerun assembleDebug assembleRelease -PcomposeCompilerReports=true
```

The signed APK returns to `app/build/outputs/apk/release/app-release.apk`. Use the same key and increase the version code for each update. Compiler reports, rendered screens and benchmark output are under `app/build/compose_compiler/`, `app/build/screenshots/` and `app/build/test-results/`.
