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

--- NEW (v9) ---
* UPDATE POPUP FIXED. Cause: the popup box was placed after the script in index.html, so the update check crashed and never showed anything.
  Now: whenever a newer APK than the installed one is uploaded in Admin > "APK আপডেট", the app shows
  "নতুন আপডেট অ্যাভেলেবেল" + a box with the text you wrote in "এই আপডেটে কী করা হয়েছে" + the "আপডেট নাও" button.
  The button downloads the APK and opens the installer. It is checked when the app opens, when you come back to it, and every 5 minutes.
  Apps older than v7 cannot install by themselves: they get the same popup with a link to copy and open in the browser (one-time manual update).
  IMPORTANT: the installed build must have a LOWER version than the uploaded one (this build is "9": upload the next APK as 10, 11 ...).
* VOICE: the first sentences were lost because they were sent to the speaker before it was started. Fixed (start first, feed after; the app also buffers early sentences).
  At every full stop / danda the voice now waits exactly 1 second, then reads the next sentence. The next sentences are downloaded while the current one plays,
  and the silence the TTS engine adds at the start/end of each clip is trimmed on the server, so the pause is really 1 s.
* DEVICE LOCK-IN: at the first login the phone's hardware id (ANDROID_ID, stable across uninstall/reinstall because all builds use the same key) is saved on the account.
  After deleting and re-installing the app, it logs into the same ID automatically. "Log out" in the profile removes the link on purpose.
* ADMIN ACCESS: Profile > VIP (after VIP is active) > new "Admin Access" box. Enter the server's ADMIN_PASSWORD -> red ADMIN badge + red avatar ring
  + "Admin Panel খুলুন" button. 5 wrong tries lock it for 10 minutes. Requires the ADMIN_PASSWORD environment variable on the server.
* Deploy: upload server/server.py again (admin.html + index.html are embedded) and rebuild the APK (MainActivity.kt and Speaker.kt changed).

--- NEW (v10) ---
* Profile > Preset instructions: now ONE slim bar showing only the instruction names; tap it to open the list, tick the ones you like, press Save.
  The instruction text written in Admin is no longer shown to users.
* Voice: pause after a full stop / danda is now 50 ms (was 1 s) and speech is a bit faster.
* NEW ANDROID APP: keyboard/  ->  "MHX Keyboard" (Bangla + English only)
  - ✦ AI button / ⋯ > AI: say what to write ("write a polite reply: I'll be late") and the answer is typed into the message box. Then press the app's own Send.
  - 🎤 Mic: in the English keyboard, Bangla speech is written in English letters ("আমি খাবার খাবো" -> "Ami khabar khabo"); in the Bangla keyboard speech is written in Bangla.
  - ⋯ menu: Settings, AI, Theme (6 themes), Sound on/off, language, switch keyboard.
  - Soft iPhone-like key sounds (made in code) + light vibration.
  - Setup: open the app -> Enable -> Select -> Allow microphone -> log in with your MHX AI ID + key.
  - GitHub Actions now builds 2 APKs: "MHX-AI-android-apk" and "MHX-Keyboard-apk".
* DEPLOY: upload the new server/server.py (adds /api/kbd/ai and /api/kbd/stt).

--- NEW (v11, keyboard) ---
* Google-style vector icons (mic on the RIGHT, 3-dot menu on the LEFT, AI sparkle, backspace, shift, enter, emoji) - no emoji icons.
* Mic fixed: records WAV directly (works on every phone). In AI mode you can SPEAK to the AI and it types the answer into the message box.
* Keyboard has its own login token (/api/kbd/login) so logging in on the website/app never breaks the keyboard. Settings has a "Test AI connection" button.
* Louder iPhone-style tap sounds on the MEDIA volume, vibration removed.
* Added: number row, long-press letter -> digit/symbol, emoji panel, clipboard history, select all/copy/cut/paste, one-handed mode,
  auto-capital, double-space = full stop, hold backspace to repeat, swipe on space bar to move the cursor.
* DEPLOY server.py again (new /api/kbd/login) and rebuild the keyboard APK.

