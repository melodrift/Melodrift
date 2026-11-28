# AURA APK

Release repository and build scripts for **AURA APK** (`v3.1.0`), built with **Apktool v3.0.3**, **aapt2**, a 16 KiB page-aware **zipalign** script (`scripts/zipalign_apk.py`), and **apksigner**.

> **Download:** APK builds exceed GitHub's 100 MB per-file Git push limit and are published under **GitHub Releases** (`AURA.apk`). Local signing keys, decoded workspace files, and build outputs are excluded via `.gitignore`.

## Highlights
- **Pure `#000000` AMOLED Surfaces:** Card backgrounds, artwork backdrops, glass surfaces, navigation capsule tint, and queue row fills use true `#000000` black (`Ink.Charcoal`, `Ink.Coal`, `LiquidGlassKt.Surface`, `ShellKt.Ash`, `RootKt.CapsuleGrey`, `NowPlayingKt`) while keeping Now Playing cover glow and hairline/edge contrast visible.
- **DJ Automix Performance Mode:** Default `AutomixPerformanceMode` raised from `BALANCED` (2 inference threads) to `PERFORMANCE` (4 inference threads) in `AutomixState` and `TrackAnalyzer`, paired with on-device beat/vocal analysis and `DJ_BLEND`/`DJ_FILTER` transitions.
- **Built-in Playback Defaults:** `automix=true`, `full_screen=true`, `bit_perfect=true`, `replay_gain=1` (Track mode), `simple_glass=false`.

See [PATCH_NOTES.md](PATCH_NOTES.md) for full details.

## Release Info (`AURA.apk`)
- **Version:** `3.1.0` (`versionCode 3001000`, `minSdkVersion 29`, `targetSdkVersion 36`)
- **Size:** `126,731,828` bytes (~121 MiB)
- **SHA-256:** `7abb0a465988fa8cdfddcb8072ce1656363d27d9a2a1aee3fb6d389fb56322f0`
- **Signature:** Local APK Signature Scheme v3 (`apksigner verify` passed)
- **Alignment:** `1451` total entries (`997` stored entries, `20` 16 KiB-aligned `.so` native libraries, `0` unaligned)
- **Archive & Bytecode Integrity:** `unzip -tq` passed (`0` errors); Apktool round-trip DEX check confirmed all compiled `classes3.dex` changes.

### Verification & Notes
- **Static checks passed:** `apktool b`, `zipalign_apk.py --verify`, `apksigner verify`, `unzip -tq`, `aapt2 dump badging`, and round-trip DEX inspection.
- **On-device runtime behavior has not yet been tested** in this repo (live UI rendering, audio playback, and thermal behavior under 4-thread inference).
- DJ mixing uses the built-in AI Automix engine (no separate dual-deck turntable screen).
- Signed with a local certificate (uninstall any differently signed existing installation manually before installing).

## Scripts
- [`scripts/zipalign_apk.py`](scripts/zipalign_apk.py) — Python APK aligner ensuring 16,384-byte alignment for `STORED` `.so` libraries and 4-byte alignment for other `STORED` entries, plus `--verify`.
- [`scripts/rebuild_and_sign.sh`](scripts/rebuild_and_sign.sh) — Build, zipalign, sign, and verification script using your local keystore.
