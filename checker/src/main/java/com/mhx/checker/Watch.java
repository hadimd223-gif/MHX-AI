package com.mhx.checker;
import android.app.*;
import android.content.Intent;
import android.os.*;
import java.io.*;
import java.util.*;

public class Watch extends Service {
    static final String OUT = "/data/media/0/MHX Checker";
    static final LinkedList<String> LOG = new LinkedList<>();
    static final ArrayList<Change> CHANGES = new ArrayList<>();
    static volatile int version, run;
    static volatile boolean running;
    static volatile String status = "বন্ধ আছে";
    private PowerManager.WakeLock lock;
    private static int serial = 0;

    static final class Change {
        final String id, source, previousMeta, currentMeta, staged;
        volatile boolean saved;
        Change(String i, String s, String p, String c, String st) {
            id=i; source=s; previousMeta=p; currentMeta=c; staged=st;
        }
        String destination() { return OUT + "/Saved/" + id + source; }
    }

    static synchronized void log(String s) { LOG.addFirst(s); while (LOG.size() > 200) LOG.removeLast(); version++; }
    static synchronized String text() { return String.join("\n\n", LOG); }
    static String q(String s) { return "'" + s.replace("'", "'\\''") + "'"; }
    static synchronized List<Change> changes() { return new ArrayList<>(CHANGES); }

    /** Save only the selected staged file; no other pending file is copied. */
    static boolean saveChange(String id) {
        Change c = null;
        synchronized (Watch.class) {
            for (Change x : CHANGES) if (x.id.equals(id)) { c=x; break; }
        }
        if (c == null || c.saved) return false;
        String dest = c.destination();
        String parent = dest.substring(0, dest.lastIndexOf('/'));
        List<String> r = su("mkdir -p " + q(parent) + " && cp -p " + q(c.staged) + " " + q(dest)
                + " && chown -R 1023:1023 " + q(OUT) + " && echo OK");
        boolean ok = r != null && r.contains("OK");
        synchronized (Watch.class) {
            if (ok) { c.saved=true; log("✅ নির্বাচিত ফাইল সেভ হয়েছে\nSource: " + c.source + "\nSaved: " + dest); }
            else log("❌ ফাইল সেভ হয়নি\nSource: " + c.source);
            version++;
        }
        return ok;
    }

    static String qmeta(String m) { return m == null || m.isEmpty() ? "প্রথম স্ক্যানে ছিল না" : m; }

    /** Root is required because the selected scan targets may be outside this app's sandbox. */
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
        synchronized (Watch.class) { LOG.clear(); CHANGES.clear(); version++; }
        new Thread(() -> watch(me, path, pkg)).start();
        return START_NOT_STICKY;
    }

    private void watch(int me, String path, String pkg) {
        String roots, uid = "";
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
        String scan = "find " + roots + " \\( -path " + q(OUT) + " -o -path '*/com.mhx.checker' \\) -prune -o -type f -exec stat -c '%i:%Z:%y:%s:%u|%n' {} +";
        Map<String, String> old = null;
        status = "প্রথম স্ক্যান চলছে…";
        while (me == run) {
            boolean appOn = true;
            if (pkg != null) { List<String> a = su("pidof " + q(pkg)); appOn = a != null && !a.isEmpty(); }
            List<String> lines = su(scan);
            if (me != run) return;
            if (lines == null) { fail(me, "Root কমান্ড চলেনি"); return; }
            Map<String, String> now = new HashMap<>();
            for (String l : lines) { int k = l.indexOf('|'); if (k > 0) now.put(l.substring(k + 1), l.substring(0, k)); }
            if (old != null) for (Map.Entry<String, String> e : now.entrySet()) {
                String src = e.getKey(), was = old.get(src);
                if (e.getValue().equals(was) || (pkg != null && !appOn)) continue;
                if (me != run) return;
                String id;
                synchronized (Watch.class) { id = Long.toString(System.currentTimeMillis()) + "-" + (++serial); }
                String staged = OUT + "/.pending/" + id;
                List<String> c = su("mkdir -p " + q(OUT + "/.pending") + " && cp -p " + q(src) + " " + q(staged) + " && echo STAGED");
                boolean stagedOk = c != null && c.contains("STAGED");
                String kind = was == null ? "নতুন ফাইল" : (was.split(":")[0].equals(e.getValue().split(":")[0]) ? "পরিবর্তিত ফাইল" : "আগের ফাইলের জায়গায় নতুন ফাইল (সম্ভাব্য রিপ্লেস)");
                Change ch = new Change(id, src, was, e.getValue(), staged);
                if (stagedOk) {
                    synchronized (Watch.class) { CHANGES.add(0, ch); while (CHANGES.size() > 100) CHANGES.remove(CHANGES.size()-1); }
                    log("📄 " + kind + "\nআগের তথ্য: " + qmeta(was) + "\nবর্তমান তথ্য: " + e.getValue()
                            + "\nফাইলটি Pending — নিচের Save বাটন চাপলে শুধু এই ফাইলটি সেভ হবে।");
                } else {
                    log("⚠️ ফাইলের পরিবর্তন ধরা পড়েছে, কিন্তু Pending কপি তৈরি হয়নি\n" + src);
                }
            }
            old = now;
            status = (pkg != null && !appOn) ? "অ্যাপটি চালু করুন…" : "নজর রাখছে • " + now.size() + " ফাইল";
            SystemClock.sleep(2000);
        }
    }

    private void fail(int me, String why) { if (me != run) return; log("❌ " + why); status = "বন্ধ আছে"; running = false; stopSelf(); }

    @Override public void onDestroy() {
        run++; running = false; status = "বন্ধ আছে";
        if (lock != null && lock.isHeld()) lock.release();
    }
}
