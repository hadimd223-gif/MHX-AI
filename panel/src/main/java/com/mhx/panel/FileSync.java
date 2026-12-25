package com.mhx.panel;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Downloads EVERY file the admin configured (your own files, Original files and the LOCATION files)
 * into a private cache folder when START is pressed. Later ON/OFF only copies from this local cache,
 * so pasting never depends on the network again.
 */
public final class FileSync {
    private FileSync() {}

    public interface Listener {
        void onProgress(int percent, String label, int index, int total);
        void onDone(int ok, int failed, String firstError);
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "mhxcache");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String key(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] b = md.digest(url.trim().getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Throwable t) { return String.valueOf(url.hashCode()); }
    }

    /** Local copy of a URL fetched at START, or null. */
    public static File cached(Context c, String url) {
        if (c == null || url == null || url.trim().isEmpty()) return null;
        File f = new File(dir(c), key(url) + ".bin");
        return (f.isFile() && f.length() > 0) ? f : null;
    }

    /** Original file name seen when the file was downloaded (Content-Disposition / URL). */
    public static String cachedName(Context c, String url) {
        try {
            File f = new File(dir(c), key(url) + ".name");
            if (!f.isFile()) return "";
            FileInputStream in = new FileInputStream(f);
            byte[] b = new byte[(int) f.length()];
            int n = in.read(b); in.close();
            return n > 0 ? new String(b, 0, n, "UTF-8").trim() : "";
        } catch (Throwable t) { return ""; }
    }

    private static void saveName(Context c, String url, String name) {
        try {
            FileOutputStream o = new FileOutputStream(new File(dir(c), key(url) + ".name"));
            o.write((name == null ? "" : name).getBytes("UTF-8")); o.close();
        } catch (Throwable ignored) {}
    }

    /** All distinct (label -> url) pairs the logged-in key can use. */
    public static Map<String, String> manifest() throws Exception {
        Map<String, String> m = new LinkedHashMap<String, String>();
        String sw = LegendNet.fetchNode("FIXAMODS_CONFIG/switches");
        if (sw == null) throw new Exception("No internet / server not reachable");
        if (sw.startsWith("[")) {
            JSONArray a = new JSONArray(sw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String label = o.optString("label", "File " + (i + 1));
                add(m, label + " (my file)", o.optString("url", ""));
                add(m, label + " (original)", o.optString("originalUrl", ""));
            }
        }
        Object[] r = LegendNet.post("/api/legend/home", new JSONObject(), true);
        if ((Integer) r[0] == 200) {
            JSONObject h = new JSONObject((String) r[1]);
            String ll = h.optString("location_label", "LOCATION");
            add(m, ll + " (my file)", h.optString("location_mod_url", ""));
            add(m, ll + " (original)", h.optString("location_original_url", ""));
        }
        return m;
    }

    private static void add(Map<String, String> m, String label, String url) {
        if (url == null) return;
        url = url.trim();
        if (url.isEmpty()) return;
        for (String u : m.values()) if (u.equals(url)) return;
        m.put(label, url);
    }

    /** Runs on a background thread; listener is called on the main thread. */
    public static void start(final Context ctx, final Listener l) {
        final Context app = ctx.getApplicationContext();
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() { @Override public void run() {
            int ok = 0, bad = 0;
            String firstErr = "";
            try {
                final Map<String, String> files = manifest();
                final int total = files.size();
                if (total == 0) {
                    post(ui, l, 100, "Nothing to download", 0, 0);
                    postDone(ui, l, 0, 0, "");
                    return;
                }
                int idx = 0;
                for (final Map.Entry<String, String> e : files.entrySet()) {
                    final int i = idx++;
                    final String label = e.getKey();
                    final String url = e.getValue();
                    post(ui, l, (int) (i * 100f / total), label, i, total);
                    File dst = new File(dir(app), key(url) + ".bin");
                    File tmp = new File(dir(app), key(url) + ".part");
                    if (dst.isFile() && dst.length() > 0 && unchanged(app, url)) { ok++; continue; }   // same file as last time: no new download
                    Fetcher.Result r = null;
                    for (int attempt = 0; attempt < 3; attempt++) {
                        final int fi = i;
                        r = Fetcher.download(url, tmp, new Fetcher.Progress() {
                            @Override public void on(long done, long tot) {
                                float f = tot > 0 ? Math.min(1f, done / (float) tot) : 0f;
                                post(ui, l, (int) ((fi + f) * 100f / total), label, fi, total);
                            }
                        });
                        if (r.ok) break;
                        try { Thread.sleep(800); } catch (Throwable ignored) {}
                    }
                    if (r != null && r.ok) {
                        if (dst.exists()) dst.delete();
                        if (tmp.renameTo(dst)) { saveName(app, url, r.name); saveMeta(app, url); ok++; }
                        else { bad++; if (firstErr.isEmpty()) firstErr = label + ": cannot save"; }
                    } else {
                        tmp.delete();
                        // an older copy (from a previous START) still works offline
                        if (dst.isFile() && dst.length() > 0) ok++;
                        else { bad++; if (firstErr.isEmpty()) firstErr = label + ": " + (r == null ? "failed" : r.error); }
                    }
                }
                post(ui, l, 100, "Done", total, total);
            } catch (Throwable t) {
                bad++;
                firstErr = String.valueOf(t.getMessage());
            }
            postDone(ui, l, ok, bad, firstErr);
        } }).start();
    }

    /**
     * Post-login gate: every file the admin marked "Mandatory Download" must be downloaded, SHA-256 verified and stored in the
     * root-protected store (obfuscated blob name). Retries 3x per file; any failure is reported through onDone (caller blocks entry).
     * Files that are already stored and still valid are not downloaded again.
     */
    public static void startMandatory(final Context ctx, final Listener l) {
        final Context app = ctx.getApplicationContext();
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() { @Override public void run() {
            int ok = 0, bad = 0;
            String firstErr = "";
            try {
                post(ui, l, 0, "Checking required files…", 0, 0);
                JSONObject sync = SecureStore.fetchSync(app);
                if (sync == null) throw new Exception("No internet / server not reachable");
                final java.util.List<SecureStore.Item> list = SecureStore.required(sync);
                final int total = list.size();
                if (total == 0) { post(ui, l, 100, "Nothing to download", 0, 0); postDone(ui, l, 0, 0, ""); return; }
                final float[] frac = new float[total];
                final java.util.concurrent.atomic.AtomicInteger okC = new java.util.concurrent.atomic.AtomicInteger();
                final java.util.concurrent.atomic.AtomicInteger badC = new java.util.concurrent.atomic.AtomicInteger();
                final String[] first = {""};
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(3, total));   // 3 files at once
                java.util.List<java.util.concurrent.Future<?>> fs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
                for (int i = 0; i < total; i++) {
                    final int fi = i;
                    fs.add(pool.submit(new Runnable() { @Override public void run() {
                        SecureStore.Item it = list.get(fi);
                        String err = ensure(app, it, new Fetcher.Progress() {
                            @Override public void on(long dn, long tot) {
                                frac[fi] = tot > 0 ? Math.min(1f, dn / (float) tot) : 0f;
                                report(ui, l, frac, okC.get() + badC.get(), total);
                            }
                        });
                        frac[fi] = 1f;
                        if (err == null) okC.incrementAndGet();
                        else { badC.incrementAndGet(); synchronized (first) { if (first[0].isEmpty()) first[0] = "Required file " + (fi + 1) + ": " + err; } }
                        report(ui, l, frac, okC.get() + badC.get(), total);
                    } }));
                }
                for (java.util.concurrent.Future<?> f : fs) { try { f.get(); } catch (Throwable ignored) { } }
                pool.shutdown();
                ok = okC.get(); bad = badC.get(); firstErr = first[0];
                post(ui, l, 100, "Done", total, total);
            } catch (Throwable t) {
                bad++;
                firstErr = String.valueOf(t.getMessage());
            }
            postDone(ui, l, ok, bad, firstErr);
        } }).start();
    }

    private static void report(Handler ui, Listener l, float[] frac, int done, int total) {
        float sum = 0f;
        for (float f : frac) sum += f;
        post(ui, l, (int) (sum * 100f / total), "Downloading " + Math.min(done + 1, total) + "/" + total, Math.min(done, total - 1), total);
    }

    /* ---- change detection: HEAD request (ETag / Last-Modified / length) saved next to the cached file ---- */
    private static String[] head(String url) {
        try {
            String u = Fetcher.normalize(url);
            if (u == null) return null;
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            c.setRequestMethod("HEAD");
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(6000); c.setReadTimeout(6000);
            c.setRequestProperty("User-Agent", "MHX-Panel");
            int code = c.getResponseCode();
            if (code >= 400) return null;
            String e = c.getHeaderField("ETag"), m = c.getHeaderField("Last-Modified");
            return new String[]{e == null ? "" : e, m == null ? "" : m, String.valueOf(c.getContentLengthLong())};
        } catch (Throwable t) { return null; }
    }

    private static void saveMeta(Context c, String url) {
        String[] h = head(url);
        if (h == null) return;
        try {
            FileOutputStream o = new FileOutputStream(new File(dir(c), key(url) + ".meta"));
            o.write((h[0] + "\n" + h[1] + "\n" + h[2]).getBytes("UTF-8")); o.close();
        } catch (Throwable ignored) { }
    }

    private static boolean unchanged(Context c, String url) {
        try {
            File mf = new File(dir(c), key(url) + ".meta");
            if (!mf.isFile()) return false;
            FileInputStream in = new FileInputStream(mf);
            byte[] b = new byte[(int) mf.length()];
            int n = in.read(b); in.close();
            String[] saved = new String(b, 0, Math.max(0, n), "UTF-8").split("\n", -1);
            if (saved.length < 3) return false;
            String[] now = head(url);
            if (now == null) return true;                                   // offline / HEAD refused: keep the file we have
            if (!saved[0].isEmpty() || !now[0].isEmpty()) return saved[0].equals(now[0]);
            if (!saved[1].isEmpty() || !now[1].isEmpty()) return saved[1].equals(now[1]) && saved[2].equals(now[2]);
            return !saved[2].isEmpty() && !"-1".equals(saved[2]) && saved[2].equals(now[2]);
        } catch (Throwable t) { return false; }
    }

    /** Makes sure the item is in the protected store (downloads + verifies when needed). null = ready, else the error. Blocking. */
    public static String ensure(Context app, SecureStore.Item it, Fetcher.Progress cb) {
        if (SecureStore.blobValid(it)) return null;
        File tmp = new File(dir(app), "dl_" + System.nanoTime() + ".part");
        String err = "download failed";
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                String url = LegendNet.base() + it.url + "?t=" + java.net.URLEncoder.encode(LegendNet.token(), "UTF-8");
                Fetcher.Result r = Fetcher.download(url, tmp, cb);
                if (r.ok) {
                    String e = SecureStore.storeBlob(it, tmp);          // SHA-256 check -> root:root 600 -> re-verify
                    if (e == null) { tmp.delete(); return null; }
                    err = e;
                } else err = r.error;
            } catch (Throwable t) { err = String.valueOf(t.getMessage()); }
            tmp.delete();
            try { Thread.sleep(800); } catch (Throwable ignored) {}
        }
        return err;
    }

    private static void post(Handler ui, final Listener l, final int p, final String label, final int i, final int t) {
        if (l == null) return;
        ui.post(new Runnable() { @Override public void run() { l.onProgress(Math.max(0, Math.min(100, p)), label, i, t); } });
    }

    private static void postDone(Handler ui, final Listener l, final int ok, final int bad, final String err) {
        if (l == null) return;
        ui.post(new Runnable() { @Override public void run() { l.onDone(ok, bad, err); } });
    }
}