--- NEW (v12) ---
* Under every finished AI reply: Copy (whole reply), Listen, Like, Dislike, Regenerate (last reply only).
* Long-press selection copies only what you select (selection can no longer jump across replies).
* VIP only: when the AI writes code it names each file (```python:main.py). The app shows a download button per file
  and one ZIP button for several files / "zip" / "project" / "apk" requests. Files are saved to Downloads/MHX AI.
  Normal users get the code in chat only and are told file/zip delivery is VIP. (APK = the AI gives the full project + GitHub Actions workflow; it cannot compile.)
* Like/Dislike are sent to /api/feedback (stored in db["feedback"], last 300).
* DEPLOY: upload the new server/server.py (index.html is already embedded) AND build the new APK (clipboard + Downloads save need the app update).

--- NEW (v13) : MHX GLORY BOT (new Android app, module glory/) ---
* New app "MHX GLORY BOT" (package com.mhx.glory). GitHub Actions now builds 3 APKs: MHX-AI, MHX-Keyboard and MHX-GLORY-BOT.
* The engine is the Python code from MHX_GLORY.zip (glory/src/main/python/: main.py, br_engine.py ...). Python 3.11 + every module it needs
  (aiohttp, httpx, requests, pycryptodome, protobuf, protobuf-decoder, blackboxprotobuf, colorama, google-play-scraper) is bundled INSIDE the APK
  with Chaquopy at build time -> nothing to install on the phone, START works at once.
* Automatic account creation is REMOVED (zx_reg.py is a stub). Users add their own Guest UID + Password with the red account button (top of the console).
* Console first shows "ENTER YOUR GUILD UID". Type the Guild UID in the command box and press send -> the bots of the chosen plan (4 / 8 / 12 = 1 / 2 / 3 squads) start at once.
  Other commands: stop, restart, clear, status, help.
* Background: foreground service + wake lock, keeps running when the app is closed (button BG:ON/OFF). Notification has a Stop button.
* Floating window: round button at the top right of the app -> a round bubble appears over every app (needs "Display over other apps"); tap it for a small live console.
* Access: first screen asks for an Access Key. "Get Key" -> /glorykey (shortener) -> 24 h key (GLR-...). VIP button -> VIP Key (GVIP-...) from /gloryvipkey -> 24 h VIP.
  Normal users: 4 bots only (8 and 12 are locked). VIP users: 4 / 8 / 12.
* ADMIN panel > Shortener: two new fields "GLORY BOT Access Key" and "GLORY BOT VIP Key" (put the shown destination links into your shortener). Same anti-bypass rules as before.
  Extra: POST /api/admin/glory/key {vip:true|false, hours:24} (header X-Admin) makes a key by hand for testing.
* DEPLOY: upload the new server/server.py (glory.html + shortener pages are embedded; run `python embed.py` after editing any html). Then build the APKs.
* Also fixed: /shortener and /vipkey pages were not embedded in server.py (asset() now falls back to the file on disk and embed.py includes them).

--- NEW (v14) ---
* GLORY BOT: the guest-account generator (zx_reg.py) is back. The user only types the Guild UID in the command box and sends it:
  guest accounts are generated with the NAME + BIO + REGION set in Admin > Glory Bot, set up (bio, banner, guild join) and the bots start.
  Own accounts added with the red button are used only when there are enough of them for the chosen plan (4 / 8 / 12).
  Accounts made earlier with the same name are reused on restart.
* Key copy: the key shown after the shortener is copied automatically; when the user comes back to the app it is pasted into the Key box.
* ADMIN > Glory Bot: make a Key / VIP Key for ANY time (hours or days), with your own password text (or auto) and how many people can use it.
  The time runs from the moment the user confirms the key. Keys can be deleted (the users who used it are logged out).
* ADMIN panel redesigned as a tile menu (one tile per existing system + one new tile "Glory Bot"): Dashboard, User ID, VIP Key, Public Key, Presets,
  Shortener, APK Update, GitHub Build, Users, VIP List, Glory Bot. The Glory shortener links moved from Shortener to the Glory Bot tile.
* DEPLOY: upload server/server.py and rebuild the APKs (glory module: Py.kt / MainActivity.kt changed).

--- NEW (v15) : GLORY BOT background fix ---
* Battery optimisation exemption is now asked at EVERY start until it is allowed (Android "Doze" cuts the network of apps that are not exempt, which is why the bots stopped
  in the background). The BG button shows "ON ⚠" while the exemption is missing.
* If Android kills the app process while the bots run, the foreground service restarts and starts the same guild again by itself (stopped only by STOP / notification Stop).
* Polling moved off the main thread, Wi-Fi lock added next to the wake lock.
* Also on Xiaomi / Oppo / Vivo / Samsung: allow "Autostart" and set Battery to "No restrictions" for MHX GLORY BOT in the phone settings.

--- NEW (v16) ---
* GLORY BOT floating window: crash fixes. The overlay no longer crashes when you tap it inside a game
  (screen size is read live, panel/bubble are clamped on-screen, every overlay/poll callback is guarded, rotation handled).
  If Android kills the app while a game is running, the service comes back and puts the bubble back by itself.
* UPDATE SYSTEM for ALL apps (MHX AI, GLORY BOT, Keyboard): Admin > APK Update > choose the app, upload the APK + version.
  Users on an older version get "নতুন আপডেট এসেছে" + your notes. "বাধ্যতামূলক" = they cannot continue without updating.
  "পুরাতন ভার্সন বন্ধ করুন": set a minimum version - everything below it is blocked until updated.
* GITHUB: Admin > GitHub: the version you type is written into app, glory and keyboard (versionName/versionCode) + VERSION.txt,
  so all three APKs are built as that same version. Actions > Run workflow also has a "version" box.
* Deploy: upload server/server.py (admin.html embedded) and rebuild the APKs. Uninstall NOT needed (same signing key).
