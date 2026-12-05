1) app/src/main/res/values/strings.xml  ->  change server_url to your server address
   desktop/config.json                  ->  same address in serverUrl
2) Upload this whole folder to a GitHub repo
3) Actions tab -> "Build Android APK" / "Build Desktop" -> Run workflow
4) When finished, download the APK / .exe / .dmg / .AppImage from Artifacts
Server files are in server/ (run them on your own hosting; not needed on GitHub)

FLOATING VOICE ASSISTANT (Android)
- In the app tap the sparkle button in the message bar. It walks you through:
  Display over other apps -> Microphone/Notifications -> Accessibility (turn ON "MHX AI").
  If the Accessibility switch is greyed out: Settings > Apps > MHX AI > menu > "Allow restricted settings".
- A floating bubble appears. Tap it, tap the mic, and say e.g.:
  "YouTube" / "open WhatsApp" / "exit" / "go back" / "scroll down" / "tap Subscribe"
  "send message to 01712345678 saying I will be late"  (WhatsApp, falls back to SMS)
  "send sms to 01712345678 saying hello"  /  "call 01712345678"
  "play lofi music on YouTube"
  Bangla works too (switch EN/বাং in the panel): "ইউটিউব", "হোয়াটসঅ্যাপে ঢোকো", "বের হও"
- Anything that is not a phone command is answered by the AI. "Screen: on" lets it see your screen (Android 11+).
- Long-press the bubble or tap ✕ to stop.
