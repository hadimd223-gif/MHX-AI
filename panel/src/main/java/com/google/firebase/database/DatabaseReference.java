package com.google.firebase.database;

import android.os.Handler;
import android.os.Looper;
import com.mhx.panel.LegendNet;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Reads go to the MHX server (POST /api/legend/tree). Listeners poll and fire only when data changes. */
public class DatabaseReference {
    private static final String[] ROOTS = {"FIXAMODS_CONFIG/login", "FIXAMODS_CONFIG/global", "FIXAMODS_CONFIG/switches",
            "APP_CONFIG/maintenance", "APP_CONFIG/update"};
    private static final long POLL_MS = 8000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final String path;
    private final Map<ValueEventListener, Poller> pollers = new HashMap<>();

    public DatabaseReference(String path) {
        String p = path == null ? "" : path;
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        this.path = p;
    }

    public DatabaseReference child(String name) { return new DatabaseReference(path.isEmpty() ? name : path + "/" + name); }
    public String getKey() { int i = path.lastIndexOf('/'); return i < 0 ? path : path.substring(i + 1); }

    private DataSnapshot fetch() throws Exception {
        String root = null;
        for (String r : ROOTS) if (path.equals(r) || path.startsWith(r + "/")) { root = r; break; }
        if (root == null) return new DataSnapshot(getKey(), null);
        String txt = LegendNet.fetchNode(root);
        if (txt == null) throw new Exception("network");
        Object v = new JSONTokener(txt).nextValue();
        DataSnapshot s = new DataSnapshot(root.substring(root.lastIndexOf('/') + 1), v);
        if (path.length() > root.length()) s = s.child(path.substring(root.length() + 1));
        return s;
    }

    public void addListenerForSingleValueEvent(final ValueEventListener l) {
        new Thread(new Runnable() { @Override public void run() { deliver(l, null, true); } }).start();
    }

    public ValueEventListener addValueEventListener(final ValueEventListener l) {
        Poller p = new Poller(l);
        synchronized (pollers) { pollers.put(l, p); }
        p.start();
        return l;
    }

    public void removeEventListener(ValueEventListener l) {
        Poller p;
        synchronized (pollers) { p = pollers.remove(l); }
        if (p != null) p.stop = true;
    }

    private String deliver(final ValueEventListener l, String last, boolean force) {
        try {
            final DataSnapshot s = fetch();
            String sig = String.valueOf(s.getValue()) + "|" + dump(s);
            if (force || !sig.equals(last)) {
                MAIN.post(new Runnable() { @Override public void run() { try { l.onDataChange(s); } catch (Throwable t) { t.printStackTrace(); } } });
            }
            return sig;
        } catch (Throwable t) {
            return last; // network problem: keep what the app already has
        }
    }

    private static String dump(DataSnapshot s) {
        StringBuilder sb = new StringBuilder();
        for (DataSnapshot c : s.getChildren()) sb.append(c.getKey()).append('=').append(String.valueOf(c.getValue())).append('{').append(dump(c)).append('}');
        return sb.toString();
    }

    private class Poller extends Thread {
        final ValueEventListener l;
        volatile boolean stop;
        Poller(ValueEventListener l) { this.l = l; setDaemon(true); }
        @Override public void run() {
            String last = null;
            boolean first = true;
            while (!stop) {
                last = deliver(l, last, first && last == null);
                if (last != null) first = false;
                try { Thread.sleep(POLL_MS); } catch (InterruptedException e) { return; }
            }
        }
    }

    /** Writes are not used any more (login goes through /api/panel/activate). Kept so old code compiles. */
    public void updateChildren(Map<String, Object> m) { }
}
