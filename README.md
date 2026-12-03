<h1 align="center">AURA Music Player</h1>

<p align="center">
<b>Free, open-source pure AMOLED black Android music player with lossless audio, native LoopMix Automix &amp; Pro Dual-Deck DJ Booth — zero subscriptions.</b><br>
Built around the sound — Liquid Glass UI, native C++ DSP Automix, halftone Canvas &amp; poster particle transitions, Spotify login &amp; library sync, YouTube Music streaming, and synced lyrics.
</p>

<p align="center">
  <a href="https://munnighosh965-droid.github.io/AURA/"><img alt="AURA Official Website" src="https://img.shields.io/badge/Official%20Website-AURA-ffffff?style=for-the-badge&labelColor=000000" /></a>
  <a href="https://github.com/munnighosh965-droid/AURA/releases/latest/download/AURA.apk"><img alt="Download AURA APK" src="https://img.shields.io/badge/Download-APK-ffffff?style=for-the-badge&labelColor=000000" /></a>
  <a href="https://github.com/munnighosh965-droid/AURA/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/munnighosh965-droid/AURA?style=for-the-badge&labelColor=000000&color=ffffff" /></a>
  <a href="LICENSE"><img alt="License: GPL-3.0" src="https://img.shields.io/badge/License-GPL--3.0-ffffff?style=for-the-badge&labelColor=000000" /></a>
  <img alt="Android 10 or later" src="https://img.shields.io/badge/Android-10%2B-ffffff?style=for-the-badge&labelColor=000000" />
</p>

<p align="center">
  <b>Official Website:</b> <a href="https://munnighosh965-droid.github.io/AURA/">https://munnighosh965-droid.github.io/AURA/</a>
</p>

<p align="center">
  <img src="docs/images/listen.jpg" width="24%" alt="AURA Listen home screen in halftone over pure AMOLED black">
  <img src="docs/images/now-playing.jpg" width="24%" alt="AURA Now Playing screen with full-bleed artwork, OPUS 48 kHz readout, DJ Desk pill and arc transport dial">
  <img src="docs/images/dj-desk.jpg" width="24%" alt="AURA Pro Dual-Deck DJ Desk with waveforms, vinyl platters, 3-band EQ, filter, echo and 16B mix crossfader">
  <img src="docs/images/library.jpg" width="24%" alt="AURA Library screen with Playlists, Kept offline downloads and frosted glass folders">
</p>

AURA is crafted like a fine instrument: true `#000000` AMOLED black across surfaces and glass backdrops, Liquid Glass refraction, spring-physics navigation, three editorial typefaces, seamless beat-aligned **Automix**, and colour drawn strictly from the music you play.

<p align="center"><a href="https://munnighosh965-droid.github.io/AURA/">AURA Official Website</a>&nbsp;&nbsp;|&nbsp;&nbsp;<a href="https://github.com/munnighosh965-droid/AURA/releases/latest/download/AURA.apk">Download APK</a>&nbsp;&nbsp;|&nbsp;&nbsp;<a href="https://github.com/munnighosh965-droid/AURA/releases/latest">Releases</a></p>

## Why AURA?

**Looking for the best free Android music player with no ads, true AMOLED black, and real Automix?** AURA is a free, open-source (GPL-3.0) Android music player built on pure `#000000` AMOLED surfaces, with a native C++ **LoopMix Automix** engine for beat-aligned transitions, lossless FLAC/ALAC/WAV/OPUS playback, 39 AutoEq headphone curves, synced word-by-word lyrics, YouTube Music streaming and Spotify library sync — zero ads, zero tracking, no subscription.

Guides on the official site:

