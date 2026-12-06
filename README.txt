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

--- NEW (v2) ---
* ✦ button: asks permissions once, then the assistant runs in the BACKGROUND (notification: 🎤 Speak / বাং-EN / Stop) and the app closes to home.
  Works even after you swipe the app away. Floating window is OFF by default: Profile > "Floating window".
* Mis-heard app names are matched by sound (e.g. "ইউটুব", "youtub" -> YouTube). Anything else ("YouTube-এ গিয়ে সার্চ বাটনে মোটু পাতলু সার্চ করো")
  is planned by the AI (server /api/agent) and executed step by step through the accessibility service.
* Mic in the chat: records, server /api/stt writes it in the spoken language (Bangla -> Bangla, English -> English, ...).
* Voice: built-in phone voice (no Gemini TTS), Male/Female in Profile, "Speak replies aloud" on/off. Listen buttons removed.
* Long-press copy works only on AI replies.
* Re-deploy server/ (server.py + index.html) as well as the APK.

--- NEW (v4) ---
* DEPLOY: upload the new server/server.py (everything is embedded in it). If you edit index.html/admin.html run `python embed.py` first.
  (The old server.py contained an outdated page - that is why the 30 Gemini voices were still showing.)
* + button (top-left): chat history. Each app start = new chat. Non-VIP chats are deleted 1 hour after the last message; VIP never.
* Voices: only Male / Female (Gemini TTS, env MALE_VOICE / FEMALE_VOICE to change the engine voice). Built-in phone voice is the fallback.
* Images: the AI refuses to create images; uploaded photos/screenshots are described in detail.
* ✦ = MHX voice assistant (say "MHX open YouTube", "MHX send message to Rahim saying ..."). Free 1 h/day, VIP unlimited.
* Screen share button: floating round bubble, tap and ask about your screen.
* Admin panel: grant/revoke VIP per user, see assistant usage, reset it.

--- NEW (v5) ---
* Female voice now really speaks as female: the voice saved on the account is used by the server (/api/tts) for every reply, also for the MHX assistant. Offline fallback voices are clearly male / female too.
* MHX wake word is tolerant: "এমএইচএক্স", "এম এইচ এক্স", "emhex", "em aitch ex", "mhs", split / mis-heard spellings all work. The microphone is NOT used during phone / WhatsApp calls.
* Questions ("MHX বাংলাদেশের জাতীয় মাছের নাম কি") open a floating answer window with a smooth animation; the answer is written softly while the chosen voice reads it.
* Chat text no longer flickers while it is being written (smooth typing, old messages are never redrawn).
* New adaptive app icon: the logo fills the whole icon, no white/black borders; round, squircle and square launchers all supported.
* Deploy: upload server/server.py again (index.html is embedded) and build the new APK.
