package com.mhx.panel;

import android.content.Context;
import android.util.Base64;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Root-managed storage for the files the admin publishes ("MHX Panel" namespace).
 *
 *  - Lives under /data/adb/mhxpanel (fallback /data/local/tmp/.mhxpanel), NEVER on /sdcard, so normal file managers cannot see it.
 *  - Every payload is stored as store/blob_<hash>.bin (hash = sha256(alias + sha256 of the content)); the real file name is never sent
 *    by the server and never written to the phone. alias -> blob mapping + sha256 live in a root-only index.json.
 *  - After every write: chown root:root, chmod 600 (dirs 700), chattr +i where the file system supports it, then the SHA-256 is verified again.
 *  - Dynamic buttons: snapshot of the old target -> copy blob to target_path (owner/mode kept) -> SHA-256 verify.
 *  - A session manifest (session/manifest.json) records every path that was modified; STOP restores all of them to the backed-up originals.
 *
 * NOTE: a user who has root can still read/modify these files (root bypasses permissions and chattr can be removed).
 * Treat the storage as obfuscation + tamper-evidence, not as secrecy: SHA-256 is re-checked before every use and, for really sensitive
 * payloads, the file itself should additionally be encrypted by the admin before upload.
 *
 * All methods block (root commands) -> call them from a background thread.
 */
public final class SecureStore {
    private SecureStore() {}
    static final String TAG = "MHXStore";
    private static final String[] ROOTS = {"/data/adb/mhxpanel", "/data/local/tmp/.mhxpanel"};
    private static String root = null;
    private static boolean sessionActive = false;           // true after START until STOP: hooks record every write
    private static JSONObject manifest = null;              // {"started":bool,"t":ms,"items":[{path,existed,bk,sha,own,mode,ref,t}]}
    public static volatile String lastLog = "";

    /* ───────────── data from /api/panel/sync ───────────── */
    public static final class Item {
        public String id = "", alias = "", sha = "", url = "";
        public long size;
        static Item from(JSONObject o) {
            Item i = new Item();
            i.id = o.optString("id", o.optString("file_id", ""));
            i.alias = o.optString("alias", "");
            i.sha = o.optString("checksum_sha256", "").toLowerCase(java.util.Locale.US);
            i.url = o.optString("url", "");
            i.size = o.optLong("size", 0);
            return i;
        }
    }

    public static final class Dyn {
        public int id;
        public String label = "", target = "", backup = "";
        public Item file = new Item();
        public boolean applyOnStart;          // ticked button: pasted when START is pressed
    }

