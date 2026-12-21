package com.mhx.loader;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;

/**
 * Pure ROOT helper. Koi Shizuku / virtual / direct paste nahi.
 * Replace = temp file likh ke mv (owner + permission + SELinux copy), phir size + bytes verify.
 */
public class RootUtil {

    public static class Res {
        public int code = -1;
        public String out = "";
    }

    public static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** Root shell. mode 0 = plain, 1 = --mount-master, 2 = -M, 3 = nsenter into PID 1's mount namespace. */
    private static String[] args(int mode, String cmd) {
        switch (mode) {
            case 1: return new String[]{"su", "--mount-master", "-c", cmd};
            case 2: return new String[]{"su", "-M", "-c", cmd};
            case 3: return new String[]{"su", "-c", "nsenter --mount=/proc/1/ns/mnt -- sh -c " + q(cmd)};
            default: return new String[]{"su", "-c", cmd};
        }
    }

    /** Which root mode can really write into this folder (tested on the real folder). */
    private static final java.util.Map<String, Integer> MODE = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
    public static volatile int curMode = 0;

    public static int modeFor(String dir) {
        String d = dir == null ? "/" : dir;
        Integer c = MODE.get(d);
        if (c != null) return c.intValue();
        int pick = 0;
        for (int m = 0; m <= 3; m++) {
            Res r = suMode(m, "mkdir -p " + q(d) + " 2>/dev/null; touch " + q(d + "/.mhxprobe") + " 2>/dev/null && rm -f " + q(d + "/.mhxprobe") + " && echo MHX_OK", 20000L);
            if (r.out.contains("MHX_OK")) { pick = m; break; }
        }
        MODE.put(d, Integer.valueOf(pick));
        return pick;
    }

    public static Res su(String cmd, long timeoutMs) { return suMode(curMode, cmd, timeoutMs); }

