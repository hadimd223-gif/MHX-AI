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

    /** Result of one file (or of building the file list). */
    public enum Status {
        OK(0), CACHED(1), ERR_MANIFEST(10), ERR_DOWNLOAD(11), ERR_EMPTY(12), ERR_SIZE(13), ERR_CHECKSUM(14), ERR_SAVE(15);

        public final int code;
        Status(int code) { this.code = code; }
        public boolean success() { return this == OK || this == CACHED; }
    }

    /** Pass this to start() to also receive a status per file, on the main thread. */
    public interface StatusListener extends Listener {
        void onStatus(String label, String url, Status status, String detail);
    }

    /** Expected values are optional: size -1 and sha256 "" mean the server did not send them. */
    private static final class Item {
        final String label, url, sha256;
        final long size;
        Item(String label, String url, long size, String sha256) {
            this.label = label;
            this.url = url;
            this.size = size;
            this.sha256 = sha256;
        }
    }

    private static final Object SYNC_LOCK = new Object();

    private static File staging(Context c) {
        File d = new File(dir(c), "staging");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally { in.close(); }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static Status verify(File f, long size, String sha) {
        if (!f.isFile() || f.length() == 0) return Status.ERR_EMPTY;
        if (size >= 0 && f.length() != size) return Status.ERR_SIZE;
        try {
            if (!sha.isEmpty() && !sha256(f).equalsIgnoreCase(sha)) return Status.ERR_CHECKSUM;
        } catch (Throwable t) { return Status.ERR_CHECKSUM; }
        return Status.OK;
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
        for (Item i : items(null)) m.put(i.label, i.url);
        return m;
    }

    /** "problems" receives a message if the category button list could not be loaded. */
    private static List<Item> items(List<String> problems) throws Exception {
        Map<String, Item> m = new LinkedHashMap<String, Item>();
        String sw = LegendNet.fetchNode("FIXAMODS_CONFIG/switches");
        if (sw == null) throw new Exception("No internet / server not reachable");
        if (sw.startsWith("[")) {
            JSONArray a = new JSONArray(sw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String label = o.optString("label", "File " + (i + 1));
                add(m, label + " (my file)", o, "url", "size", "sha256");
                add(m, label + " (original)", o, "originalUrl", "originalSize", "originalSha256");
            }
        }
        Object[] r = LegendNet.post("/api/legend/home", new JSONObject(), true);
        if ((Integer) r[0] == 200) {
            JSONObject h = new JSONObject((String) r[1]);
            String ll = h.optString("location_label", "LOCATION");
            add(m, ll + " (my file)", h, "location_mod_url", "location_mod_size", "location_mod_sha256");
            add(m, ll + " (original)", h, "location_original_url", "location_original_size", "location_original_sha256");
        }
        LegendNet.Config cfg = LegendNet.fetchConfig(0, "");
        if (cfg == null) {
            if (problems != null) problems.add("Category files: list not loaded");
        } else {
            for (LegendNet.PanelButton b : cfg.buttons) {
                if (b.locked) continue;
                add(m, b.name + " (my file)", b.json, "mod_url", "mod_size", "mod_sha256");
                add(m, b.name + " (original)", b.json, "original_url", "original_size", "original_sha256");
            }
        }
        return new ArrayList<Item>(m.values());
    }

    /** Keyed by URL so each file is fetched once; metadata from a later duplicate fills any gap. */
    private static void add(Map<String, Item> m, String label, JSONObject o,
                            String urlKey, String sizeKey, String shaKey) {
        String url = o.isNull(urlKey) ? "" : o.optString(urlKey, "").trim();
        if (url.isEmpty()) return;
        long size = o.optLong(sizeKey, -1);
        String sha = o.isNull(shaKey) ? "" : o.optString(shaKey, "").trim();
        Item old = m.get(url);
        if (old != null) {
            m.put(url, new Item(old.label, url, old.size >= 0 ? old.size : size, old.sha256.isEmpty() ? sha : old.sha256));
            return;
        }
        String unique = label;
        int n = 2;
        boolean taken = true;
        while (taken) {
            taken = false;
            for (Item i : m.values()) if (i.label.equals(unique)) { taken = true; break; }
            if (taken) unique = label + " " + n++;
        }
        m.put(url, new Item(unique, url, size, sha));
    }

    /** Runs on a background thread; listener is called on the main thread. */
    public static void start(final Context ctx, final Listener l) {
        final Context app = ctx.getApplicationContext();
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() { @Override public void run() {
            synchronized (SYNC_LOCK) { sync(app, ui, l); }
        } }).start();
    }

    private static void sync(Context app, Handler ui, final Listener l) {
        final Handler h = ui;
        int ok = 0, bad = 0;
        String firstErr = "";
        try {
            List<String> problems = new ArrayList<String>();
            List<Item> files = items(problems);
            for (String p : problems) {
                bad++;
                if (firstErr.isEmpty()) firstErr = p;
                postStatus(h, l, "", "", Status.ERR_MANIFEST, p);
            }
            final int total = files.size();
            if (total == 0) {
                post(h, l, 100, "Nothing to download", 0, 0);
                postDone(h, l, 0, bad, firstErr);
                return;
            }
            for (int idx = 0; idx < total; idx++) {
                final int i = idx;
                final Item item = files.get(idx);
                post(h, l, (int) (i * 100f / total), item.label, i, total);
                File dst = new File(dir(app), key(item.url) + ".bin");
                File tmp = new File(staging(app), key(item.url) + ".part");
                Fetcher.Result r = null;
                Status status = Status.ERR_DOWNLOAD;
                for (int attempt = 0; attempt < 3; attempt++) {
                    tmp.delete();
                    final long[] announced = {-1};
                    r = Fetcher.download(item.url, tmp, new Fetcher.Progress() {
                        @Override public void on(long done, long tot) {
                            if (tot > 0) announced[0] = tot;
                            float f = tot > 0 ? Math.min(1f, done / (float) tot) : 0f;
                            post(h, l, (int) ((i + f) * 100f / total), item.label, i, total);
                        }
                    });
                    // without a size from the server, fall back to the length announced by the download
                    status = r.ok ? verify(tmp, item.size >= 0 ? item.size : announced[0], item.sha256) : Status.ERR_DOWNLOAD;
                    if (status == Status.OK) break;
                    try { Thread.sleep(800); } catch (Throwable ignored) {}
                }
                String detail = "";
                if (status == Status.OK) {
                    // rename replaces the old copy in one step, so a failure keeps the old one
                    if (tmp.renameTo(dst)) saveName(app, item.url, r.name);
                    else status = Status.ERR_SAVE;
                } else {
                    detail = status == Status.ERR_DOWNLOAD ? (r == null ? "failed" : String.valueOf(r.error)) : status.name();
                    // an older copy still works offline, but only if it passes the same checks
                    if (verify(dst, item.size, item.sha256) == Status.OK) status = Status.CACHED;
                }
                tmp.delete();
                if (status.success()) ok++;
                else {
                    bad++;
                    if (detail.isEmpty()) detail = status.name();
                    if (firstErr.isEmpty()) firstErr = item.label + ": " + detail;
                }
                postStatus(h, l, item.label, item.url, status, detail);
            }
            post(h, l, 100, "Done", total, total);
        } catch (Throwable t) {
            bad++;
            firstErr = String.valueOf(t.getMessage());
            postStatus(h, l, "", "", Status.ERR_MANIFEST, firstErr);
        }
        postDone(h, l, ok, bad, firstErr);
    }

    private static void postStatus(Handler ui, final Listener l, final String label, final String url,
                                   final Status status, final String detail) {
        if (!(l instanceof StatusListener)) return;
        ui.post(new Runnable() { @Override public void run() { ((StatusListener) l).onStatus(label, url, status, detail); } });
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
