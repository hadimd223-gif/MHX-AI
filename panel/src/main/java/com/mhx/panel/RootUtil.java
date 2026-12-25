package com.mhx.panel;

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
        SecureStore.beforeWrite(path);
        return removeNoHook(path);
    }

    private static boolean removeNoHook(String path) {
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
    public static void remountRw(String path) { su(remountCmd(path), 20000L); }

    public static String remountCmd(String path) {
        String cmd = "P=" + q(path) + "; while [ ! -e \"$P\" ] && [ \"$P\" != / ] && [ -n \"$P\" ]; do P=$(dirname \"$P\"); done; "
                + "M=; O=; while read a b c d e; do bb=\"${b%/}/\"; case \"$P/\" in \"$bb\"*) "
                + "if [ ${#b} -ge ${#M} ]; then M=$b; O=$d; fi;; esac; done < /proc/mounts; "
                + "case \",$O,\" in *,ro,*) mount -o remount,rw \"$M\" 2>/dev/null || mount -o remount,rw / 2>/dev/null;; esac";
        return cmd;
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

    /** dst becomes an exact copy of src. Tries every root mode, and the raw /data/media path, until bytes match. */
    public static boolean replaceFile(String src, String dst) {
        SecureStore.beforeWrite(dst);          // START..STOP session: remember the original so STOP can restore it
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

    /** SHA-256 of a file as seen by root ("" when unreadable). */
    public static String sha256(String path) {
        Res r = su("sha256sum " + q(path) + " 2>/dev/null | cut -d' ' -f1", 120000L);
        String o = r.out == null ? "" : r.out.trim();
        return o.matches("[0-9a-f]{64}") ? o : "";
    }

    public static boolean backupFile(String dst, String bk) {
        su("mkdir -p \"$(dirname " + q(bk) + ")\"; cat " + q(dst) + " > " + q(bk) + "; sync", 300000L);
        long a = size(dst);
        long b = size(bk);
        return a >= 0 && a == b;
    }
}
