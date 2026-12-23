# Baseline Profile & Macrobenchmark

Tapwing ships a Jetpack Baseline Profile so ART ahead-of-time compiles the
cold-start critical path (Settings launch, IME inflate, typing path) at
install/update time instead of JIT-compiling it on first use. The compiled
profile is embedded in release builds as `assets/dexopt/baseline.prof`
(verify: `./gradlew :app:assemblePlayRelease`, then
`unzip -l app/build/outputs/apk/release/app-release-unsigned.apk | grep dexopt`).

## What is checked in

- `app/src/main/baseline-prof.txt` — curated starter profile (issue #236):
  class/method rules for `SettingsActivity`, `TapwingInputMethodService`,
  `KeyboardViewHostKt`, the keyboard root/grid/keycap composables, the
  typing path (`TextInputCoordinator`, `SuggestionEngine`,
  `AdaptiveDictionaryStore`), Emoji/Clipboard panel entry classes, and
  `TapwingPreferencesRepository`. AGP merges this file with library
  profiles, rewrites it through the R8 mapping, and compiles the binary
  `assets/dexopt/baseline.prof` — no Gradle plugin is involved.
- `androidx.profileinstaller` (in `:app`) installs/updates the profile on
  the device. Listed in `OpenSourceLicensesCatalog.kt` / `docs/provenance.md`.
- `:baselineprofile` module — `BaselineProfileGenerator` (profile
  generation) and `StartupBenchmark` (Settings cold-start Macrobenchmark).
  Test-only; never bundled into the app.

## Why no `androidx.baselineprofile` Gradle plugin

The plugin (benchmark-gradle-plugin 1.3.3) rejects AGP 9 modules with
"not a supported android module", and this project builds with AGP 9.5 +
built-in Kotlin. The macrobenchmark *libraries* work fine as test
dependencies, so generation is a manual two-step (run generator, copy the
produced text profile into `app/src/main/baseline-prof.txt`). Revisit if a
future benchmark plugin supports AGP 9.

## Regenerating the profile (device required)

Macrobenchmark/profile generation is only meaningful on a physical device
(emulator numbers are not representative; generation itself also needs a
real ART profile dump).

1. Connect a device (USB debugging). Install a **debug** build of the app
   first (`./gradlew :app:installDebug`): the IME flows need the debug-only
   editor host `DebugImeTestActivity`, which release builds do not contain.
   The generator profiles the installed `com.tapwing.keyboard` package
   (use a profile-able build).
2. `./gradlew :baselineprofile:connectedAndroidTest`
   - `BaselineProfileGenerator.generateSettingsProfile` launches Settings,
     navigates to Privacy, and collects the profile (best-effort
     `ime enable/set` Tapwing first).
   - `BaselineProfileGenerator.generateImeTypingProfile` (Issue #374) opens
     the debug editor host, focuses its `EditText` (IME cold inflate),
     types `Hallo` via real key taps, switches `?123` → `ABC`, and tries
     the Clipboard and Emoji panel entry points (localized descriptions).
     Every IME step is best-effort: a missing host/key/panel node skips
     that step instead of failing profile generation.
   - `StartupBenchmark` records the Settings cold start
     (`CompilationMode.None` = worst case without a profile).
3. The generator writes the collected profile to its output location
   (device-side profile dump pulled by the benchmark rule; see the test
   log/outputs under `baselineprofile/build/outputs/`). Convert/keep the
   text (`baseline-prof.txt`) rules and merge them into
   `app/src/main/baseline-prof.txt`, keeping the curated section comments.
4. Rebuild and verify embedding:
   `./gradlew :app:assemblePlayRelease` + the `unzip -l` check above.
   Confirm the Tapwing section survived R8 rewriting in
   `app/build/intermediates/merged_art_profile/` (pre-R8) and
   `combined_art_profile/` (post-R8).

## Not yet covered (follow-ups)

- `=\<` (extended symbols) page switches and `FrameTimingMetric` frame-time
  (120 Hz) benchmarks: the generator now has editor-host flows, so these
  can be added as further best-effort steps; run only on device.
- Regenerating `app/src/main/baseline-prof.txt` from a device run (Issue
  #375) still needs a device and stays a manual, documented step above.