    public static List<Item> required(JSONObject sync) {
        List<Item> out = new ArrayList<Item>();
        JSONArray a = sync == null ? null : sync.optJSONArray("required_downloads");
        if (a != null) for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) out.add(Item.from(o)); }
        return out;
    }

    public static List<Dyn> dynamic(JSONObject sync) {
        List<Dyn> out = new ArrayList<Dyn>();
        JSONArray a = sync == null ? null : sync.optJSONArray("dynamic_buttons");
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Dyn d = new Dyn();
            d.id = o.optInt("id");
            d.label = o.optString("label", "");
            d.target = o.optString("target_path", "");
            d.backup = o.optString("backup_path", "bk_" + d.id);
            d.file = Item.from(o);
            d.applyOnStart = o.optBoolean("apply_on_start", false);
            out.add(d);
        }
        return out;
    }

    /** package opened after the START paste (admin: START setting), "" when not set */
    public static String startApp(JSONObject sync) {
        JSONObject st = sync == null ? null : sync.optJSONObject("start");
        if (st == null || !st.optBoolean("open_after_paste", true)) return "";
        String p = st.optString("target_app", "").trim();
        return p.matches("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$") ? p : "";
    }

    /** floating-window RESTORE category settings (enabled, category, label, button_text, target_app) or null */
    public static JSONObject restoreCfg(JSONObject sync) {
        JSONObject r = sync == null ? null : sync.optJSONObject("restore");
        return (r != null && r.optBoolean("enabled")) ? r : null;
    }

    /** Fresh sync from the server; falls back to the copy cached at login. */
    public static JSONObject fetchSync(Context c) {
        try {
            LegendNet.init(c);
            Object[] r = LegendNet.post("/api/panel/sync", new JSONObject(), true);
            if ((Integer) r[0] == 200) {
                JSONObject j = new JSONObject((String) r[1]);
                LegendNet.cacheSync(j);
                return j;
            }
        } catch (Throwable t) { Log.w(TAG, "sync fetch failed: " + t); }
        return LegendNet.cachedSync();
    }

    /* ───────────── root helpers ───────────── */
    private static String q(String s) { return RootUtil.q(s); }

    private static void remountRw(String path) { FastRoot.run(RootUtil.remountCmd(path), 20000L); }

    private static String sha256(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) md.update(b, 0, n);
            return hex(md.digest());
        } catch (Throwable t) { return ""; }
    }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static String sha256str(String s) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"))); } catch (Throwable t) { return String.valueOf(s.hashCode()); }
    }

    /** value of the first "KEY=" line in a script output */
    private static String val(String out, String key) {
        for (String l : out.split("\\r?\\n")) { String t = l.trim(); if (t.startsWith(key + "=")) return t.substring(key.length() + 1).trim(); }
        return "";
    }

    static synchronized String root() {
        if (root != null) return root;
        for (String r : ROOTS) {
            RootUtil.Res x = FastRoot.run("R=" + q(r) + "; mkdir -p \"$R/store\" \"$R/backup\" \"$R/session\" && chown 0:0 \"$R\" \"$R/store\" \"$R/backup\" \"$R/session\" "
                    + "&& chmod 700 \"$R\" \"$R/store\" \"$R/backup\" \"$R/session\" && [ -d \"$R/store\" ] && echo READY", 20000L);
            if (x.out.contains("READY")) { root = r; Log.i(TAG, "storage dir ready: " + r + " (root:root 0700)"); return root; }
        }
        Log.e(TAG, "cannot create the root storage directory");
        return null;
    }

    /** Android shared-storage aliases -> the real path root sees in every mount namespace. */
    static String norm(String p) {
        if (p == null) return "";
        p = p.trim();
        if (p.startsWith("/sdcard/")) return "/data/media/0/" + p.substring(8);
        if (p.startsWith("/storage/emulated/0/")) return "/data/media/0/" + p.substring(20);
        return p;
    }

    private static String blobPath(String alias, String sha) {
        return root() + "/store/blob_" + sha256str(alias + ":" + sha).substring(0, 24) + ".bin";
    }

    /** write text into a root-only file (atomic: tmp + mv) */
    private static boolean writeRoot(String path, String content) {
        String b64 = Base64.encodeToString(content.getBytes(java.nio.charset.Charset.forName("UTF-8")), Base64.NO_WRAP);
        RootUtil.Res r = FastRoot.run("f=" + q(path) + "; echo " + q(b64) + " | base64 -d > \"$f.tmp\" && chown 0:0 \"$f.tmp\" && chmod 600 \"$f.tmp\" && mv -f \"$f.tmp\" \"$f\" && echo OK", 20000L);
        return r.out.contains("OK");
    }

    private static String readRoot(String path) {
        RootUtil.Res r = FastRoot.run("cat " + q(path) + " 2>/dev/null", 20000L);
        return r.out == null ? "" : r.out;
    }

    private static JSONObject index() {
        try { String s = readRoot(root() + "/index.json").trim(); if (!s.isEmpty()) return new JSONObject(s); } catch (Throwable ignored) {}
        return new JSONObject();
    }

    /* ───────────── mandatory blobs ───────────── */
    /** true when the blob exists, is root:root 600 and its SHA-256 still matches. */
    public static boolean blobValid(Item it) {
        if (root() == null || it.alias.isEmpty() || it.sha.isEmpty()) return false;
        String b = blobPath(it.alias, it.sha);
        RootUtil.Res r = FastRoot.run("b=" + q(b) + "; [ -f \"$b\" ] && { echo H=$(sha256sum \"$b\" | cut -d' ' -f1); echo M=$(stat -c %a:%u:%g \"$b\"); }", 60000L);
        boolean ok = it.sha.equals(val(r.out, "H")) && "600:0:0".equals(val(r.out, "M"));
        Log.i(TAG, "check blob alias=" + it.alias + " -> " + (ok ? "VALID" : "MISSING/INVALID"));
        return ok;
    }

    /** tmp (app cache, downloaded) -> verified -> protected blob. Returns null on success, else the error. */
    public static String storeBlob(Item it, File tmp) {
        if (root() == null) return "root storage not available (is root granted?)";
        String got = sha256(tmp);
        if (!got.equals(it.sha)) return "SHA-256 mismatch (download corrupted)";
        String b = blobPath(it.alias, it.sha);
        RootUtil.Res r = FastRoot.run("b=" + q(b) + "; chattr -i \"$b\" 2>/dev/null; rm -f \"$b.tmp\"; "
                + "cat " + q(tmp.getAbsolutePath()) + " > \"$b.tmp\" && chown 0:0 \"$b.tmp\" && chmod 600 \"$b.tmp\" && mv -f \"$b.tmp\" \"$b\"; "
                + "chattr +i \"$b\" 2>/dev/null; echo CA=$?; sync; "
                + "echo H=$(sha256sum \"$b\" | cut -d' ' -f1); echo M=$(stat -c %a:%u:%g \"$b\"); echo SZ=$(stat -c %s \"$b\")", 120000L);
        if (!it.sha.equals(val(r.out, "H"))) return "stored copy failed the SHA-256 check";
        if (!"600:0:0".equals(val(r.out, "M"))) return "permissions not applied (" + val(r.out, "M") + ")";
        Log.i(TAG, "stored blob alias=" + it.alias + " perms=" + val(r.out, "M") + " immutable=" + ("0".equals(val(r.out, "CA")) ? "yes" : "n/a") + " sha256=OK");
        synchronized (SecureStore.class) {
            try {
                JSONObject idx = index();
                JSONObject e = new JSONObject();
                e.put("blob", b.substring(b.lastIndexOf('/') + 1)); e.put("sha256", it.sha); e.put("size", it.size); e.put("t", System.currentTimeMillis());
                idx.put(it.alias, e);
                if (!writeRoot(root() + "/index.json", idx.toString())) return "index could not be written";
            } catch (Throwable t) { return "index error: " + t; }
        }
        return null;
    }

    /* ───────────── session manifest ───────────── */
    private static JSONObject mf() {
        if (manifest != null) return manifest;
        try { String s = readRoot(root() + "/session/manifest.json").trim(); if (!s.isEmpty()) manifest = new JSONObject(s); } catch (Throwable ignored) {}
        if (manifest == null) {
            manifest = new JSONObject();
            try { manifest.put("started", false); manifest.put("items", new JSONArray()); } catch (Throwable ignored) {}
        }
        return manifest;
    }

    private static void saveMf() {
        try { if (!writeRoot(root() + "/session/manifest.json", mf().toString())) Log.e(TAG, "manifest write failed"); } catch (Throwable t) { Log.e(TAG, "manifest: " + t); }
    }

    private static JSONObject find(String path) {
        JSONArray a = mf().optJSONArray("items");
        if (a != null) for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && path.equals(o.optString("path"))) return o; }
        return null;
    }

    /** Snapshot of `path` (once per session: the FIRST copy is the real original). Returns null on success, else the error. */
    private static String snapshot(String path, String ref) {
        path = norm(path);
        if (root() == null) return "root storage not available";
        if (find(path) != null) return null;
        String bk = root() + "/backup/" + ref.replaceAll("[^A-Za-z0-9_-]", "_") + "__" + sha256str(path).substring(0, 10) + ".bak";
        remountRw(path);
        RootUtil.Res r = FastRoot.run("f=" + q(path) + "; b=" + q(bk) + "; "
                + "if [ -e \"$f\" ] && [ ! -f \"$f\" ]; then echo ERR=notfile; elif [ -e \"$f\" ]; then "
                + "chattr -i \"$f\" 2>/dev/null; chattr -i \"$b\" 2>/dev/null; "
                + "cat \"$f\" > \"$b\" && chown 0:0 \"$b\" && chmod 600 \"$b\"; echo EX=1; echo OWN=$(stat -c %u:%g \"$f\"); echo MODE=$(stat -c %a \"$f\"); "
                + "cmp -s \"$f\" \"$b\"; echo CMP=$?; echo HB=$(sha256sum \"$b\" | cut -d' ' -f1); else echo EX=0; fi", 300000L);
        if (!val(r.out, "ERR").isEmpty()) return "target is not a regular file: " + path;
        try {
            JSONObject o = new JSONObject();
            o.put("path", path); o.put("ref", ref); o.put("t", System.currentTimeMillis());
            boolean ex = "1".equals(val(r.out, "EX"));
            o.put("existed", ex);
            if (ex) {
                String cmp = val(r.out, "CMP");
                if (val(r.out, "HB").isEmpty() || !(cmp.equals("0") || cmp.equals("127"))) return "backup verification failed for " + path;
                o.put("bk", bk); o.put("sha", val(r.out, "HB")); o.put("own", val(r.out, "OWN")); o.put("mode", val(r.out, "MODE"));
            }
            mf().getJSONArray("items").put(o);
            saveMf();
            Log.i(TAG, "SNAPSHOT " + (ex ? "saved ref=" + ref : "none (new file)") + " path=" + path);
            return null;
        } catch (Throwable t) { return "manifest error: " + t; }
    }

    /** Called by the paste engine right before it writes/deletes `path` — only records while a session is active. */
    public static void beforeWrite(String path) {
        if (!sessionActive || path == null || !path.startsWith("/")) return;
        path = norm(path);
        synchronized (SecureStore.class) {
            try { String e = snapshot(path, "auto"); if (e != null) Log.e(TAG, "snapshot failed: " + e); } catch (Throwable t) { Log.e(TAG, "beforeWrite: " + t); }
        }
    }

    /** START: adopt pre-Start dynamic-button changes, first undo a crashed earlier session. Returns a short status line. */
    public static synchronized String beginSession() {
        if (root() == null) return "root storage not available";
        JSONObject m = mf();
        String note = "";
        if (m.optBoolean("started") && m.optJSONArray("items") != null && m.optJSONArray("items").length() > 0) {
            String s = restoreAll();                       // previous run never pressed STOP -> put everything back first
            note = " (previous session recovered: " + s + ")";
        }
        try { mf().put("started", true); mf().put("t", System.currentTimeMillis()); } catch (Throwable ignored) {}
        saveMf();
        sessionActive = true;
        Log.i(TAG, "SESSION started, tracked=" + mf().optJSONArray("items").length() + note);
        return "session started" + note;
    }

    public static boolean isActive() { return sessionActive; }

    /** number of paths currently tracked for the Stop restore (no root call: last known state) */
    public static synchronized int trackedCount() {
        try { return manifest == null || manifest.optJSONArray("items") == null ? 0 : manifest.optJSONArray("items").length(); } catch (Throwable t) { return 0; }
    }

    /** STOP: restore every file/path modified since START to its backed-up original. Returns "ok/total". */
    public static synchronized String restoreAll() {
        sessionActive = false;
        if (root() == null) return "root storage not available";
        JSONObject m = mf();
        JSONArray items = m.optJSONArray("items");
        int total = items == null ? 0 : items.length(), ok = 0;
        JSONArray left = new JSONArray();
        for (int i = total - 1; i >= 0; i--) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            String path = o.optString("path");
            boolean good;
            if (o.optBoolean("existed")) {
                String own = o.optString("own"), mode = o.optString("mode"), bk = o.optString("bk"), sha = o.optString("sha");
                remountRw(path);
                RootUtil.Res r = FastRoot.run("f=" + q(path) + "; b=" + q(bk) + "; t=\"$f.mhxrst\"; chattr -i \"$f\" 2>/dev/null; rm -f \"$t\"; "
                        + "cat \"$b\" > \"$t\" && { [ -z " + q(own) + " ] || chown " + q(own) + " \"$t\"; [ -z " + q(mode) + " ] || chmod " + q(mode) + " \"$t\"; mv -f \"$t\" \"$f\"; }; "
                        + "restorecon \"$f\" >/dev/null 2>&1; rm -f \"$f.mhxnew\" \"$t\"; sync; echo H=$(sha256sum \"$f\" | cut -d' ' -f1)", 300000L);
                good = sha.equals(val(r.out, "H"));
                if (good) FastRoot.run("chattr -i " + q(bk) + " 2>/dev/null; rm -f " + q(bk), 20000L);
            } else {
                RootUtil.Res r = FastRoot.run("f=" + q(path) + "; chattr -i \"$f\" 2>/dev/null; rm -f \"$f\" \"$f.mhxnew\" \"$f.mhxrst\"; [ -e \"$f\" ] && echo STILL=1 || echo GONE=1", 60000L);
                good = r.out.contains("GONE=1");
            }
            Log.i(TAG, "RESTORE " + (good ? "OK  " : "FAIL") + " path=" + path + (o.optBoolean("existed") ? " (original put back, sha256 verified)" : " (created file removed)"));
            if (good) ok++; else left.put(o);
        }
        try { m.put("items", left); m.put("started", left.length() > 0 && m.optBoolean("started")); } catch (Throwable ignored) {}
        if (left.length() == 0) { m.remove("started"); }
        saveMf();
        lastLog = "restored " + ok + "/" + total;
        Log.i(TAG, "SESSION stopped: " + lastLog);
        return ok + "/" + total;
    }

    /* ───────────── admin ZIP (saved once in the root store, used on every START) ───────────── */
    private static String zipDir() { return root() + "/zip"; }

    /** true when a ZIP of this admin version is already saved in the root store. */
    public static boolean zipStaged(int version) {
        if (root() == null) return false;
        RootUtil.Res r = FastRoot.run("z=" + q(zipDir() + "/admin.zip") + "; [ -f \"$z\" ] && echo EX=1; cat " + q(zipDir() + "/meta.json") + " 2>/dev/null", 20000L);
        if (!"1".equals(val(r.out, "EX"))) return false;
        try { return new JSONObject(r.out.substring(r.out.indexOf('{'))).optInt("ver", -1) == version; } catch (Throwable t) { return false; }
    }

    /** the picked ZIP (app cache copy) -> /data/adb/mhxpanel/zip/admin.zip : root:root 600, immutable, SHA-256 verified. null = ok */
    public static synchronized String storeZip(File src, int version) {
        if (root() == null) return "root storage not available (is root granted?)";
        String sha = sha256(src);
        if (sha.isEmpty()) return "ZIP could not be read";
        String z = zipDir() + "/admin.zip";
        RootUtil.Res r = FastRoot.run("D=" + q(zipDir()) + "; mkdir -p \"$D\" && chown 0:0 \"$D\" && chmod 700 \"$D\"; z=" + q(z) + "; chattr -i \"$z\" 2>/dev/null; rm -f \"$z.tmp\"; "
                + "cat " + q(src.getAbsolutePath()) + " > \"$z.tmp\" && chown 0:0 \"$z.tmp\" && chmod 600 \"$z.tmp\" && mv -f \"$z.tmp\" \"$z\"; "
                + "chattr +i \"$z\" 2>/dev/null; sync; echo H=$(sha256sum \"$z\" | cut -d' ' -f1); echo M=$(stat -c %a:%u:%g \"$z\")", 600000L);
        if (!sha.equals(val(r.out, "H"))) return "saved copy failed the SHA-256 check";
        try {
            JSONObject m = new JSONObject();
            m.put("ver", version); m.put("sha256", sha); m.put("size", src.length()); m.put("t", System.currentTimeMillis());
            if (!writeRoot(zipDir() + "/meta.json", m.toString())) return "ZIP info could not be written";
        } catch (Throwable t) { return "ZIP info error: " + t; }
        Log.i(TAG, "admin ZIP saved perms=" + val(r.out, "M") + " sha256=OK");
        return null;
    }

    /** root store -> an app-private file (for extraction). The SHA-256 is checked against the one saved at store time. null = ok */
    public static synchronized String exportZip(File dst) {
        if (root() == null) return "root storage not available";
        String want = "";
        try { String s = readRoot(zipDir() + "/meta.json"); want = new JSONObject(s.substring(s.indexOf('{'))).optString("sha256", ""); } catch (Throwable ignored) {}
        if (want.isEmpty()) return "saved ZIP not found — choose the ZIP again";
        RootUtil.Res r = FastRoot.run("d=" + q(dst.getAbsolutePath()) + "; rm -f \"$d\"; cat " + q(zipDir() + "/admin.zip") + " > \"$d\" && chown " + android.os.Process.myUid() + ":" + android.os.Process.myUid()
                + " \"$d\" && chmod 600 \"$d\"; echo H=$(sha256sum \"$d\" | cut -d' ' -f1)", 600000L);
        if (!want.equals(val(r.out, "H"))) { dst.delete(); return "saved ZIP is damaged — choose the ZIP again"; }
        return null;
    }

    /** /data/data/<pkg> (or /data/user/0/<pkg>) as root sees it; null when the app is not installed */
    public static String appDataDir(String pkg) {
        if (pkg == null || !pkg.matches("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")) return null;
        RootUtil.Res r = FastRoot.run("for d in /data/data/" + pkg + " /data/user/0/" + pkg + "; do [ -d \"$d\" ] && { echo DIR=$d; break; }; done", 20000L);
        String d = val(r.out, "DIR");
        return d.isEmpty() ? null : d;
    }

    /** Replaces `target` with the content of `src` (an app-private file): snapshot first (Stop restores it), owner/mode of the old file kept, SHA-256 verified. null = ok */
    public static synchronized String putFile(File src, String target, String ref) {
        if (root() == null) return "root storage not available (is root granted?)";
        final String t = norm(target);
        String sha = sha256(src);
        if (sha.isEmpty()) return "extracted file could not be read";
        String err = snapshot(t, ref);
        if (err != null) return err;
        remountRw(t);
        RootUtil.Res r = FastRoot.run("s=" + q(src.getAbsolutePath()) + "; d=" + q(t) + "; p=$(dirname \"$d\"); [ -d \"$p\" ] || mkdir -p \"$p\"; chattr -i \"$d\" 2>/dev/null; "
                + "o=$(stat -c %u:%g \"$d\" 2>/dev/null); [ -z \"$o\" ] && o=$(stat -c %u:%g \"$p\" 2>/dev/null); m=$(stat -c %a \"$d\" 2>/dev/null); [ -z \"$m\" ] && m=660; "
                + "n=\"$d.mhxnew\"; rm -f \"$n\"; cat \"$s\" > \"$n\" && { [ -z \"$o\" ] || chown \"$o\" \"$n\"; chmod \"$m\" \"$n\"; mv -f \"$n\" \"$d\"; }; "
                + "restorecon \"$d\" >/dev/null 2>&1; rm -f \"$n\"; sync; echo H=$(sha256sum \"$d\" | cut -d' ' -f1)", 600000L);
        if (!sha.equals(val(r.out, "H"))) { Log.e(TAG, "PUT FAIL path=" + t + " out=" + r.out); return "could not replace " + t; }
        Log.i(TAG, "PUT OK ref=" + ref + " target=" + t + " sha256=OK");
        return null;
    }

    /* ───────────── dynamic button ───────────── */
    /** Applies the button's blob to target_path (snapshot first, owner/mode kept, SHA-256 verified). null = success. */
    public static synchronized String applyDynamic(Dyn d) {
        if (root() == null) return "root storage not available (is root granted?)";
        final String target = norm(d.target);
        String err = snapshot(target, d.backup.isEmpty() ? "bk_" + d.id : d.backup);
        if (err != null) return err;
        String b = blobPath(d.file.alias, d.file.sha);
        remountRw(target);
        // blob -> temp file next to the target -> SHA-256 of the TEMP copy must match -> owner/mode like the old file -> atomic mv
        RootUtil.Res r = FastRoot.run("b=" + q(b) + "; d=" + q(target) + "; w=" + q(d.file.sha) + "; p=$(dirname \"$d\"); mkdir -p \"$p\"; chattr -i \"$d\" 2>/dev/null; "
                + "o=$(stat -c %u:%g \"$d\" 2>/dev/null); [ -z \"$o\" ] && o=$(stat -c %u:%g \"$p\" 2>/dev/null); "
                + "m=$(stat -c %a \"$d\" 2>/dev/null); [ -z \"$m\" ] && m=660; t=\"$d.mhxnew\"; rm -f \"$t\"; "
                + "if [ ! -f \"$b\" ]; then echo ERR=noblob; else cat \"$b\" > \"$t\"; h=$(sha256sum \"$t\" | cut -d' ' -f1); "
                + "if [ \"$h\" = \"$w\" ]; then [ -z \"$o\" ] || chown \"$o\" \"$t\"; chmod \"$m\" \"$t\"; mv -f \"$t\" \"$d\"; restorecon \"$d\" >/dev/null 2>&1; echo H=$(sha256sum \"$d\" | cut -d' ' -f1); "
                + "else rm -f \"$t\"; echo ERR=badblob; fi; fi", 300000L);
        if (!val(r.out, "ERR").isEmpty()) return "badblob".equals(val(r.out, "ERR")) ? "stored file failed the SHA-256 check (re-download needed)" : "file is not downloaded yet";
        if (!d.file.sha.equals(val(r.out, "H"))) { Log.e(TAG, "APPLY FAIL path=" + target + " out=" + r.out); return "could not write " + target; }
        Log.i(TAG, "APPLY OK button=" + d.id + " target=" + target + " sha256=OK");
        return null;
    }
}
