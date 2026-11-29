# Firebase DJ control

AURA 3.13.2 supports a private remote channel in project `dj-control-ae747`:
`https://dj-control-ae747-default-rtdb.asia-southeast1.firebasedatabase.app`.
It uses Firebase BOM 33.7.0, Auth and Realtime Database, without the Google Services
Gradle plugin. With any required config missing, the listener silently stays off.

## One-time app setup

1. Enable **Authentication → Sign-in method → Anonymous** in Firebase Console.
2. Copy `firebase.properties.example` to `firebase.properties`. Populate all four
   fields from the registered `app.aether` Android application's configuration.
   Alternatively supply `FIREBASE_API_KEY`, `FIREBASE_APP_ID`,
   `FIREBASE_DATABASE_URL`, and `FIREBASE_PROJECT_ID` in the build environment.
   Blank properties fall back to the environment. Never commit or print keys.
   Both configuration files and `google-services.json` are gitignored.
3. Run `./gradlew :app:testDebugUnitTest`, then `./gradlew :app:assembleRelease`.
   Sign using your existing release key before installing over AURA. Debug builds
   use package `app.aether.debug`; register that app separately if testing debug.
4. Open AURA. It signs in anonymously and attempts to publish `dj/device` with
   `uid`, `appId`, `version`, and `at`. **Locked mode denies this initial write.**
   Find the newly created UID in **Authentication → Users** (or the local
   `DjFirebase` log, which logs the UID but never the API key). Keep the database
   locked while identifying this installation; do not enable public writes.
5. Replace `DEVICE_UID` in the rules below, deploy them and restart AURA.
   The device can now publish `dj/device`. Verify its UID matches the selected
   Authentication user. Reinstalling/clearing app data may create a new UID;
   repeat provisioning and revoke the old UID if that happens.

## Locked rules template

This channel is for one provisioned device. Admin SDK senders bypass these rules;
ordinary client identities other than this UID are denied.

```json
{
  "rules": {
    ".read": false,
    ".write": false,
    "dj": {
      ".read": "auth != null && auth.uid === 'DEVICE_UID'",
      ".write": "auth != null && auth.uid === 'DEVICE_UID'",
      "commands": { ".indexOn": ["status"] }
    }
  }
}
```

Never set root `".read": true` or `".write": true`. Do not use a first-writer-wins
registration rule: any anonymous client could claim the channel before your phone.
Config embedded in an APK is extractable; the UID rules, not the Firebase API key,
are the authorization boundary. Keep this configured APK for the provisioned device.

## Commands and results

Write a new push-ID child for each request. `status: "pending"` is required,
including for single-action commands:

```json
{"status":"pending","op":"status"}
```

```json
{
  "status":"pending",
  "actions":[
    {"op":"open"},
    {"op":"load","deck":"B","trackId":"ytm:abc"}
  ]
}
```

The optional body `id` is informational; the database child key determines the ack
path. A batch contains 1–16 actions total, including extra ops. All ordinary actions
are validated together through `prepareDjActions` before **any** action runs.
Malformed later actions therefore cannot partially apply earlier actions.
Execution-time failures can still follow earlier successful dispatches; `dispatched`
is their accurate count, not a promise that asynchronous audio loading finished.

`load` accepts a zero-based `track` index, an exact `trackId`, or an exact
case-insensitive `title`. Precedence is index, ID, title. Duplicate titles select
the first match. The catalogue is one snapshot of queue + liked + on-phone songs,
deduplicated by media ID and limited to 100, matching AI DJ ordering. Prefer IDs.

Ordinary operations and ranges are exactly those in `DjAiActions.kt`:
`load`, `play`, `pause`, `seek`, `master`, `cue`, `jump`, `jog`, `pitch`,
`reset_pitch`, `sync`, `align`, `hotcue`, `clear_hotcue`, `loop`, `scale_loop`,
`exit_loop`, `eq`, `kill`, `filter`, `echo`, `trim`, `fader`, `crossfader`,
`curve`, `blend`, `cancel_blend`, `automix`.
Firebase-only operations: `open`, `close`, `reset`, `status`. `status` runs no
control and contributes zero to `dispatched`.

**Loading is asynchronous.** Send `load`, then fresh `status` commands until the
incoming deck reports `ready: true` and `loading: false`. Only then send `play`
or `blend` as a new command. A load/play/blend batch may fail at play because the
track is not ready; the listener does not bypass the existing readiness checks.

Commands are transactionally claimed as `processing` before dispatch on
`Dispatchers.Main.immediate`. Both new and changed pending children are handled.
The resulting command status, `dj/ack/{push-id}` and `dj/status` are written
atomically. Ack shape:

```json
{"status":"done","dispatched":2,"message":"Commands dispatched.","at":1795939200000}
```

Errors use `status: "error"` with the count reached and an explanation.
`dj/status` includes `A` and `B` using `deckContext`, plus `active`, `crossfader`,
`master`, `blendActive`, `blendProgress` and `updatedAt` (device epoch milliseconds).
Status is a snapshot after each command, not a continuous stream.

Reconnects do not replay completed or claimed commands. If the app dies after
claiming a command, it may remain `processing` without an ack. Inspect current
state with a new status command; do not automatically retry non-idempotent actions.
If an acknowledgement write fails, previously dispatched effects are not rolled
back. This is not an exactly-once distributed execution guarantee.

The app process and playback service must be running and connected. This listener
cannot wake a force-stopped app or bypass Android background restrictions. It
returns an error for control commands if the playback backend is not ready.
Avoid simultaneously running AI autopilot and a remote mixing session.

## Sender setup (Muse)

Use Firebase Admin SDK on your trusted server with Application Default Credentials
or a service-account file stored outside the repo. Never put the service-account
key in the APK, chat, command payload or git. The Admin SDK has privileged access;
it does not need to impersonate the device UID.

```javascript
const { initializeApp, applicationDefault } = require('firebase-admin/app');
const { getDatabase } = require('firebase-admin/database');
initializeApp({
  credential: applicationDefault(),
  databaseURL: 'https://dj-control-ae747-default-rtdb.asia-southeast1.firebasedatabase.app'
});
const db = getDatabase();
const command = db.ref('dj/commands').push();
await command.set({ status: 'pending', op: 'status' });
// Observe dj/ack/<command.key> and dj/status for the result.
```

For REST, obtain a short-lived Google OAuth access token from the server's service
account with Firebase Database and userinfo.email scopes, and pass it as an
Authorization Bearer header. Never use the web API key as database authentication.
A Firebase custom token must be exchanged for an ID token before client REST use;
custom tokens are not directly usable database credentials.

Test `status`, then `open`, then `play`/`pause` with loaded tracks, before blending.
Retain acknowledgements for diagnostics and prune old commands from the sender.

References: [Android reads/writes and transactions](https://firebase.google.com/docs/database/android/read-and-write),
[security rules](https://firebase.google.com/docs/database/security),
[Admin initialization](https://firebase.google.com/docs/admin/setup),
[REST authentication](https://firebase.google.com/docs/database/rest/auth).


## Configured CI builds

Repository secrets `FIREBASE_API_KEY`, `FIREBASE_APP_ID`, `FIREBASE_DATABASE_URL`
and `FIREBASE_PROJECT_ID` can supply the same config. Manually dispatch the build
workflow with `firebase_enabled=true`. It fails if a required value is missing.
Normal push builds remain unconfigured. Build configuration is compiled into the
APK; server-side UID rules still restrict who can control the database.
