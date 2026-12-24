package com.mhx.checker;
import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Compare two files / APKs / ZIPs and save whatever changed. */
public class Compare extends Activity {
    private final Uri[] uri = new Uri[2];
    private final String[] name = {"", ""};
    private final File[] local = new File[2];
    private Button[] pick = new Button[2];
    private Button start;
    private final EditText[] path = new EditText[2];
    private LinearLayout page, list;
    private TextView status;
    private final List<Item> items = new ArrayList<>();
    private boolean zip, busy;
    private String report = "";

    static class Item { String kind, path; long a = -1, b = -1; }

    @Override protected void onCreate(Bundle s) {
        super.onCreate(s);
        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        sv.setBackgroundColor(0xFF0E081E);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(32, 32, 32, 64);
        sv.addView(page);
        setContentView(sv);
        text(page, "🔍 ২টা ফাইল / APK / ZIP তুলনা", 20, 0xFFFFC857);
        for (int i = 0; i < 2; i++) {
            final int n = i;
            pick[i] = button(page, i == 0 ? "📄 ১ম (পুরনো) ফাইল বাছুন" : "📄 ২য় (নতুন) ফাইল বাছুন", v -> {
                if (!busy) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), n);
            });
        }
        text(page, "অথবা ২টা ফোল্ডারের (বা ফাইলের) পাথ দিন:", 14, 0xFF9A94B8);
        for (int i = 0; i < 2; i++) {
            path[i] = new EditText(this);
            path[i].setSingleLine(); path[i].setTextColor(-1); path[i].setHintTextColor(0xFF777790);
            path[i].setHint(i == 0 ? "/sdcard/old  (পুরনো)" : "/sdcard/new  (নতুন)");
            path[i].setText(getPreferences(0).getString("p" + i, ""));
            page.addView(path[i]);
        }
        start = button(page, "START", v -> compare());
        status = text(page, "", 14, 0xFF6CFFB0);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        page.addView(list);
    }

    private TextView text(LinearLayout to, String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color); t.setPadding(0, 12, 0, 12);
        to.addView(t);
        return t;
    }
    private Button button(LinearLayout to, String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s); b.setAllCaps(false); b.setOnClickListener(l);
        to.addView(b);
        return b;
    }

    @Override protected void onActivityResult(int n, int result, Intent data) {
        if (result != RESULT_OK || data == null || n > 1) return;
        uri[n] = data.getData();
        name[n] = "file" + (n + 1);
        try (Cursor c = getContentResolver().query(uri[n], new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name[n] = c.getString(0);
        } catch (Exception ignored) {}
        pick[n].setText((n == 0 ? "১ম: " : "২য়: ") + name[n]);
        items.clear(); list.removeAllViews(); status.setText("");
    }

    private void compare() {
        if (busy) return;
        final String[] p = {path[0].getText().toString().trim(), path[1].getText().toString().trim()};
        final boolean byPath = !p[0].isEmpty() || !p[1].isEmpty();
        if (byPath && !(p[0].startsWith("/") && p[1].startsWith("/"))) { status.setText("২টা পাথই / দিয়ে শুরু করে দিন"); return; }
        if (!byPath && (uri[0] == null || uri[1] == null)) { status.setText("২টা পাথ দিন অথবা ২টা ফাইল বাছুন"); return; }
        getPreferences(0).edit().putString("p0", p[0]).putString("p1", p[1]).apply();
        busy = true; start.setEnabled(false); list.removeAllViews(); items.clear();
        status.setText("তুলনা চলছে…");
        new Thread(() -> {
            String msg;
            final List<Item> found = new ArrayList<>();
            try {
                for (int i = 0; i < 2; i++) {
                    local[i] = new File(getCacheDir(), "cmp" + i);
                    if (byPath) load(i, p[i]);
                    else try (InputStream in = getContentResolver().openInputStream(uri[i])) { Store.pipe(in, local[i]); }
                }
                zip = isZip(local[0]) && isZip(local[1]);
                int same = 0;
                if (zip) {
                    try (ZipFile x = new ZipFile(local[0]); ZipFile y = new ZipFile(local[1])) {
                        Map<String, ZipEntry> old = new TreeMap<>(), now = new TreeMap<>();
                        for (ZipEntry e : Collections.list(x.entries())) if (!e.isDirectory()) old.put(e.getName(), e);
                        for (ZipEntry e : Collections.list(y.entries())) if (!e.isDirectory()) now.put(e.getName(), e);
                        for (ZipEntry e : now.values()) {
                            ZipEntry o = old.get(e.getName());
                            if (o == null) found.add(item("🆕 নতুন", e.getName(), -1, e.getSize()));
                            else if (o.getCrc() != e.getCrc() || o.getSize() != e.getSize()) found.add(item("🔁 বদলেছে", e.getName(), o.getSize(), e.getSize()));
                            else same++;
                        }
                        for (ZipEntry e : old.values()) if (!now.containsKey(e.getName())) found.add(item("🗑 মুছেছে", e.getName(), e.getSize(), -1));
                    }
                } else if (!equalFiles(local[0], local[1])) found.add(item("🔁 বদলেছে", name[1], local[0].length(), local[1].length()));
                msg = found.isEmpty() ? "✅ কোনো পার্থক্য নেই" + (zip ? " (ভিতরের সব ফাইল একই)" : "") : found.size() + " টি পার্থক্য" + (zip ? " • " + same + " টি একই" : "");
            } catch (Exception e) { msg = "⚠️ তুলনা করা যায়নি: " + e.getMessage(); found.clear(); }
            final String done = msg;
            runOnUiThread(() -> { busy = false; start.setEnabled(true); items.addAll(found); status.setText(done); show(); });
        }).start();
    }

    /** A file is used as it is. A folder with one file = that file. A bigger folder is packed, APK/ZIP inside opened. */
    private void load(int side, String input) throws IOException {
        String p = input.replaceFirst("^(/sdcard|/storage/emulated/0)(?=/|$)", "/data/media/0").replaceAll("(?<=.)/+$", "");
        List<String> files = Watch.su("find " + Watch.q(p + "/") + " -type f 2>/dev/null");
        List<String> one = Watch.su("[ -f " + Watch.q(p) + " ] && echo y");
        if (one != null && one.contains("y")) files = Collections.singletonList(p);
        if (files == null || files.isEmpty()) throw new IOException("পাথে কোনো ফাইল নেই: " + input);
        File tmp = new File(getCacheDir(), "part" + side);
        if (files.size() == 1) {
            String f = files.get(0);
            if (!Store.rootCopy(this, f, local[side])) throw new IOException("পড়া যায়নি: " + f);
            name[side] = f.substring(f.lastIndexOf('/') + 1);
            return;
        }
        name[side] = p.substring(p.lastIndexOf('/') + 1);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(local[side]))) {
            out.setLevel(0);
            Set<String> used = new HashSet<>();
            for (String f : files) {
                String rel = f.substring(p.length()).replaceFirst("^/+", "");
                if (!Store.rootCopy(this, f, tmp)) throw new IOException("পড়া যায়নি: " + f);
                if (isZip(tmp)) {
                    try (ZipFile z = new ZipFile(tmp)) {
                        for (ZipEntry e : Collections.list(z.entries())) {
                            String n = rel + "!/" + e.getName();
                            if (e.isDirectory() || !used.add(n)) continue;
                            out.putNextEntry(new ZipEntry(n));
                            try (InputStream in = z.getInputStream(e)) { copy(in, out); }
                        }
                    }
                } else {
                    out.putNextEntry(new ZipEntry(rel));
                    try (InputStream in = new FileInputStream(tmp)) { copy(in, out); }
                }
            }
        } finally { tmp.delete(); }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
    }

    private static Item item(String kind, String path, long a, long b) { Item i = new Item(); i.kind = kind; i.path = path; i.a = a; i.b = b; return i; }

    private void show() {
        list.removeAllViews();
        if (items.isEmpty()) return;
        StringBuilder r = new StringBuilder(name[0] + "  ->  " + name[1] + "\n\n");
        for (Item i : items) r.append(i.kind).append("  ").append(i.path).append("  (").append(Main.size(i.a)).append(" -> ").append(Main.size(i.b)).append(")\n");
        report = r.toString();
        button(list, "💾 সব পরিবর্তিত ও নতুন ফাইল Save", v -> { List<Item> all = new ArrayList<>(); for (Item i : items) if (i.b >= 0) all.add(i); save(all, 1); });
        button(list, "📝 রিপোর্ট Save", v -> saveReport());
        int shown = 0;
        for (Item i : items) {
            if (shown++ == 300) { text(list, "প্রথম ৩০০টি দেখানো হলো — পুরো তালিকা রিপোর্টে আছে", 13, 0xFF9A94B8); break; }
            TextView head = text(list, i.kind + "  " + i.path + "\n" + Main.size(i.a) + " ➜ " + Main.size(i.b) + "   (চাপলে ডিটেলস)", 14, 0xFFFFFFFF);
            TextView detail = text(list, "", 12, 0xFFC4B5FD);
            detail.setTextIsSelectable(true);
            detail.setVisibility(View.GONE);
            head.setOnClickListener(v -> {
                if (detail.getVisibility() == View.VISIBLE) { detail.setVisibility(View.GONE); return; }
                detail.setVisibility(View.VISIBLE); detail.setText("পড়া হচ্ছে…");
                new Thread(() -> { String d; try { d = detail(i); } catch (Throwable e) { d = "ডিটেলস পড়া যায়নি"; } final String f = d; runOnUiThread(() -> detail.setText(f)); }).start();
            });
            LinearLayout row = new LinearLayout(this);
            list.addView(row);
            if (i.a >= 0) button(row, "💾 পুরনোটা", v -> save(Collections.singletonList(i), 0));
            if (i.b >= 0) button(row, "💾 নতুনটা", v -> save(Collections.singletonList(i), 1));
        }
    }

    private void save(List<Item> what, int side) {
        if (busy) return;
        busy = true; status.setText("সেভ হচ্ছে…");
        new Thread(() -> {
            int ok = 0;
            File root = new File(Store.DIR, "Compare-" + Watch.stamp() + "/" + (side == 0 ? "old" : "new"));
            if (Store.ready(this)) for (Item i : what) {
                try {
                    File to = root;
                    for (String part : (zip ? i.path : name[side]).split("/")) if (!part.isEmpty()) to = new File(to, Store.safe(part));
                    to = Store.unique(to);
                    if (zip) try (ZipFile z = new ZipFile(local[side]); InputStream in = z.getInputStream(z.getEntry(i.path))) { Store.pipe(in, to); }
                    else try (InputStream in = new FileInputStream(local[side])) { Store.pipe(in, to); }
                    Store.scan(this, to);
                    ok++;
                } catch (Exception ignored) {}
            }
            final String m = ok + "/" + what.size() + " টি সেভ হয়েছে" + (ok > 0 ? "\n" + root : " — স্টোরেজ পারমিশন দেখুন");
            runOnUiThread(() -> { busy = false; status.setText(m); Toast.makeText(this, m, Toast.LENGTH_LONG).show(); });
        }).start();
    }

    private void saveReport() {
        new Thread(() -> {
            String m;
            File f = new File(Store.DIR, "compare-" + Watch.stamp() + ".txt");
            try {
                if (!Store.ready(this)) throw new IOException();
                Store.pipe(new ByteArrayInputStream(report.getBytes(StandardCharsets.UTF_8)), f);
                Store.scan(this, f);
                m = "রিপোর্ট সেভ হয়েছে: " + f;
            } catch (Exception e) { m = "⚠️ রিপোর্ট সেভ হয়নি"; }
            final String done = m;
            runOnUiThread(() -> status.setText(done));
        }).start();
    }

    private static boolean isZip(File f) {
        try (ZipFile z = new ZipFile(f)) { return true; } catch (Exception e) { return false; }
    }

    private static boolean equalFiles(File a, File b) throws IOException {
        if (a.length() != b.length()) return false;
        try (InputStream x = new BufferedInputStream(new FileInputStream(a)); InputStream y = new BufferedInputStream(new FileInputStream(b))) {
            for (int c; (c = x.read()) != -1; ) if (c != y.read()) return false;
        }
        return true;
    }

    private byte[] bytes(int side, Item i) throws IOException {
        if ((side == 0 ? i.a : i.b) < 0) return new byte[0];
        if ((side == 0 ? i.a : i.b) > 8 << 20) throw new IOException("big");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipFile z = zip ? new ZipFile(local[side]) : null;
             InputStream in = zip ? z.getInputStream(z.getEntry(i.path)) : new FileInputStream(local[side])) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        }
        return o.toByteArray();
    }

    /** Text: changed lines. Binary (dex, so, arsc, binary xml): first differing byte + added/removed strings. */
    private String detail(Item i) throws IOException {
        if (i.a > 8 << 20 || i.b > 8 << 20) return "ফাইলটি ৮ MB-র বড় — সেভ করে দেখুন";
        byte[] a = bytes(0, i), b = bytes(1, i);
        boolean binary = false;
        for (byte[] x : new byte[][]{a, b}) for (int k = 0; k < Math.min(x.length, 4096); k++) if (x[k] == 0) binary = true;
        List<String> x, y;
        StringBuilder out = new StringBuilder();
        if (binary) {
            int k = 0;
            while (k < a.length && k < b.length && a[k] == b[k]) k++;
            out.append("বাইনারি ফাইল • প্রথম পার্থক্য অফসেট 0x").append(Integer.toHexString(k)).append("\nযোগ/বাদ যাওয়া লেখা:\n");
            x = strings(a); y = strings(b);
        } else {
            x = Arrays.asList(new String(a, StandardCharsets.UTF_8).split("\n"));
            y = Arrays.asList(new String(b, StandardCharsets.UTF_8).split("\n"));
        }
        // count based difference: fast even for very large files
        int lines = diff(out, "- ", x, y) + diff(out, "+ ", y, x);
        if (lines == 0) out.append(binary ? "পড়ার মতো লেখায় কোনো পার্থক্য নেই" : "শুধু লাইনের ক্রম বা ফাঁকা জায়গা বদলেছে");
        return out.toString();
    }

    private static int diff(StringBuilder out, String sign, List<String> from, List<String> other) {
        Map<String, Integer> have = new HashMap<>();
        for (String s : other) have.merge(s, 1, Integer::sum);
        int n = 0;
        for (int k = 0; k < from.size(); k++) {
            String s = from.get(k);
            Integer c = have.get(s);
            if (c != null && c > 0) { have.put(s, c - 1); continue; }
            if (n++ < 150) out.append(sign).append(sign.startsWith("-") ? "পুরনো " : "নতুন ").append(k + 1).append(": ")
                    .append(s.length() > 200 ? s.substring(0, 200) + "…" : s).append('\n');
        }
        if (n > 150) out.append("… আরো ").append(n - 150).append(" টি\n");
        return n;
    }

    private static List<String> strings(byte[] d) {
        List<String> r = new ArrayList<>();
        for (int step = 1; step <= 2; step++) for (int start = 0; start < step; start++) {   // ASCII and UTF-16LE
            StringBuilder s = new StringBuilder();
            for (int k = start; k < d.length; k += step) {
                boolean ok = d[k] >= 32 && d[k] < 127 && (step == 1 || (k + 1 < d.length && d[k + 1] == 0));
                if (ok) s.append((char) d[k]);
                else { if (s.length() >= 4) r.add(s.toString()); s.setLength(0); }
            }
            if (s.length() >= 4) r.add(s.toString());
        }
        return r;
    }
}
