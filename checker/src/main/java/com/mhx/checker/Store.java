package com.mhx.checker;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;
import java.io.*;
import java.util.List;

/** Save folder. Files are created by the app itself (not by root), so they behave like normal files. */
class Store {
    static final File DIR = new File(Environment.getExternalStorageDirectory(), "MHX Checker");

    static boolean ready(Context c) {
        String pkg = c.getPackageName();
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) Watch.su("appops set --uid " + pkg + " MANAGE_EXTERNAL_STORAGE allow");
            return Environment.isExternalStorageManager();
        }
        String perm = "android.permission.WRITE_EXTERNAL_STORAGE";
        if (c.checkSelfPermission(perm) != 0) Watch.su("pm grant " + pkg + " " + perm);
        return c.checkSelfPermission(perm) == 0;
    }

    static String safe(String n) {
        n = n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_");
        return n.isEmpty() || n.equals(".") || n.equals("..") ? "_" : n;
    }

    static File unique(File f) {
        File r = f;
        for (int i = 2; r.exists(); i++) r = new File(f.getParentFile(), i + "_" + f.getName());
        return r;
    }

    static void pipe(InputStream in, File to) throws IOException {
        to.getParentFile().mkdirs();
        try (OutputStream o = new FileOutputStream(to)) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        }
    }

    static void scan(Context c, File f) { MediaScannerConnection.scanFile(c, new String[]{f.getAbsolutePath()}, null, null); }

    /** Root only reads; the app writes. */
    static boolean rootCopy(Context c, String from, File to) {
        for (String[] cmd : new String[][]{{"su", "-mm"}, {"su"}}) {
            try {
                Process p = new ProcessBuilder(cmd).redirectError(new File("/dev/null")).start();
                try (Writer w = new OutputStreamWriter(p.getOutputStream())) { w.write("cat " + Watch.q(from) + "; exit $?\n"); }
                try (InputStream in = p.getInputStream()) { pipe(in, to); }
                if (p.waitFor() == 0) { scan(c, to); return true; }
            } catch (Exception ignored) {}
            to.delete();
        }
        return false;
    }

    /** One time: rebuild files that the old version saved as root, so they can be copied / moved / deleted. */
    static synchronized void repair(Context c) {
        android.content.SharedPreferences pref = c.getSharedPreferences("store", 0);
        if (pref.getBoolean("repaired", false) || !ready(c)) return;
        String old = "/data/media/0/.mhx_old_" + Watch.stamp();
        List<String> moved = Watch.su("[ -d " + Watch.q(Watch.OUT) + " ] && mv " + Watch.q(Watch.OUT) + " " + Watch.q(old) + " && echo y");
        if (moved != null && !moved.isEmpty()) {
            List<String> files = Watch.su("find " + Watch.q(old) + " -type f");
            boolean all = files != null;
            if (files != null) for (String f : files) all &= rootCopy(c, f, new File(DIR, f.substring(old.length() + 1)));
            if (all) Watch.su("rm -rf " + Watch.q(old));   // on any failure the old folder is kept
        }
        pref.edit().putBoolean("repaired", true).apply();
    }
}
