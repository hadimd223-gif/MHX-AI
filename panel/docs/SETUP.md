# Setup checklist

1. Create Firebase project; enable Firestore, Storage, Authentication and Functions.
2. Configure Google sign-in SHA-1/SHA-256 fingerprints for Android if using Google provider.
3. Deploy rules before testing.
4. Set `SHORTENER_CALLBACK_SECRET` as a Functions secret. Integrate your shortener provider's signed callback; the sample rejects unverified claims.
5. Set custom claim `admin: true` for trusted admin accounts using Admin SDK.
6. Add Android SHA-256 signing certificate to Firebase App Check / Play Integrity configuration.
7. Copy Firebase config examples to real config files (ignored by git).
8. Test login, device binding, expiration, maintenance pause/resume, and overlay on API 26+.
9. Root utility requires a rooted test device with compatible `su`; test restore and interruption recovery before production.
10. Publish APK over HTTPS and use a valid SHA-256 checksum.

## Privacy
Disclose what device identifier is collected, why it is used, retention, deletion process, and how users can appeal a device reset. Do not collect IMEI, serial number, or other restricted hardware identifiers.
