# NullBlock: agent guide

Native Kotlin and Jetpack Compose puzzle app (`dev.dyna.nullblock`, minSdk 26) with three games: Block, Crystal (match-3) and Words (word search). Offline, no ads. Modes and rules are in [README.md](README.md).

**Only the coordinator edits this file.** Workers and auditors: end your handoff with an `AGENTS.md updates` list, or `none`.

## File map

Main code is under `app/src/main/kotlin/dev/dyna/nullblock/`, tests mirror it under `app/src/test/`.

| Path | What is there |
| --- | --- |
| `engine/`, `flux/` | Block rules, Fairness.kt (NB random), WeightedDealing.kt (NW weighted and TrayLookahead), Flux tiles and abilities |
| `crystal/` | Match-3 rules, resolver, move analyzer, snapshot codec |
| `words/` | Word search rules, dictionary (`WordBank.kt`), grid weaver |
| `telemetry/` | Record types and mode filters |
| `data/` | SQLite (`NullBlockDatabase.kt`), writers, repositories, queries, export, settings |
| `audio/` | `GameFeedback.kt` is the one seam to sound and haptics. `Synth.kt` generates every clip. On Waydroid and x86, `PcmPlayer.kt` uses static AudioTracks to avoid native MediaCodec crashes. `SessionGain.kt` adjusts only a private Waydroid audio session |
| `ui/NullBlockRoot.kt`, `NullBlockApp.kt` | Navigation, and the app-wide singletons |
| `Host.kt`, `ui/Stage.kt` | Runtime detection and adaptive layout. Wide windows use a side rail and full-height board. Check `ui/LandscapeTest.kt` for input, resize, long-play and label tests |
| `ui/LiveSession.kt` | Shared clock and run lifecycle behind all three `*Session.kt` files |
| `ui/game/`, `ui/crystal/`, `ui/words/` | One folder per game: screen, canvas, FX, session, sheets. `ui/game/Juice.kt` holds HUD & Block juice timing; `ui/crystal/IdleHint.kt` is the one-shot 0-Hz idle hint shared by Crystal & Words (skipped in CIPHER). Gem outlines/pixels are in `GemShapes.kt`, facets in `GemFacets.kt`, finishes in `CrystalArt.kt`; letter tiles in `LetterTiles.kt` |
| `ui/game/TileToss.kt`, `Sway.kt` | Block tile flights, drag lean and footprint pulse |
| `ui/settings/Motion.kt`, `SettingsPreviews.kt` | All games presets derived from four saved settings, one-shot Reel and Demo |
| `ui/components/BoardFloor.kt` | Shared board floor surfaces (`RECESSED`, `CHECKER`, `SOFT_GLOW`) |
| `ui/stats/` | Telemetry Lab |
| `ui/theme/Palette.kt` | The only place that names a raw colour |
| `docs/screenshots/` | README examples from UI tests. Use synthetic runs from `app/build/screenshots/` only |
| `scripts/laptop-build.sh` | Build and test entry point |
| `flake.nix`, `nix/` | Waydroid desktop launcher |

Tests to copy from: `ui/Harness.kt`, `ui/CrystalHarness.kt` and `ui/WordHarness.kt` drive the UI (`DrawMeter` in `CrystalPlayfieldTest.kt` measures draw allocs). `crystal/Reference.kt` and `words/WordReference.kt` are independent rule oracles. Traps: time FX screenshots by `fx.clockMs` (not elapsed wall time); set light themes before opening the test phone so status-bar insets stay intact; test results-card visibility by pixels since it composes immediately and fades in.

The UI test harness supports window width, `resize()`, mouse input, scale and `cut()` for clipped labels. Pause the sound looper before testing queued events in Robolectric.

See [Block dealing](docs/block-dealing.md) for DealingComparisonTest results (app/build/screenshots/dealing_comparison.txt). Never regenerate the 4.0.1 fixture app/src/test/resources/block-ruleset-1.txt. Compare decoded snapshots since Robolectric and JVM JSON key order differs. Use Phone.type() for text input.

ArcadeTest.film() captures arcade_*.png on the FX clock. Allow 48 ms before input on a new run and 1.05 s for Arcade results to settle. Translucent graphics layers can crop overflow in software. Check settings labels with cut() at 1.3x and 320 dp.

