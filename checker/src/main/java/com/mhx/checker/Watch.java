package com.mhx.checker;
import android.app.*;
import android.content.Intent;
import android.os.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class Watch extends Service {
    static final String OUT = "/data/media/0/MHX Checker";
    static final String STAGE = "/data/local/tmp/mhxchk_stage";      // hidden private copies, so "Save" keeps the exact version that was seen
    static final ArrayList<Ev> EVENTS = new ArrayList<>();            // newest first
    static volatile int version, run, seq;                             // run: active session id
    static volatile boolean running;
    static volatile String status = "বন্ধ আছে";
    private PowerManager.WakeLock lock;

    /** One detected change. Nothing is saved automatically: only the Save button on a card copies a file. */
    static class Ev {
        int id; long t; String kind;                    // NEW / CHANGED / DELETED / INFO
        String path = "", name = "", folder = "", hash = "";
        long oldSize = -1, newSize = -1;
        String srcPath = "", srcName = "", srcNote = "";   // the original file that was placed onto this one
        boolean own, staged, srcLive;
        String savedTo = "", srcSavedTo = "", text = "";
    }

    static synchronized void add(Ev e) { EVENTS.add(0, e); while (EVENTS.size() > 300) { Ev o = EVENTS.remove(EVENTS.size() - 1); if (o.staged) su("rm -f " + q(STAGE + "/" + o.id)); } version++; }
    static synchronized ArrayList<Ev> snapshot() { return new ArrayList<>(EVENTS); }
    static synchronized void clear() { EVENTS.clear(); version++; }
    static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }
    static String stamp() { return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()); }

    /** Runs a root script, returns stdout lines. -mm sees every app's data; plain su is the fallback. */
    static List<String> su(String script) {
        List<String> r = exec(script, "su", "-mm");
        return r != null ? r : exec(script, "su");
    }
    private static List<String> exec(String script, String... cmd) {
        try {
            java.lang.Process p = new ProcessBuilder(cmd).redirectError(new File("/dev/null")).start();
            try (Writer w = new OutputStreamWriter(p.getOutputStream())) { w.write(script + "\necho __END__\nexit\n"); }
            List<String> out = new ArrayList<>();
            boolean done = false;
            try (BufferedReader b = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String l; (l = b.readLine()) != null; ) { if (l.equals("__END__")) done = true; else out.add(l); }
            }
            p.waitFor();
            return done ? out : null;
        } catch (Exception e) { return null; }
    }

    /** Root-made files keep root's owner, mode and SELinux label, so file managers cannot delete or copy them.
     *  Give the whole save folder the same ownership/label as normal shared storage. */
    static String fixPerms() {
        String o = q(OUT);
        return "[ -d " + o + " ] && { chown -R 1023:1023 " + o + "; "
                + "find " + o + " -type d -exec chmod 2775 {} +; "
                + "find " + o + " -type f -exec chmod 0664 {} +; "
                + "c=$(stat -c %C /data/media/0 2>/dev/null); case \"$c\" in u:*) chcon -R \"$c\" " + o + " 2>/dev/null;; esac; }";
    }

    /** Tell Android's media database about a new file, so gallery / file managers see it at once. */
    static String scan(String file) {
        return "content call --uri content://media/ --method scan_file --arg "
                + q(file.replaceFirst("^/data/media/0", "/storage/emulated/0")) + " >/dev/null 2>&1";
    }

    /** Save ONE file the user pressed Save for (source=false -> the file that changed, true -> the original file that was placed). */
    static String save(Ev e, boolean source) {
        String orig = source ? e.srcPath : e.path;
        if (orig == null || orig.isEmpty()) return null;
        String from = (!source && e.staged) ? STAGE + "/" + e.id : orig;
        // shared storage does not allow these characters in names
        String to = OUT + "/" + stamp() + orig.replaceAll("[\\\\:*?\"<>|\\x00-\\x1f]", "_");
        List<String> c = su("mkdir -p " + q(to.substring(0, to.lastIndexOf('/'))) + " && cp -f " + q(from) + " " + q(to)
                + " && { " + fixPerms() + "; " + scan(to) + "; echo y; }");
        if (c == null || c.isEmpty()) return null;
        synchronized (Watch.class) { if (source) e.srcSavedTo = to; else e.savedTo = to; version++; }
        return to;
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int f, int id) {
        if (i == null) { stopSelf(); return START_NOT_STICKY; }
        String path = i.getStringExtra("path"), pkg = i.getStringExtra("pkg");
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("w", "Watcher", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "w").setSmallIcon(android.R.drawable.ic_menu_search)
                .setContentTitle("MHX Checker চালু আছে").setContentText(pkg != null ? pkg : path).build());
        if (lock == null) { lock = getSystemService(PowerManager.class).newWakeLock(1, "mhx:watch"); lock.acquire(); }
        final int me = ++run;
        running = true;
        clear();
        new Thread(() -> watch(me, path, pkg)).start();
        return START_NOT_STICKY;
    }

    private static String lastSeg(String p) { int k = p.lastIndexOf('/'); return k >= 0 ? p.substring(k + 1) : p; }
    private static String parent(String p) { int k = p.lastIndexOf('/'); return k > 0 ? p.substring(0, k) : "/"; }

    private void watch(int me, String path, String pkg) {
        String roots, uid = "";
        su("rm -rf " + q(STAGE) + "; mkdir -p " + q(STAGE));
        if (pkg != null) {
            List<String> u = su("stat -c %u " + q("/data/data/" + pkg));
            if (u == null || u.isEmpty()) { fail(me, "এই প্যাকেজ পাওয়া যায়নি: " + pkg); return; }
            uid = u.get(0).trim();
            roots = "/data/data /data/app /data/local/tmp /data/media/0";
        } else {
            String p = path.replaceFirst("^(/sdcard|/storage/emulated/0)(?=/|$)", "/data/media/0");
            List<String> ok = su("[ -e " + q(p) + " ] && echo y");
            if (ok == null || ok.isEmpty()) { fail(me, "লোকেশন পাওয়া যায়নি: " + path); return; }
            roots = q(p);
        }
        final String prune = "\\( -path " + q(OUT) + " -o -path " + q(STAGE) + " -o -path '*/com.mhx.checker' \\) -prune -o ";
        String scan = "find " + roots + " " + prune + "-type f -exec stat -c '%Z %Y %s %u %n' {} +";
        // light index of the places where a file usually waits before it is placed (downloads / caches / tmp) -> to find the ORIGINAL file even if it is deleted right after
        String srcScan = "find /data/local/tmp /data/media/0/Download /data/data/*/cache /data/media/0/Android/data/*/cache " + prune + "-type f -exec stat -c '%s %n' {} + 2>/dev/null";
        Map<String, String> old = null;
        Map<String, long[]> seenSrc = new HashMap<>();            // path -> {size, last seen ms}
        status = "প্রথম স্ক্যান চলছে…";
        while (me == run) {
            boolean appOn = true;
            if (pkg != null) { List<String> a = su("pidof " + q(pkg)); appOn = a != null && !a.isEmpty(); }
            List<String> lines = su(scan);
            if (me != run) return;
            if (lines == null) { fail(me, "Root কমান্ড চলেনি"); return; }
            long nowMs = System.currentTimeMillis();
            List<String> sl = su(srcScan);
            if (sl != null) {
                Set<String> live = new HashSet<>();
                for (String l : sl) {
                    int k = l.indexOf(' ');
                    if (k <= 0) continue;
                    try { seenSrc.put(l.substring(k + 1), new long[]{Long.parseLong(l.substring(0, k)), nowMs}); live.add(l.substring(k + 1)); } catch (Exception ignored) {}
                }
                for (Iterator<Map.Entry<String, long[]>> it = seenSrc.entrySet().iterator(); it.hasNext(); ) {
                    Map.Entry<String, long[]> e = it.next();
                    if (!live.contains(e.getKey()) && nowMs - e.getValue()[1] > 120000) it.remove();
                }
            }
            Map<String, String> now = new HashMap<>();
            for (String l : lines) {
                String[] p = l.split(" ", 5);
                if (p.length == 5) now.put(p[4], p[0] + " " + p[1] + " " + p[2] + " " + p[3]);
            }
            if (old != null) {
                List<String> changed = new ArrayList<>();
                for (Map.Entry<String, String> e : now.entrySet()) {
                    if (e.getValue().equals(old.get(e.getKey())) || (pkg != null && !appOn)) continue;
                    changed.add(e.getKey());
                }
                if (changed.size() > 40) {
                    Ev w = new Ev(); w.id = ++seq; w.t = nowMs; w.kind = "INFO";
                    w.text = "⚠️ একসাথে " + changed.size() + " টি ফাইল বদলেছে — প্রথম ৪০টি দেখানো হচ্ছে";
                    add(w);
                    changed = changed.subList(0, 40);
                }
                for (String src : changed) {
                    if (me != run) return;
                    handle(me, src, old.get(src), now.get(src), uid, seenSrc, nowMs);
                }
                if (pkg == null || appOn) {
                    int dn = 0;
                    for (String k : old.keySet()) {
                        if (now.containsKey(k) || dn >= 20) continue;
                        dn++;
                        Ev d = new Ev(); d.id = ++seq; d.t = nowMs; d.kind = "DELETED";
                        d.path = k; d.name = lastSeg(k); d.folder = parent(k);
                        try { d.oldSize = Long.parseLong(old.get(k).split(" ")[2]); } catch (Exception ignored) {}
                        add(d);
                    }
                }
            }
            old = now;
            status = (pkg != null && !appOn) ? "অ্যাপটি চালু করুন…" : "নজর রাখছে • " + now.size() + " ফাইল";
            SystemClock.sleep(2000);
        }
    }

    private void handle(int me, String src, String was, String val, String uid, Map<String, long[]> seenSrc, long nowMs) {
        String[] a = val.split(" ");
        Ev e = new Ev();
        e.id = ++seq; e.t = nowMs; e.kind = was == null ? "NEW" : "CHANGED";
        e.path = src; e.name = lastSeg(src); e.folder = parent(src);
        try { e.newSize = Long.parseLong(a[2]); } catch (Exception ignored) {}
        try { if (was != null) e.oldSize = Long.parseLong(was.split(" ")[2]); } catch (Exception ignored) {}
        e.own = !uid.isEmpty() && a.length > 3 && a[3].equals(uid);
        // hash of the new file + a hidden copy (so Save later gives exactly this version)
        List<String> r = su("f=" + q(src) + "; echo H:$(md5sum \"$f\" 2>/dev/null | cut -d' ' -f1); s=$(stat -c %s \"$f\" 2>/dev/null); "
                + "if [ \"${s:-0}\" -le 67108864 ]; then mkdir -p " + q(STAGE) + " && cp -f \"$f\" " + q(STAGE + "/" + e.id) + " 2>/dev/null && echo C:1; fi");
        if (r != null) for (String l : r) { if (l.startsWith("H:")) e.hash = l.substring(2).trim(); else if (l.equals("C:1")) e.staged = true; }
        if (me != run) return;
        // which file was placed? same size + same content somewhere else
        if (e.newSize > 0 && !e.hash.isEmpty()) {
            final String prune = "\\( -path " + q(OUT) + " -o -path " + q(STAGE) + " -o -path '*/com.mhx.checker' \\) -prune -o ";
            List<String> m = su("find /data/local/tmp /data/media/0 /data/data /data/app " + prune + "-type f -size " + e.newSize + "c ! -path " + q(src)
                    + " -exec md5sum {} + 2>/dev/null | head -40");
            int found = 0; String best = "";
            if (m != null) for (String l : m) {
                int k = l.indexOf("  ");
                if (k <= 0 || !l.substring(0, k).equals(e.hash)) continue;
                String p = l.substring(k + 2);
                found++;
                if (best.isEmpty() || (!parent(p).equals(e.folder) && parent(best).equals(e.folder))) best = p;
            }
            if (!best.isEmpty()) {
                e.srcPath = best; e.srcName = lastSeg(best); e.srcLive = true;
                if (found > 1) e.srcNote = " (+" + (found - 1) + " একই কপি আছে)";
            } else {                                              // the original was already deleted -> best guess by size, seen in the last 2 minutes
                long bestT = 0;
                for (Map.Entry<String, long[]> g : seenSrc.entrySet()) {
                    if (g.getValue()[0] != e.newSize || g.getKey().equals(src) || nowMs - g.getValue()[1] > 120000) continue;
                    if (g.getValue()[1] > bestT) { bestT = g.getValue()[1]; e.srcPath = g.getKey(); }
                }
                if (!e.srcPath.isEmpty()) { e.srcName = lastSeg(e.srcPath); e.srcNote = " (ফাইলটি এখন মুছে গেছে — সাইজ মিলিয়ে ধরা হয়েছে)"; }
            }
        }
        add(e);
    }

    private void fail(int me, String why) {
        if (me != run) return;
        Ev w = new Ev(); w.id = ++seq; w.t = System.currentTimeMillis(); w.kind = "INFO"; w.text = "❌ " + why; add(w);
        status = "বন্ধ আছে"; running = false; stopSelf();
    }

    @Override public void onDestroy() {
        run++; running = false; status = "বন্ধ আছে";
        if (lock != null && lock.isHeld()) lock.release();
    }
}
