MHX Loader  (floating box used by the generated modules)
Stand-alone Gradle project: nothing here touches the other apps. Needs internet: it checks the password on your server.
Build: GitHub Actions -> "Build MHX Loader" (.github/workflows/loader.yml)  ->  download artifact MHX-Loader-apk
Then upload that .apk in the admin page: MHX AI Backend -> "MHX Loader APK". It is bundled into every module you generate.

ROOT PASTE (same as MHX PANEL V5): OverlayService -> RootUtil.deployExact(): path ends with "/" or is a folder -> folder + file name,
otherwise the path itself is replaced. Temp file in the same folder, size check, chown/chmod/restorecon, mv -f, size+cmp verify.
Tries [admin path, /data/media/0 alias] x [su --mount-master, su -c, su -M, nsenter]. Old replaceFile() stays as fallback.
Root is requested when the box opens, and by the launcher screen (MainActivity: "Grant ROOT"). Log: /data/data/com.mhx.loader/files/last_error.txt
NOT compiled here (no Android SDK): build with GitHub Actions "Build MHX Loader".

MODULE PAGE + AUTO LOGIN (v3 module)
- Module "Open"/Action button (action.sh) or the MHX Loader app icon opens MainActivity: title = name set in admin, password box (typed once, saved with its expiry),
  and the admin-uploaded module ZIPs below, each with "Download & flash". Flashing = root: magisk --install-module / ksud module install / apd module install.
  After flashing a REBOOT button appears (asks for confirmation first). If auto flash fails the ZIP is saved in Download for a manual install.
- Floating box (OverlayService) has no password box any more: the saved password logs in by itself, START appears at once, START -> file1, then after <delay> s file2.
- Server: POST /api/ai/modules and GET /api/ai/module/<id> (password + phone id required; sha256 sent and checked). Generated loader modules are not listed there.
- Rebuild: loader APK (GitHub Actions "Build MHX Loader") -> upload in admin -> generate a NEW module (the old module zip has no action.sh).

HOME / FILES / PROFILE (v4)
- Bottom bar: Home | Files | Profile (far right).
- Files: categories come from admin -> MHX AI Backend -> "ফাইল লাইব্রেরি". Module category = ZIP only (needs module.prop), download flashes it with root.
  Files category = any file; download saves it to Download/MHX Panel/ (MediaStore on Android 10+, root copy on Android 8/9).
  ZIPs uploaded earlier in the old module manager card still show up as a built-in "Modules" category.
- Profile: Hardware ID, Support PIN, validity + days left, "Extend Validity" (copies "PIN + hardware id" message, opens Telegram), "Contact" (opens Telegram).
- Admin: "সাপোর্ট পিন / ইউজার খুঁজুন" finds a password by support PIN / hardware id / password / note, shows all its phones with their PINs, and "মেয়াদ বাড়ান" adds days.
  Telegram link is set in the same card (https://t.me/yourname or @yourname).
- Server: POST /api/ai/library, GET /api/ai/lib/<id>; admin: ai/lib/*, ai/settings, ai/find, ai/lic cmd=extend. Tested with the Flask test client.
