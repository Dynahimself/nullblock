# How Block deals pieces

Block has two deals. Choose one under **Settings → Feel → Dealing**. The choice applies from your next run, and a run in progress keeps the deal it started with.

| | Weighted (default) | Random (the original) |
| --- | --- | --- |
| Shapes | Drawn by weight, less often when your board has little room for them | Dealt from a shuffled bag of 58 |
| Reads the board | Yes, and nothing else | No |
| Impossible trays | Never dealt | Can happen |
| Same seed | Same pieces for the same moves | Same pieces whatever you do |
| Seed code | `NW-…` | `NB-…` |
| Used by | Pure, Flux, Zen, Blitz | Daily always, other modes by choice |

## Why there is a weighted deal

The random bag never looks at the board, so it sometimes deals a tray that nobody could finish. In the simulation below, those trays ended 45% of a casual player’s runs. For a player who plans every tray, they ended 92%. Someone who rarely made mistakes still lost, almost always to the deal.

## The weighted rules

1. Every shape has a fixed weight. The 2×2 square has 6, S and Z have 2, and the rest are listed in [Pieces.kt](../app/src/main/kotlin/dev/dyna/nullblock/engine/Pieces.kt).
2. The weight drops in proportion once fewer than a quarter of the shape’s places on an empty board are free. A shape with no room isn’t drawn.
3. A tray repeats a shape only when nothing else fits.
4. All three pieces must be placeable in some order, counting the lines you clear on the way. In Flux this includes Nova, Prism and Armor. Otherwise the game draws again, up to 24 times, then builds a tray piece by piece that is sure to work.

The deal never reads your score, streak, clock, Surge or past runs. A shape gets no extra weight for clearing a line, so it won’t hand you the perfect piece. A tray that can be finished can still be lost by playing it in the wrong order or place.

## What changed, measured

Four simulated players, 200 seeds each, the same seeds under both deals, in Pure. Runs stop at 1,000 moves.

- **Novice** likes clears but doesn’t notice the space it uses up.
- **Casual** judges one piece at a time and is often wrong.
- **Careful** judges one piece at a time and is rarely wrong.
- **Planner** looks at the whole tray before the first move.

| Player | Median moves | Median score | Impossible trays | Runs ended by one | Trays with a tight shape |
| --- | --- | --- | --- | --- | --- |
| Novice | 14 → **26** | 64 → **179** | 6.22% → **0** | 35.5% → **0** | 28.3% → **27.5%** |
| Casual | 32 → **92** | 296 → **1,215** | 3.54% → **0** | 45.0% → **0** | 22.6% → **15.8%** |
| Careful | 128 → **431** | 1,815 → **7,774** | 0.75% → **0** | 43.0% → **0** | 8.6% → **4.6%** |
| Planner | 275 → **1,000+** | 4,044 → **18,205** | 0.72% → **0** | 91.9% → **0** | 6.7% → **2.7%** |

Each cell reads random → weighted. A tight shape has at most two places to go when it is dealt.

**Skill still decides.** This is how often the stronger player outscores the weaker one:

| Matchup | Random | Weighted |
| --- | --- | --- |
| Casual over Novice | 87.7% | 89.6% |
| Careful over Casual | 89.9% | 85.9% |
| Planner over Careful | 69.8% | 87.7% |

**The pieces didn’t get easier for good players.** The average piece for the planner grew from 3.63 to 3.81 blocks. For the novice it shrank from 3.67 to 3.34, because a crowded board has less room for big shapes. All 27 shapes still turn up at every level.

These players are programs, so read the numbers as a comparison of the two deals, not a forecast of your scores. A planner that rarely errs can now play for a very long time. Blitz is the mode with a hard limit.

## Reproduce it

`DealingComparisonTest` plays every run on the real engine and writes the table to `app/build/screenshots/dealing_comparison.txt`. `DealingTest` checks thousands of weighted trays against a brute-force search on real boards, and checks the random deal against output recorded from v4.0.1.

```sh
gradle testDebugUnitTest --tests '*Dealing*'
```
