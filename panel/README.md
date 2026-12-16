# MHX PANEL — Android + Firebase Admin

A fresh Kotlin/Jetpack Compose Android project with Firebase Authentication/Firestore/Callable Functions,
a floating overlay, license tiers, OTA metadata, and a responsive web admin panel.

## Safety and deployment notes
- Root file operations are intentionally allowlisted to `/data/local/tmp/mhx-managed/` only.
- The app does not modify protected third-party app/game files, evade anti-cheat, or bypass platform protections.
- Android ID is an app-scoped device identifier, not an immutable hardware serial. Treat it as a best-effort device binding.
- Never put Firebase Admin SDK credentials or service-account JSON in the Android app or browser.
- Production use requires Firebase project configuration, App Check, HTTPS, Play signing, privacy disclosures, and security review.

## Project layout
- `android/` — Kotlin Android app (MVVM, Compose, overlay, libsu, installer)
- `functions/` — Firebase callable functions for license validation, free-key issuance, and admin operations
- `admin/` — single-page Firebase web admin
- `firestore.rules` — deny-by-default Firestore security rules
- `firestore.indexes.json` — indexes
- `firebase.json` — Firebase deployment config
- `docs/` — setup and schema

## Quick start
1. Create a Firebase project and enable Email/Password or Google Authentication.
2. Create Firestore and Storage; enable App Check for production.
3. Copy `android/app/google-services.json.example` to `android/app/google-services.json` after downloading your app config.
4. Copy `admin/firebase-config.example.js` to `admin/firebase-config.js` and enter your Firebase web config.
5. Set the Android package ID in Firebase to `com.mhx.panel`.
6. Deploy:
   ```bash
   npm --prefix functions install
   npm --prefix functions run build
   firebase deploy --only firestore:rules,firestore:indexes,functions,storage
   ```
7. Open `admin/index.html` through a local static server (not `file://`) and sign in with an account granted the `admin: true` custom claim.
8. Build Android:
   ```bash
   cd android
   ./gradlew assembleDebug
   ```

## First admin
Use Firebase Admin SDK from a trusted local environment to set the custom claim:
```js
await getAuth().setCustomUserClaims("FIREBASE_UID", { admin: true });
```
Never expose this operation in the public dashboard.

## Key flows
- `validateLicense` is a callable Cloud Function. It verifies key hash, expiration, status, and device binding.
- `issueFreeKey` requires a verified shortener callback token. Do not trust a client-side redirect as proof of completion.
- Admin actions are callable functions and require the `admin` custom claim.
- License tiers: `basic`, `medium`, `advance`.
- Admin/master keys can be configured with `master: true`, but still require an authenticated user and server-side authorization.

## Root managed-file utility
The `RootFileManager` only accepts paths beneath `/data/local/tmp/mhx-managed/`. Uploads are downloaded into app-private storage first, SHA-256 checked, then staged. Original file metadata is recorded for restore. Root commands use validated paths and shell quoting. Review the implementation and test on a spare rooted device before deployment.

## OTA
The app reads version metadata and downloads an APK from a trusted HTTPS URL. Android still requires the user to confirm installation. The app cannot silently install APKs on ordinary devices.
