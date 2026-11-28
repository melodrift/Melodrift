<h1 align="center">AURA</h1>

<p align="center">
<b>Pure AMOLED black music player for Android.</b><br>
Built around the sound — Liquid Glass, Automix DJ mixing, Spotify login &amp; library sync, and full looping Canvas cover videos.
</p>

<p align="center">
  <a href="https://github.com/munnighosh965-droid/AURA/releases/latest/download/AURA.apk"><img alt="Download AURA APK" src="https://img.shields.io/badge/Download-APK-ffffff?style=for-the-badge&labelColor=000000" /></a>
  <a href="https://github.com/munnighosh965-droid/AURA/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/munnighosh965-droid/AURA?style=for-the-badge&labelColor=000000&color=ffffff" /></a>
  <a href="LICENSE"><img alt="License: GPL-3.0" src="https://img.shields.io/badge/License-GPL--3.0-ffffff?style=for-the-badge&labelColor=000000" /></a>
  <img alt="Android 10 or later" src="https://img.shields.io/badge/Android-10%2B-ffffff?style=for-the-badge&labelColor=000000" />
</p>

AURA is crafted like a fine instrument: true `#000000` AMOLED black across surfaces and glass backdrops, Liquid Glass refraction, spring-physics navigation, three editorial typefaces, and colour drawn strictly from the music you play.

<p align="center"><a href="https://github.com/munnighosh965-droid/AURA/releases/latest">Releases</a></p>

## Download

1. Download **[AURA.apk](https://github.com/munnighosh965-droid/AURA/releases/latest/download/AURA.apk)** from the latest release.
2. Open it on your phone. Android asks once to allow installs from your browser or file manager.
3. Open AURA and press play.

Requires Android 10 or later. Every release is signed consistently so new releases update cleanly in place while preserving your library.

## Highlights

- **Pure `#000000` AMOLED Palette & Liquid Glass.** Zero-glow `#000000` canvas, surfaces, widget placeholders, and frosted liquid glass enabled out of the box with full-screen edge-to-edge layout.
- **Sparkling Canvas & Poster Transitions.** Halftone particle morphs (`DotMorph` GPU mesh with twinkling starlight glints on Android 14+) paired with an additive star-dust and 4-point diamond sparkle overlay across both album posters and looping Canvas cover videos whenever one song ends and the next begins across Android 10+.
- **Automix & AI DJ L-Cut Remix Console.** Instant head-stream BPM & key detection alongside full Beat This! & UMX-HQ neural audio analysis, powering a live Dual-Deck console on Now Playing: inspect Deck A & B BPM, Camelot wheel keys, vocal activity, matched L-cut cue timestamps, and 3-band waveforms. The L-Cut Best-Match engine searches anywhere across both songs (`0%..70%` entry phrases) for the cleanest vocal-clear, energy-matched blend with smooth S-curve faders and filter sweeps — trigger **L-Cut Blend Now** on any downbeat, tap **Remix & Blend** to queue and smoothly mix straight into BPM/Camelot-matched songs, or switch between **Adaptive**, **Club Loop**, and **Harmonic** mixing profiles.
- **Precision Search & Harmonic Recommendations.** Studio-master search ranking prioritizes official recordings cleanly over unintended slowed/nightcore/karaoke uploads unless queried, while continuous play merges Up Next radio, Related shelves, listener taste affinity, and Camelot/BPM flow.
- **Spotify Account Sign-In & Library.** Dedicated in-app Spotify login page (`accounts.spotify.com` with Keystore AES-256-GCM sealed `sp_dc` session and optional manual cookie entry) so you can browse and play your Spotify **Liked Songs** and personal playlists directly or import them into your Library.
- **Multi-Source Song Cover Videos.** Looping Canvas cover playback across **Apple Music Motion Artwork**, **Spotify Canvas** (with priority toggle when signed in), **Tidal 1280px looping covers**, and the community index.
- **YouTube Music, Local Audio & Open Addons.** Stream YouTube Music, browse local FLAC/ALAC/WAV folders, sync playlists with zero duplicates, and connect custom media addons.
- **Lyrics & Visuals.** Seven lyrics sources (including word-by-word timing), rendered as Verse, Constellations, or Continuous Line with offline Romanisation, plus Google Cast receiver support and home-screen widgets.

## Privacy

YouTube Music and Spotify sessions are sealed on-device with the Android Keystore and never leave the phone except to authenticate requests to their own services. AURA includes zero telemetry or analytics SDKs. Canvas, lyrics, and artwork lookups can each be toggled independently in Settings.

## Building

Requires JDK 17+, Android SDK API 37, NDK `28.2.13676358`, and CMake `3.22.1`.

```sh
./gradlew :sources:canvas:test :core:model:test :core:lyrics:test :core:transfer:test :core:automix:test :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Release builds are compiled unsigned on CI without keystore credentials in the repository and signed offline with release keys before publishing to GitHub Releases.

## Credits

AURA builds upon upstream [AETHER](https://github.com/GHOSTxASR/AETHER) and [BitChord](https://github.com/kushagrasinghx/BitChord) (GPL-3.0), alongside PODIUM, LastWave-Native, Gramophone, Kyant's Backdrop, Media3, Coil, ONNX Runtime, Signalsmith Stretch, and AutoEq. Full licence texts and attributions are maintained in [`third_party/NOTICES.md`](third_party/NOTICES.md) and [`third_party/STATUE_PHOTOS.md`](third_party/STATUE_PHOTOS.md).

## Licence

[GPL-3.0](LICENSE). Independent open-source project; not affiliated with or endorsed by Spotify, YouTube, Google, Apple, or Tidal.
