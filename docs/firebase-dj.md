# Firebase DJ control

Control AURA's DJ Desk from anywhere — from Muse, or any trusted sender — over
Firebase Realtime Database, in the `dj-control` project
(`dj-control-ae747`, account `gahorimangho@gmail.com`).

This is a second control channel alongside the built-in AI DJ
(DJ Desk → AI DJ, Claude / OpenAI-compatible). It reuses the AI DJ's exact
ops, ranges and validation (`prepareDjActions` in
`app/src/main/kotlin/app/aether/ui/dj/DjAiActions.kt`), so there is one DJ
API, not two.

## How it works

```
Muse / sender --write--> dj/commands/{id}   (Realtime Database)
AURA app     --listen-> dj/commands         (DjFirebaseController)
AURA app     --run----> DjControls          (same path as the AI DJ)
AURA app     --write--> dj/status           (deck A/B state, after each batch)
AURA app     --write--> dj/ack/{id}         (done / error, with a message)
AURA app     --write--> dj/device           (its anonymous UID, for the rules)
```

## App setup (once)

1. In the Firebase console, open `dj-control` → Realtime Database. It is in
   locked mode, Singapore (`asia-southeast1`).
2. Copy `firebase.properties.example` to `firebase.properties` in the repo
   root and fill it in from the console (or from `google-services.json` —
   see the example file for which fields map where). Never commit
   `firebase.properties` or `google-services.json`; both are gitignored.
   Or set the `FIREBASE_API_KEY` / `FIREBASE_APP_ID` / `FIREBASE_DATABASE_URL` /
   `FIREBASE_PROJECT_ID` environment variables instead.
3. Build and install as usual: `./gradlew :app:assembleRelease`. Without
   the config the app builds and runs exactly as before, with Firebase DJ
   off — CI needs nothing extra.
4. Open AURA once. It signs in anonymously and writes its UID to
   `dj/device`. Copy that UID, then in the console set the rules to lock
   the channel to it:
   ```json
   {
     "rules": {
       "dj": {
         ".read": "auth != null && auth.uid === '<UID from dj/device>'",
         ".write": "auth != null && auth.uid === '<UID from dj/device>'"
       }
     }
   }
   ```
   Until the rules name that UID, the sender must write with the same
   authenticated identity — see "Sender setup" below. Do not open the
   database to the world (`".read": true`).

## Command shape

Write one object per command under `dj/commands/{push-id}`:

```json
{
  "id": "-Nxxx",
  "message": "Play Soni on Deck B, then blend over 8 bars",
  "status": "pending",
  "actions": [
    {"op": "load", "deck": "B", "trackId": "ytm:abc"},
    {"op": "play", "deck": "B"},
    {"op": "blend", "value": 8}
  ]
}
```

A single action on its own also works: `{"op": "play", "deck": "A"}`.

`load` takes a `track` index (as in the AI DJ), a `trackId`, or a `title`
matched against the same 100-track catalogue the AI DJ sees (queue +
liked + on-phone). Ops are the AI DJ's: `load`, `play`, `pause`, `seek`,
`master`, `cue`, `jump`, `jog`, `pitch`, `reset_pitch`, `sync`, `align`,
`hotcue`, `clear_hotcue`, `loop`, `scale_loop`, `exit_loop`, `eq`, `kill`,
`filter`, `echo`, `trim`, `fader`, `crossfader`, `curve`, `blend`,
`cancel_blend`, `automix`. Firebase-only extras: `open`, `close`,
`reset`, `status` (publish deck state, run nothing). At most 16 actions
per command; the whole batch is validated before anything runs.

`dj/status` after a batch looks like the AI DJ's deck context for both
decks, plus `active`, `crossfader`, `master`, `blendActive` and
`updatedAt`. `dj/ack/{id}` is `{"status": "done"|"error", "dispatched": N,
"message": "...", "at": ...}`.

## Sender setup (Muse)

Muse writes commands with the Firebase Admin SDK (or the REST API) using a
service-account key for the `dj-control` project — never in chat, and never
committed to the repo. The sender's identity must satisfy the locked rules
above; the simplest correct setup is a custom auth token for the same UID
the app published to `dj/device`, or rules that name both the app UID and
the sender UID. Test with one command first (`{"op": "status"}`), then
`play` / `pause`, before sending blends.

## Files

- `app/src/main/kotlin/app/aether/ui/dj/DjFirebaseController.kt` — listener,
  command normalisation, status publishing.
- `app/src/test/kotlin/app/aether/ui/dj/DjFirebaseControllerTest.kt` — command
  parsing, track resolution, batch limits, status shape.
- `gradle/libs.versions.toml` — Firebase BOM 33.7.0, database + auth KTX.
- `app/build.gradle.kts` — Firebase config from `firebase.properties` /
  environment, as `BuildConfig` fields; version 3.13.2.
