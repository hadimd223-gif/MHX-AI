# Android app integration (com.mhx.ai)

This starter intentionally uses an in-app screen rather than injecting a floating window into another process.
Add a password/Continue/Confirm/Start flow inside your own app. After Confirm, show only a circular Start button.
On Start:
1. Download `file1` from the server.
2. Save it to the app's own files directory and apply it using your app's own logic.
3. Wait 15 seconds.
4. Download/apply `file2`.

The server's `/api/activate` endpoint accepts JSON:
`{"license":"PUB-...","device_id":"your-installation-id"}`

It returns payload metadata including `id`, `slot`, `filename`, and `destination`.
Fetch bytes from `/api/payload/<id>` only after activation. For production, add bearer tokens and signed, short-lived download URLs.

Use an app-generated random installation ID stored in Android Keystore-backed storage; do not use IMEI, serial number, or other hardware identifiers.