## Build and test

Builds run on the `laptop` SSH host, never locally. The script syncs the tree, runs Gradle and brings back reports, screenshots and APKs.

```bash
scripts/laptop-build.sh                                                    # all tests, debug and release APK
scripts/laptop-build.sh compileDebugKotlin                                 # fastest compile check
scripts/laptop-build.sh testDebugUnitTest --tests '*WordEngineTest*'       # one class
scripts/laptop-build.sh -PcomposeCompilerReports=true testDebugUnitTest --rerun assembleDebug assembleRelease   # before handoff
```

- Work with single test classes and run the full command once at the end. A full run takes about 3.5 minutes.
- One build runs at a time. The script waits for its lock, including across worktrees, so a quiet start is not a hang.
- Test results: `app/build/test-results/`. Rendered screens: `app/build/screenshots/` (`settings.png` is written by `ScreensTest`, not `NativeScreenshotTest`; `Phone.height` in `ui/Harness.kt` captures a full scrolling page). Look at them after any UI change.
- Pipe long output to a file and read only the failures.

## Hard rules

- On Waydroid bypass SoundPool and MediaCodec. Attach LoudnessEnhancer only to a positive private session ID. Session 0 targets the entire mix.
- Keep `nosensor` and the activity configuration handling in the manifest. Run landscape resize tests after any change to them.
- **Zero idle work.** A still board, a covered board and a paused app draw no frames. No infinite transitions. Only the game on screen runs its clock.
- Arcade motion defaults off. Block Reduced caps juice at Lively and Minimal at Calm. Only animate entrances and endings on screen. Crystal entrance must settle within 560 ms, and Blitz skips it.
- **Zero steady-state allocation** in the engines, and none from drawing. Ranges, iterators and lambdas in hot paths count.
- Every composable stays skippable.
- **Colours come from `Palette.kt`** only. Text in a palette hue must use `p.legible(hue, ground)` with the real background (`PaletteTest` enforces it). Settings use discrete selectors, never sliders.
- **Enum names are saved data** (settings, snapshots, SQLite). Never rename or remove one. Add new persisted enums to `app/proguard-rules.pro`.
- **Database changes** need a higher `VERSION`, a migration from every older version, and a migration test. Upgrades never lose telemetry.
- Seeds replay exactly. Changing how a seed deals pieces, gems or words breaks shared seeds and dailies.
- Daily and RunInfo default to RANDOM. The app selects dealing from settings or seed. Changes to weights, roomShare, dealAttempts or draw order require a new ruleset and prefix. Keep TrayLookahead.place aligned with Flux clears and run DealingTest.
- K&R braces. No network access and no analytics.

## Known unstable tests

Each has been fixed once. If one fails again, check these causes first.

| Test | Cause |
| --- | --- |
| `BenchmarkTest.allocatedBytesInSteadyState` | One 48-byte Flux failure, frequency unknown. Best of three rounds to reduce JIT noise |
| `CrystalEngineTest.ordinarySwapsDoNotAllocate` | JIT warm-up: too few rounds before measuring |
| `WordEngineTest.swipesDoNotAllocate` | Failed on real allocations in `WordGrid.kt`, so look for a new one before blaming the JIT |
| `SessionTest.surgeAbilitiesSpendChargeAndSurviveARestart` | Random seed dealt an armor tile. Use fixed seeds in tests |
| `CrystalSessionTest.aRunResumedShortOfTheBestCanStillBeatIt` | A random opening could exceed the previous record on swap one. Keep the replay fixture deterministic |
| `idleFrames()` on the Telemetry tab | Query still loading. `await(...)` the page text first |

Older Waydroid images can size the physical Android display from the first tiled window. Compare `waydroid prop get waydroid.display_width` and `waydroid.display_height` with the fullscreen monitor. A logical `wm size` override cannot enlarge the physical surface. Persistent display changes affect every app.

## Releasing

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Run the full command. The script checks the signature and supported ABIs.
3. Tag `vX.Y.Z` and publish a GitHub release with the asset `NullBlock-vX.Y.Z.apk`. Obtainium follows these releases.
4. Update `version` and `apkHash` in `flake.nix` to match the published APK.

The signing key exists only on the build machine. Never regenerate, copy or commit it: a new key breaks updates for every installed copy.
