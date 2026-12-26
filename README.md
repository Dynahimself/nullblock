# NullBlock

A native Kotlin and Jetpack Compose block puzzle for Android 8.0+ (`dev.dyna.nullblock`). No ads, no rigged deals. Seeded bags make every run reproducible. Play **PURE** for the classic rules, **DAILY** for a shared daily seed, or **FLUX** for special tiles, chain reactions and Surge abilities.

Your move history stays in SQLite on your phone. Telemetry charts score trends, placements, decision time and piece mastery. Inspect or replay a finished run, or export completed runs as streaming JSON or CSV.

## Track releases in Obtainium

1. In Obtainium settings, add a GitHub personal access token with read access to this private repository. Keep the token out of the URL.
2. Choose **Add app**, paste this repository’s GitHub URL and select the [GitHub source](https://wiki.obtainium.imranr.dev/sources/#github).
3. Track releases tagged `vX.Y.Z`. Install the signed `NullBlock-vX.Y.Z.apk` asset, starting with `NullBlock-v1.0.0.apk`.

## Build and verify

From the project on the Pi, run the laptop build over SSH. The script uses the laptop’s Android SDK and Gradle, keeps the signing key outside the checkout, and verifies the release signature.

```sh
./scripts/laptop-build.sh testDebugUnitTest --rerun assembleDebug assembleRelease -PcomposeCompilerReports=true
```

The signed APK returns to `app/build/outputs/apk/release/app-release.apk`. Use the same key and increase the version code for each update. Compiler reports, rendered screens and benchmark output are under `app/build/compose_compiler/`, `app/build/screenshots/` and `app/build/test-results/`.
