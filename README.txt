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

--- NEW (v6) ---
* 🔊 button under every AI reply: tap it and the WHOLE reply is read aloud (tap again to stop). Automatic replies read the whole answer too.
* Profile > Voice: Male / Female + two sliders "ছেলের কণ্ঠ" / "মেয়ের কণ্ঠ" (মোটা <-> চিকন). Drag, tap ▶ to preview, then press Save:
  from then on EVERY reply (chat, 🔊 button, floating assistant) uses that voice and thickness. The setting is stored on the account.
* The always-listening "MHX ..." wake-word assistant is REMOVED. Only the floating bubble is left (✦ button in the message bar).
  Tap the bubble -> panel opens and the mic starts. Panel: বাং/EN, 🔊 voice on/off, 👁 screen on/off, ✕ close.
  Notification button "🎤 Speak" also starts one listening round.
* Stronger phone control (Bangla / English / mixed, mistakes are tolerated):
  - any app, any step: "ইউটিউবে গিয়ে মোটু পাতলু সার্চ করো", "২ নম্বর ভিডিও চালু করো", "ইনস্টাগ্রামে ইনবক্সে গিয়ে রাহিমকে লিখো ..." (AI planner, up to 20 steps, several steps per request)
  - instant commands: ইউটিউব শর্টস / ইনস্টাগ্রাম রিলস, পরের ভিডিও, স্ক্রল, ভলিউম বাড়াও/কমাও/৫০%/মিউট, নোটিফিকেশন, লক করো,
    ফোন বন্ধ করো (opens the power menu and presses Power off), "ফোন আনলক ১০২০" / "unlock 1020" (PIN pad only).
* Deploy: upload server/server.py again (index.html is embedded) and build the new APK.
* Needs: Accessibility ON, "Display over other apps", Microphone. Unlock works only for a PIN (not pattern / fingerprint) and only while the
  assistant can hear you (bubble or the notification "🎤 Speak" button).

--- NEW (v7) ---
* Mic button next to Send removed (chat voice-typing is gone; the floating assistant is unchanged).
* APK UPDATE: Admin panel (/admin) > "APK আপডেট": pick any .apk from your phone, give a version (1, 2, 4, 4.1 ...), upload.
  Users on an older version see "আপডেট অ্যাভেলেবেল" + "আপডেট নাও" when they open the app; the button downloads and opens the installer.
  Several versions can be kept; any one can be made "latest" or deleted. Optional: forced update.
* GITHUB AUTO BUILD: Admin panel > "GitHub থেকে অটো APK বিল্ড": save username / repository / branch / access token (changeable any time),
  then just pick the project ZIP -> files go to GitHub (only changed files) -> Actions builds the APK ->
  press "বিল্ড করা APK প্রকাশ করুন" and the built APK becomes the update for all users.
  Put the version (e.g. 7) next to the ZIP: it is written into app/build.gradle so the app knows its own version.
* Builds are now signed with ONE fixed key (app/mhx.keystore). Everyone must uninstall the old app ONCE and install this build;
  from then on every update installs over the old app and keeps the data.
* Deploy: upload server/server.py again (admin.html + index.html are embedded). Needs a GitHub token with "repo" + "workflow" scope.

--- NEW (v8) ---
* Voice reply latency fixed: the AI now starts speaking each finished sentence the moment it is ready while still
  streaming the answer, instead of waiting for the whole reply to finish. Replies should start being spoken almost
  immediately after they start appearing, not minutes later.
* The Accessibility permission screen now shows a real, detailed description of what the voice assistant does
  (open apps, tap/scroll/type, send WhatsApp/SMS, call, lock/unlock, multi-step actions) instead of placeholder text.
* Deploy: upload server/server.py again (admin.html + index.html are embedded) and rebuild the APK.
