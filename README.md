# NullBlock

**Three offline puzzle games for Android, with a built-in lab for studying how you play.** Place blocks, set off gem cascades or hunt for words across 15 modes. After a run, see where the board filled up, which swaps could have made a special, or which direction takes you longest to read.
Mobile games are all a shit, rigged slop filled with ads and made to milk you dry.
But small phone games are cool when bored. This one just exists so you can play while knowing the game is made to be a good and fair.

[Download the latest APK](https://github.com/Dynahimself/nullblock/releases/latest) · [Games](#games) · [Telemetry](#telemetry) · [Customization](#customization) · [Install](#install) · [Build](#build)

Android 8.0+ · No ads, accounts or network permission · Kotlin and Jetpack Compose

| Block · Pure | Crystal · Arcane | Words · Cipher |
| :---: | :---: | :---: |
| ![An 8×8 board with a tray of three pieces and a four-clear streak](docs/screenshots/pure_gameplay.png) | ![Gems, crafted specials and the Shatter and Transmute controls](docs/screenshots/crystal_arcane_specials.png) | ![A word search with diagonal selections, clues and a Surge meter](docs/screenshots/words_cipher_clues.png) |

## Games

Each game keeps its own run. Switch games to take a break from a timed board, then pick up where you left off. Only the visible game advances its clock during play. When the board settles, the app stops requesting animation frames until something changes.

| Mode | Block | Crystal | Words |
| --- | --- | --- | --- |
| Pure / Classic | Place pieces until none fit | Score as much as possible in 30 swaps | Find 10 words on a 10×10 grid |
| Daily | Shared deal for the day | Shared board with 30 swaps | Shared puzzle with a category that rotates by weekday |
| Zen | A blocked tray opens space automatically | Unlimited swaps | Endless waves with no streak penalty |
| Blitz | 90 seconds, earn time for lines | 75 seconds, earn time for chains | 90 seconds, eight words per 9×9 wave, earn time for finds |
| Special mode | **Flux** adds special tiles and chain reactions | **Arcane** gives you 35 swaps, five gem colors and two abilities | **Cipher** replaces the word list with clues and adds double-score runes |

### Block

Drag a piece from the tray onto the 8×8 board. Fill a row or column to clear it. Clearing several lines together earns a larger bonus, and emptying the board earns a perfect clear worth **300 × your streak**.

- **Every tray can be finished.** By default, shapes are drawn by weight, and a shape comes up less when your board has little room for it. The game deals a tray only if all three pieces can be placed in some order. Finding that order is up to you. The deal reads the board, never your score, streak or history.
- Prefer the original? Set **Settings → Feel → Dealing** to **Random** for shuffled bags of 58 pieces that ignore the board. Daily always uses it, so everyone gets the same pieces. [How the two compare](docs/block-dealing.md).
- **Flux** adds a Nova, Prism, Amp or Armor tile to every fourth draw. Spend Surge to rotate a piece, reroll the remaining pieces or purge a line. An affordable rescue can keep a blocked run alive.
- **Zen** clears the two fullest rows and columns when nothing fits, then opens more space if needed. Relief awards no points and ends the streak.

### Crystal

Swap adjacent gems to match three or more. A line of four makes a **Beam** that sweeps its row or column. Crossing matches make a **Nova** that clears a 3×3 area. A line of five or more makes a **Prism** that can remove an entire color.

Swap two specials together to trigger Cross Cleave, Hyper Cross, Supernova, Prism Storm, Prism Nova or Total Annihilation. For example, a Prism paired with a Nova turns gems of the partner’s color into Novas and detonates them in waves. If a board runs out of legal swaps, the game reshuffles the existing gems without changing the sequence of future drops.

In **Arcane**, swaps charge Shatter and Transmute. Using either ability spends Surge and leaves your remaining swap count intact.

### Words

Swipe from either end of a word in any of eight directions. The selection snaps to a straight line. Choose Systems, Cosmos, Nature, Philosophy, Arcana, Everyday or a mix of all six.

- A false swipe is a line of at least three letters that misses every target. Repeating a word you already found doesn't count against you.
- **Cipher** rewards unaided finds with Surge. Spend it on **Ping** to reveal a starting cell, **Word** to reveal the answer and its first two cells, or **Sweep** to trace the whole path. You still need to swipe the word.
- A rune doubles the value of a Cipher word once. Assisted finds keep the rune bonus but don't build Surge or advance the streak.

### Seeds and scoring

Copy a run’s seed to share the challenge, or open a finished run in **Telemetry → Runs** and choose **Replay Seed**. A replay starts a fresh attempt. Your choices can send the same opening in a different direction.

Block codes name their deal: `NW` is weighted and `NB` is random. Every code from before v4.2.0 starts with `NB` and still deals the same pieces.

Open **Settings → Data → Fairness and Scoring** for the deal and scoring rules. The implementations are also available for [Block](app/src/main/kotlin/dev/dyna/nullblock/engine/Fairness.kt), [Crystal](app/src/main/kotlin/dev/dyna/nullblock/crystal/CrystalFairness.kt) and [Words](app/src/main/kotlin/dev/dyna/nullblock/words/WordFairness.kt). Block’s weighted deal is in [its own file](app/src/main/kotlin/dev/dyna/nullblock/engine/WeightedDealing.kt).

## Telemetry

NullBlock records runs and individual placements, swaps and finds in a local SQLite database. **The app has no internet permission.** You can inspect the data on the device or export a copy yourself.

| Block · Board | Crystal · Gems | Words · Compass |
| :---: | :---: | :---: |
| ![Placement heatmap with a selected cell, line totals and board occupancy over time](docs/screenshots/telemetry_board.png) | ![Gem families ranked by use, with craft rates and six mega combo records](docs/screenshots/crystal_telemetry_gems.png) | ![Eight-direction reading compass comparing speed and reversed swipes](docs/screenshots/words_telemetry_compass.png) |

*Screenshots use test runs. In the compass above, words pointing up and left took 15.63 seconds on average, compared with 4.66 seconds for words pointing right.*

Select a game and filter finished runs by **mode** and **time** (today, 7 days, 30 days or all time). Words adds a **category** filter. For example, compare Crystal Blitz with Classic over the same week to see whether the timer changes how often you miss a craft.

### Views shared by all three games

| View | What you can investigate |
| --- | --- |
| **Overview** | Compare high, average and median scores. Tap the score chart to inspect a run. Track active playtime alongside lines per ten moves, peak cascades or words per minute. |
| **Cadence** | Compare typical decisions with the slowest ones using median, average and 95th-percentile times. Explore performance by hour of day. Block measures the wait from drop to pickup, Crystal from a settled board to the next touch, and Words between finds. |
| **Runs** | Open an individual result, inspect the final board and see how the run unfolded. Copy the seed or try the same challenge again. |

### Block · Board and Pieces

- Tap a heatmap cell to see how often you placed a block there and its share of all placements. Compare clears by row and column, then follow how occupancy and isolated holes change by move number.
- Sort pieces by draws, thinking time, clear rate, missed clears or runs ended. **Nemesis pieces** shows which shapes most often ended a run.
- A **missed clear** means another legal placement of the same piece would have cleared more lines immediately. It can be a deliberate trade for a better setup.
- The run review shows the final tray, remaining space, line clears and time spent thinking at each move.

### Crystal · Board and Gems

- Compare where you swap with where crystals actually clear. Track legal swaps left after a move, forced shuffles and how many Beams, Novas and Prisms you crafted and triggered.
- Compare gem families by points, chain length and craft rate. See how often each mega combo fired, its average score and how many crystals it cleared.
- A **missed craft** compares the immediate match with the best visible alternative. A Beam or Nova ranks above a plain match, and a Prism or mega combo ranks higher again. Later cascades don't affect that judgment.
- Inspect a run swap by swap for points, chain depth, special creation, ability use and changes of mind.

### Words · Compass and Mastery

- The **reading compass** compares all eight word directions by find count, share, average and median time, letters per second and reverse swipes. Hinted words count toward totals but are excluded from speed comparisons.
- **Mastery** breaks down speed by word length and compares categories by finds, accuracy and hint use. Words from mixed puzzles contribute to their own categories.
- Review the final grid with missed words marked, then walk through each find, including points, elapsed time, reversed swipes and hints. Run totals include false swipes, waves, streaks and rune hits.

### Live stats

Choose **Off**, **Minimal** or **Nerd** under **Settings → Feel**. The expanded display puts the seed and game-specific measurements next to the board.

| Block | Crystal | Words |
| --- | --- | --- |
| Occupied cells, holes, roughness, largest empty square, average think time | Legal swaps, peak chain depth, specials crafted, missed crafts, average think time | Words found, false swipes, streak, words per minute, average find time |

### Export and reset

Use **Telemetry → JSON / CSV** to export the current selection, or **Settings → Data** to export all finished runs for one game. Both formats stream directly to the file you choose.

- **JSON** stores an array of runs, each with an ordered `moves` array.
- **CSV** gives each recorded action a row, with `runs.` and `moves.` column prefixes. A run with no actions still gets a row with blank move fields.

Exports include seeds, timestamps and play history. Review them before sharing. **Reset All Stats** asks twice, then permanently removes every run, recorded action and saved board across all three games. Your settings stay intact.

## Customization

The settings preview shows how your choices work together before you return to a run.

| Setting | Choices |
| --- | --- |
| Themes | Catppuccin Mocha (default), Latte, Sakura Cream, Matcha Garden, Ocean Breeze, AMOLED Black, Nord Slate, High Contrast, Sunset Arcade and Starlight Berry |
| Board and pieces | Recessed, Checker or Soft Glow boards · eight block textures · six gem finishes · four letter tile styles |
| Gem shapes | Assign six distinct silhouettes from 16 shapes. Choosing an occupied shape swaps the two assignments. Start from Classic, Cozy, Candy or Celestial presets. |
| Block dealing | Weighted (default) or the original Random bag. Applies from your next run |
| Controls | Three thumb lift heights, full or footprint-only drop previews or no preview, standard or compact trays |
| Motion | Still, Soft, Lively (default) or Arcade for all three games with one tap, played once on the settings preview. Or set the Juice level (Calm, Lively, Juicy, Arcade) and each game's effects yourself. **Arcade** is the full show: cleared tiles leap off the board, gems stream into the special they forge, found letters jump off the page, and boards make an entrance and take a bow. Reduced, minimal and off settings always win over it. Passing a personal best triggers a celebration once per run. |
| Idle hints | Off, 8 seconds or 15 seconds. A one-time cue suggests a Crystal swap or highlights the first letter of an unfound word. Cipher keeps its Surge hints. |
| Audio and touch | Studio, Arcade, Cozy and Retro sound packs synthesized on device, with separate sound and haptic levels |

## Install

### Android

Download the signed `NullBlock-vX.Y.Z.apk` from [GitHub Releases](https://github.com/Dynahimself/nullblock/releases/latest). The universal APK supports ARM and x86 devices in both 32-bit and 64-bit variants. Install updates over the existing app to keep your local history.

For updates through **Obtainium**, choose **Add app**, paste `https://github.com/Dynahimself/nullblock` and select the GitHub source. Track release tags such as `v4.0.0`.

### Linux with Waydroid and Nix

The [Nix flake](flake.nix) packages the signed Android APK with a desktop entry and a Waydroid launcher. It requires a working Waydroid installation and a Wayland session. If needed, initialize Waydroid once with `sudo waydroid init`. Launch NullBlock with the following command.

```sh
nix run github:Dynahimself/nullblock
```

The launcher starts a session if needed, enables Waydroid multi-window mode and installs the packaged APK on first launch or when its path changes. **Multi-window mode applies to the entire Waydroid session.** Use `--install-only` to skip launching the game or `--version` to print the packaged version. The `--stop` option stops the entire Waydroid session.

For declarative installation, add `inputs.nullblock.url = "github:Dynahimself/nullblock";` to your flake, import `inputs.nullblock.nixosModules.default` or `inputs.nullblock.homeManagerModules.default`, and set `programs.nullblock.enable = true;`. The NixOS module enables Waydroid by default. The Home Manager module only installs the package.

## Build

Use **JDK 21**, **Gradle 9.5.0**, **Android SDK Platform 37** and **Build Tools 36.0.0**. Set `ANDROID_HOME` to your SDK directory or specify `sdk.dir` in an untracked `local.properties` file. The repository uses an installed Gradle distribution.

```sh
git clone https://github.com/Dynahimself/nullblock.git
cd nullblock
gradle testDebugUnitTest assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The JVM suite includes engine and replay checks, SQLite tests, Compose UI tests, screenshots and allocation measurements. The following command regenerates screenshots and produces Compose compiler reports.

```sh
gradle -PcomposeCompilerReports=true testDebugUnitTest --rerun assembleRelease
```

Look under `app/build/screenshots/`, `app/build/test-results/` and `app/build/compose_compiler/`. A release build is unsigned unless you provide your own signing configuration. See [the app build script](app/build.gradle.kts) for the optional local signing properties. Keep signing keys and passwords outside version control.