    public static Res suMode(int mode, String cmd, long timeoutMs) {
        final Res res = new Res();
        try {
            ProcessBuilder pb = new ProcessBuilder(args(mode, cmd));
            pb.redirectErrorStream(true);
            final Process p = pb.start();
            try { p.getOutputStream().close(); } catch (Throwable ignored) {}

            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    BufferedReader br = null;
                    try {
                        br = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                        String line;
                        while ((line = br.readLine()) != null) {
                            synchronized (sb) {
                                if (sb.length() < 4000) sb.append(line).append('\n');
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        try { if (br != null) br.close(); } catch (Throwable ignored) {}
                    }
                }
            });
            reader.start();

            long end = System.currentTimeMillis() + timeoutMs;
            boolean done = false;
            while (System.currentTimeMillis() < end) {
                try {
                    res.code = p.exitValue();
                    done = true;
                    break;
                } catch (IllegalThreadStateException notYet) {
                    try { Thread.sleep(5); } catch (InterruptedException ie) { break; }
                }
            }
            if (!done) {
                try { p.destroy(); } catch (Throwable ignored) {}
                res.code = -1;
            }
            try { reader.join(800); } catch (Throwable ignored) {}
            synchronized (sb) {
                res.out = sb.toString().trim();
            }
        } catch (Throwable e) {
            res.code = -1;
        }
        return res;
    }

    public static boolean hasRoot() {
        return su("id", 20000L).out.contains("uid=0");
    }

    public static void forceStop(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return;
        su("am force-stop " + q(pkg.trim()), 15000L);
    }

    public static long size(String path) {
        Res r = su("stat -c %s " + q(path) + " 2>/dev/null || wc -c < " + q(path), 15000L);
        try {
            for (String l : r.out.split("\\r?\\n")) {
                String t = l.trim();
                if (t.matches("\\d{1,18}")) return Long.parseLong(t);
            }
        } catch (Throwable ignored) {}
        return -1L;
    }

    public static boolean exists(String path) {
        return su("[ -f " + q(path) + " ] && echo ZX_YES", 15000L).out.contains("ZX_YES");
    }

    public static boolean remove(String path) {
        su("chattr -i " + q(path) + " 2>/dev/null; rm -f " + q(path) + "; sync", 30000L);
        return !exists(path);
    }

    public static void removeDir(String path) {
        su("rm -rf " + q(path), 60000L);
    }

    // /sdcard ya /storage/emulated/0 ka raw (FUSE bypass) path
    private static String rawPath(String p) {
        if (p.startsWith("/sdcard/")) return "/data/media/0/" + p.substring(8);
        if (p.startsWith("/storage/emulated/0/")) return "/data/media/0/" + p.substring(20);
        return null;
    }

    // size + bytes dono match hone chahiye
    public static boolean verify(String src, String dst, long want) {
        for (int i = 0; i < 3; i++) {
            Res r = su("s=$(stat -c %s " + q(dst) + " 2>/dev/null); echo SZ=$s; cmp -s "
                    + q(src) + " " + q(dst) + "; echo CMP=$?", 300000L);
            long sz = -1L;
            int cmp = -1;
            for (String l : r.out.split("\\r?\\n")) {
                String t = l.trim();
                if (t.startsWith("SZ=")) {
                    String v = t.substring(3).trim();
                    if (v.matches("\\d{1,18}")) sz = Long.parseLong(v);
                } else if (t.startsWith("CMP=")) {
                    try { cmp = Integer.parseInt(t.substring(4).trim()); } catch (Throwable ignored) {}
                }
            }
            // cmp 127 = cmp tool nahi mila: tab sirf size dekhte hain
            if (sz == want && (cmp == 0 || cmp == 127)) return true;
            try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
        }
        return false;
    }

    /** Read-only partition ho to rw remount (sirf tab jab ro ho). */
    public static void remountRw(String path) {
        String cmd = "P=" + q(path) + "; while [ ! -e \"$P\" ] && [ \"$P\" != / ] && [ -n \"$P\" ]; do P=$(dirname \"$P\"); done; "
                + "M=; O=; while read a b c d e; do bb=\"${b%/}/\"; case \"$P/\" in \"$bb\"*) "
                + "if [ ${#b} -ge ${#M} ]; then M=$b; O=$d; fi;; esac; done < /proc/mounts; "
                + "case \",$O,\" in *,ro,*) mount -o remount,rw \"$M\" 2>/dev/null || mount -o remount,rw / 2>/dev/null;; esac";
        su(cmd, 20000L);
    }

    private static boolean replaceOne(String src, String dst, long want) {
        remountRw(dst);
        String s = q(src);
        String d = q(dst);
        String t = q(dst + ".zxtmp");

        // Method 1: temp likho -> owner/perm copy -> mv (purani file pura replace)
        String m1 =
                "s=" + s + "; d=" + d + "; t=" + t + "; p=$(dirname \"$d\"); mkdir -p \"$p\"; "
                        + "chattr -i \"$d\" 2>/dev/null; "
                        + "o=$(stat -c %u:%g \"$d\" 2>/dev/null); [ -z \"$o\" ] && o=$(stat -c %u:%g \"$p\" 2>/dev/null); "
                        + "m=$(stat -c %a \"$d\" 2>/dev/null); [ -z \"$m\" ] && m=660; "
                        + "rm -f \"$t\"; "
                        + "cat \"$s\" > \"$t\" && { "
                        + "[ -z \"$o\" ] || chown \"$o\" \"$t\" 2>/dev/null; "
                        + "chmod \"$m\" \"$t\" 2>/dev/null; "
                        + "mv -f \"$t\" \"$d\"; }; "
                        + "restorecon \"$d\" >/dev/null 2>&1; sync";
        su(m1, 300000L);
        if (verify(src, dst, want)) {
            su("rm -f " + t, 15000L);
            return true;
        }

        // Method 2: seedha purani file ke andar overwrite
        su("chattr -i " + d + " 2>/dev/null; cat " + s + " > " + d + "; sync", 300000L);
        if (verify(src, dst, want)) {
            su("rm -f " + t, 15000L);
            return true;
        }

        // Method 3: dd
        su("dd if=" + s + " of=" + d + " bs=1048576 2>/dev/null; sync", 300000L);
        if (verify(src, dst, want)) {
            su("rm -f " + t, 15000L);
            return true;
        }

        // Method 4: delete karke cp
        su("rm -f " + d + "; cp -f " + s + " " + d + "; sync", 300000L);
        boolean ok = verify(src, dst, want);
        su("rm -f " + t, 15000L);
        return ok;
    }


    // ═══════════ EXACT DEPLOY (same as MHX PANEL V5 "File-1 Root.deploy") ═══════════
    // Source bytes are pasted AS-IS at the admin path, as ONE file:
    //   path ends with "/"        -> folder + name
    //   path is an existing folder -> folder + name
    //   anything else              -> the path itself is the file and gets replaced
    // Temp file in the same folder -> size check -> chown/chmod/restorecon -> mv -f -> size + cmp verify.

    public static volatile String lastError = "";
    public static volatile String lastTarget = "";

    private static String exactScript(String src, String target, String name, long size) {
        StringBuilder b = new StringBuilder();
        b.append("set -eu\n");
        b.append("T=").append(q(target)).append("\n");
        b.append("N=").append(q(name)).append("\n");
        b.append("S=").append(q(src)).append("\n");
        b.append("EXPECTED=").append(q(String.valueOf(size))).append("\n");
        b.append("case \"$T\" in\n");
        b.append("  */) D=\"${T%/}\"; [ -n \"$D\" ] || D=/; F=\"$D/$N\" ;;\n");
        b.append("  *) if [ -d \"$T\" ]; then D=\"$T\"; F=\"$D/$N\"; else F=\"$T\"; D=\"${F%/*}\"; if [ \"$D\" = \"$F\" ]; then D=/; fi; fi ;;\n");
        b.append("esac\n");
        b.append("[ -n \"$D\" ] || D=/\n");
        b.append("mkdir -p \"$D\" || { echo 'MKDIR_FAILED'; exit 11; }\n");
        b.append("if [ -d \"$F\" ]; then echo 'TARGET_IS_DIRECTORY'; exit 17; fi\n");
        b.append("TMP=\"$D/.mhx-${F##*/}.tmp-$$\"\n");
        b.append("cleanup() { rm -f \"$TMP\"; }\n");
        b.append("trap cleanup EXIT\n");
        b.append("[ -r \"$S\" ] || { echo 'SOURCE_NOT_READABLE'; exit 12; }\n");
        b.append("cat \"$S\" > \"$TMP\" || { echo 'WRITE_FAILED'; exit 12; }\n");
        b.append("ACTUAL=$(wc -c < \"$TMP\" | tr -d ' ')\n");
        b.append("[ \"$ACTUAL\" = \"$EXPECTED\" ] || { echo 'SIZE_MISMATCH'; exit 13; }\n");
        b.append("chattr -i \"$F\" 2>/dev/null || true\n");
        b.append("chmod 0644 \"$TMP\" 2>/dev/null || true\n");
        b.append("OWNER=$(stat -c %u:%g \"$F\" 2>/dev/null || stat -c %u:%g \"$D\" 2>/dev/null || true)\n");
        b.append("[ -z \"$OWNER\" ] || chown \"$OWNER\" \"$TMP\" 2>/dev/null || true\n");
        b.append("if command -v restorecon >/dev/null 2>&1; then restorecon \"$TMP\" 2>/dev/null || true; fi\n");
        b.append("mv -f \"$TMP\" \"$F\" || { echo 'REPLACE_FAILED'; exit 15; }\n");
        b.append("[ ! -e \"$TMP\" ] || { echo 'REPLACE_FAILED'; exit 15; }\n");
        b.append("[ ! -d \"$F\" ] || { echo 'TARGET_IS_DIRECTORY'; exit 17; }\n");
        b.append("if command -v restorecon >/dev/null 2>&1; then restorecon \"$F\" 2>/dev/null || true; fi\n");
        b.append("FINAL=$(wc -c < \"$F\" | tr -d ' ')\n");
        b.append("if [ \"$FINAL\" != \"$EXPECTED\" ]; then echo 'FINAL_VERIFY_FAILED'; exit 16; fi\n");
        b.append("if command -v cmp >/dev/null 2>&1; then cmp -s \"$S\" \"$F\" || { echo 'FINAL_VERIFY_FAILED'; exit 16; }; fi\n");
        b.append("echo \"MHX_DEPLOY_OK:$F\"\n");
        return b.toString();
    }

    private static String aliasReal(String t) {
        String[] aliases = {"/sdcard", "/storage/emulated/0", "/storage/self/primary", "/mnt/sdcard"};
        for (String pre : aliases) {
            if (t.equals(pre) || t.startsWith(pre + "/")) return "/data/media/0" + t.substring(pre.length());
        }
        return null;
    }

    private static String safeName(String raw) {
        if (raw == null) return null;
        String n = raw.trim();
        if (n.isEmpty() || ".".equals(n) || "..".equals(n) || n.length() > 255) return null;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < 32 || c == 127 || c == '/' || c == '\\') return null;
        }
        return n;
    }

    /** Pastes src exactly at target (+ name). Tries [target, /data/media/0 alias] x root modes [--mount-master, su -c, su -M, nsenter]. */
    public static boolean deployExact(String src, String target, String rawName) {
        lastError = ""; lastTarget = "";
        File sf = new File(src);
        long want = sf.length();
        if (!sf.isFile() || want <= 0L) { lastError = "source file is empty"; return false; }
        if (target == null || !target.startsWith("/") || target.length() > 400) { lastError = "target must be an absolute path"; return false; }
        for (int i = 0; i < target.length(); i++) if (target.charAt(i) < 32) { lastError = "bad path"; return false; }
        String name = safeName(rawName);
        if (name == null) { lastError = "invalid target file name"; return false; }
        try { sf.setReadable(true, false); } catch (Throwable ignored) {}

        java.util.List<String> paths = new java.util.ArrayList<String>();
        paths.add(target);
        String rp = aliasReal(target);
        if (rp != null && !rp.equals(target)) paths.add(rp);
        int[] modes = {1, 0, 2, 3};
        String last = "root could not paste the file";
        for (String path : paths) {
            String script = exactScript(sf.getAbsolutePath(), path, name, want);
            for (int m : modes) {
                Res r = suMode(m, script, 300000L);
                int at = r.out.indexOf("MHX_DEPLOY_OK:");
                if (r.code == 0 && at >= 0) {
                    lastTarget = r.out.substring(at + 14).split("\\r?\\n")[0].trim();
                    return true;
                }
                if (r.out.contains("MKDIR_FAILED")) last = "cannot create/access folder: " + path;
                else if (r.out.contains("WRITE_FAILED") || r.out.contains("SOURCE_NOT_READABLE")) last = "root shell cannot read/write the file";
                else if (r.out.contains("SIZE_MISMATCH")) last = "copied size does not match";
                else if (r.out.contains("REPLACE_FAILED")) last = "cannot replace old file: " + path;
                else if (r.out.contains("FINAL_VERIFY_FAILED")) last = "verify failed after replace";
                else if (r.out.contains("TARGET_IS_DIRECTORY")) last = "destination is a folder, not a file";
                else last = "paste failed (" + path + ", mode " + m + "): " + (r.out.isEmpty() ? "no output / root denied" : r.out);
            }
        }
        lastError = last;
        return false;
    }

    /** dst becomes an exact copy of src. Tries every root mode, and the raw /data/media path, until bytes match. */
    public static boolean replaceFile(String src, String dst) {
        File sf = new File(src);
        if (!sf.isFile() || sf.length() <= 0) return false;
        long want = sf.length();
        try { sf.setReadable(true, false); } catch (Throwable ignored) {}
        String parent = dst.contains("/") ? dst.substring(0, dst.lastIndexOf('/')) : "/";
        String raw = rawPath(dst);
        int first = modeFor(parent);
        int[] order = new int[]{first, 0, 1, 2, 3};
        for (int pass = 0; pass < 2; pass++) {
            for (int m : order) {
                int old = curMode;
                curMode = m;
                try {
                    if (replaceOne(src, dst, want)) return true;
                    if (raw != null && replaceOne(src, raw, want)) return true;
                } finally { curMode = old; }
            }
            try { Thread.sleep(600L); } catch (InterruptedException ignored) {}
        }
        return false;
    }

    /** Backup file (root-owned ho sakti hai) ko wapas original jagah rakhta hai. */
    public static boolean restoreFile(String bk, String dst) {
        long want = size(bk);
        if (want <= 0) return false;
        if (replaceOne(bk, dst, want)) return true;
        String raw = rawPath(dst);
        return raw != null && replaceOne(bk, raw, want);
    }

    public static boolean backupFile(String dst, String bk) {
        su("mkdir -p \"$(dirname " + q(bk) + ")\"; cat " + q(dst) + " > " + q(bk) + "; sync", 300000L);
        long a = size(dst);
        long b = size(bk);
        return a >= 0 && a == b;
    }
}