- [AURA vs Poweramp, Namida, Musicolet & Retro](https://munnighosh965-droid.github.io/AURA/compare.html)
- [Android Automix explained](https://munnighosh965-droid.github.io/AURA/automix.html)
- [Best AMOLED music player for Android](https://munnighosh965-droid.github.io/AURA/amoled-music-player.html)
- [Best free Android music player with no ads](https://munnighosh965-droid.github.io/AURA/free-music-player-no-ads.html)
- [Best free Spotify alternative for Android](https://munnighosh965-droid.github.io/AURA/spotify-alternative.html)

## Download

1. Download **[AURA.apk](https://github.com/munnighosh965-droid/AURA/releases/latest/download/AURA.apk)** from the [latest release](https://github.com/munnighosh965-droid/AURA/releases/latest).
2. Open it on your Android phone. Android asks once to allow installs from your browser or file manager.
3. Open **AURA** and press play.

Requires **Android 10 or later** (`minSdk 29`). Releases are consistently signed so upgrades install cleanly in place while preserving your library, Kept downloads, and settings.

## Highlights

- **Pure `#000000` AMOLED Palette & Liquid Glass.** Zero-glow `#000000` canvas, surfaces, widget placeholders, and frosted liquid glass enabled out of the box with full-screen edge-to-edge layout.
- **Native LoopMix Automix & Beat-Aligned Blending.** Built-in C++ `LoopMix` engine (`libaether_loopmix.so`) and `TransitionPlanner` align downbeats, protect sung vocals using synced lyric timing, match incoming track loudness smoothly across ReplayGain or un-tagged streams, and blend endings cleanly into the next intro.
- **Halftone Particle Dispersion Across Canvas & Posters.** While Automix blends two tracks, halftone particles lift from the bottom of the outgoing cover or Canvas video, arc upward while morphing into the incoming track's artwork colors, and settle top-down to complete the next album image — timed automatically to your **Crossfade** duration across Android 10+ (GPU programmable meshes on Android 14+ and Canvas dispersion on Android 10–13).
- **Pro Dual-Deck Manual DJ Desk (Pure On-Device C++ DSP).** Real-time dual-player DJ booth with 60–120 fps stacked 3-band scrolling waveforms & beat grids, sub-beat phase meter, interactive vinyl jog platters, `-16%..+16%` pitch faders with octave-aware tempo Sync & pitch bend nudge, CDJ CUE + 4 hot cues, quantized `1/4–16` beat loops, Linkwitz-Riley 4th-order 3-band Isolator EQ + band kills, bipolar LPF/HPF filter, BPM-synced echo, channel faders with live VU meters, hardware crossfader (`Smooth`, `Blend`, `Cut`), and manual timed phrase Auto-Blend — powered purely by deterministic on-device C++ DSP BPM/key/phrase analysis with optional AI control through Claude or an OpenAI-compatible API.
- **Precision Search & Harmonic Recommendations.** Studio-master search ranking prioritizes official recordings cleanly over unintended slowed/nightcore/karaoke uploads unless queried, while continuous play merges Up Next radio, Related shelves, listener taste affinity, and Camelot/BPM flow.
- **Spotify Account Sign-In & Library.** Dedicated in-app Spotify login page (`accounts.spotify.com` with Keystore AES-256-GCM sealed `sp_dc` session and optional manual cookie entry) so you can browse and play your Spotify **Liked Songs** and personal playlists directly or import them into your Library.
- **Multi-Source Song Cover Videos.** Looping Canvas cover playback across **Apple Music Motion Artwork**, **Spotify Canvas** (with priority toggle when signed in), **Tidal 1280px looping covers**, and the community index.
- **YouTube Music, Local Lossless Audio & Open Addons.** Stream YouTube Music, play local FLAC/ALAC/WAV/OPUS libraries, use 39 measured AutoEq headphone curves, sync playlists without duplicates, and connect custom media addons.
- **Lyrics & Visuals.** Seven lyrics sources (including word-by-word timing), rendered as Verse, Constellations, or Continuous Line with offline Romanisation, plus Google Cast receiver support and home-screen widgets.

## AI DJ and Automix

Open **DJ Desk → AI DJ**, choose **Claude** or **OpenAI compatible**, and enter the provider’s HTTPS base URL (or full endpoint), model ID and API key. Third-party gateways are supported with either API format. Tap **Check API** to verify credentials, model access and JSON responses without sending track metadata or changing playback. Enter an instruction and tap **Send**, or **Autopilot** for repeated control while the AI tab stays open. **Stop AI** cancels the pending request and blend; leaving the tab stops further AI requests. The key and configuration are encrypted with Android Keystore. **Forget key** clears them. **Reset DJ** in the booth header stops AI, pauses both decks, resets mixer/EQ/effects/pitch/loops/cues and keeps the tracks loaded at their current positions.

The bot can select from up to 100 queue, liked and on-phone tracks and control transport, master deck, pitch, sync, cues, loops, EQ, filters, echo, faders and blends. Autopilot checks again 15 seconds after each reply; it is network-dependent, not a real-time beat scheduler. The local audio engine performs the actual blends. No key or provider connection is bundled.

**Settings → Sound → Automix** provides automatic queue transitions without AI or an API key. Queue Automix stands down while the DJ Desk is open and respects bit-perfect output restrictions.

## Privacy

YouTube Music and Spotify sessions are sealed on-device with the Android Keystore and never leave the phone except to authenticate requests to their own services. AURA includes zero telemetry or analytics SDKs. Using AI DJ sends your instructions, deck metadata and up to 100 track names/artists to the endpoint you configure; audio and API keys are not included in prompts. The API key is sent only as authentication to that endpoint. Canvas, lyrics, and artwork lookups can each be toggled independently in Settings.

## Building

Requires JDK 17+ (CI uses JDK 21), Android SDK API 37, NDK `28.2.13676358`, and CMake `3.22.1`.

```sh
./gradlew :sources:canvas:test :core:model:test :core:lyrics:test :core:transfer:test :core:automix:test :ytmusic:test :core:designsystem:testDebugUnitTest :player:testDebugUnitTest :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Release builds are compiled unsigned on CI without keystore credentials in the repository and signed offline with release keys before publishing to GitHub Releases.

## Credits

AURA builds upon upstream [AETHER](https://github.com/GHOSTxASR/AETHER) and [BitChord](https://github.com/kushagrasinghx/BitChord) (GPL-3.0), alongside PODIUM, LastWave-Native, Gramophone, Kyant's Backdrop, Media3, Coil, Signalsmith Stretch, and AutoEq. Full licence texts and attributions are maintained in [`third_party/NOTICES.md`](third_party/NOTICES.md) and [`third_party/STATUE_PHOTOS.md`](third_party/STATUE_PHOTOS.md).

## Licence

[GPL-3.0](LICENSE). Independent open-source project; not affiliated with or endorsed by Spotify, YouTube, Google, Apple, or Tidal.
