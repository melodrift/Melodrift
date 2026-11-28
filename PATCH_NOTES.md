# AURA APK v3.1.0 Release Notes

## Package Specifications
- **Application Name:** `AURA`
- **Version:** `3.1.0` (`versionCode: 3001000`)
- **Supported Android Versions:** Android 10+ (`minSdkVersion: 29`, `targetSdkVersion: 36`)
- **Native ABIs:** `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`

---

## Updates & Build Details

### 1. Branding & Default Configuration
- Application label (`AndroidManifest.xml`), widget preview title (`strings.xml`), and user-facing UI strings configured for **AURA**.
- Adaptive launcher vector gradient resources normalized (`ic_launcher_foreground__0`–`2`) for compatibility with standard `aapt2`.
- Built-in defaults enabled in `Settings`:
  - `automix`: `true`
  - `full_screen`: `true`
  - `bit_perfect`: `true`
  - `replay_gain`: `1` (Track mode)
  - `simple_glass`: `false`

### 2. DJ Automix Performance Mode (`BALANCED` → `PERFORMANCE`)
- `AutomixState`: Default `automixPerformanceMode` raised from `BALANCED` (2 inference threads) to `PERFORMANCE` (4 inference threads).
- `TrackAnalyzer`: Default performance supplier (`_init_$lambda$0`) raised from `BALANCED` to `PERFORMANCE`.

### 3. Pure `#000000` AMOLED Surfaces
- `Ink`: Updated `Charcoal` (`0xff0d0d0dL` → `0xff000000L`) and `Coal` (`0xff161616L` → `0xff000000L`) card/artwork dark surfaces while preserving `Hairline`, `Edge`, `GlassTint`, `Faint`, `Dim`, `Grey`, and `Signal` contrast.
- `LiquidGlassKt`: Updated `Surface` (`0xff121212L` → `0xff000000L`) default glass surface tint.
- `ShellKt`: Updated `Ash` (`0xff3a3a3aL` → `0xff000000L`) floating pill tint.
- `RootKt`: Updated `CapsuleGrey` base color (`0xff3a3a3aL` → `0xff000000L`) while keeping `0.62f` alpha transparency.
- `NowPlayingKt`: Updated `QueueRow` fill base color (`0xff151515L` → `0xff000000L`) while keeping `0.96f` alpha transparency.
