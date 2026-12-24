package com.mhx.panel;

import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Universal downloader (direct link / MediaFire / Dropbox / GitHub / Google Drive) with progress.
 * Used by the START loader (FileSync), the app updater and the floating menu.
 */
public final class Fetcher {
    private Fetcher() {}

    public interface Progress { void on(long done, long total); }

    public static class Result {
        public boolean ok = false;
        public String error = "";
        public String name = "";
    }

    public static Result download(String urlStr, File out, Progress cb) {
        Result res = new Result();
        try {
            String cur = normalize(urlStr);
            if (cur == null) { res.error = "URL empty"; return res; }
            for (int hop = 0; hop < 12; hop++) {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL(cur).openConnection();
                    c.setConnectTimeout(30000);
                    c.setReadTimeout(90000);
                    c.setInstanceFollowRedirects(false);
                    c.setUseCaches(false);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
                    c.setRequestProperty("Accept", "*/*");
                    c.setRequestProperty("Accept-Encoding", "identity");
                    int code = c.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String loc = c.getHeaderField("Location");
                        c.disconnect();
                        if (loc == null || loc.isEmpty()) { res.error = "Bad redirect"; return res; }
                        if (loc.startsWith("/")) { URL b = new URL(cur); loc = b.getProtocol() + "://" + b.getHost() + loc; }
                        cur = loc;
                        continue;
                    }
                    if (code != 200 && code != 206) { res.error = "HTTP " + code; c.disconnect(); return res; }
                    String ct = c.getContentType();
                    if (ct != null && (ct.toLowerCase().contains("text/html") || ct.toLowerCase().contains("application/xhtml"))) {
                        String html = readAll(c.getInputStream());
                        c.disconnect();
                        String direct = extractDirectLink(html);
                        if (direct != null && !direct.equals(cur)) { cur = direct; continue; }
                        res.error = "Link is a web page, not a direct file";
                        return res;
                    }
                    String disp = nameFromDisposition(c.getHeaderField("Content-Disposition"));
                    if (disp.isEmpty()) disp = nameFromUrl(cur);
                    res.name = disp;
                    long expected = -1L;
                    try { String cl = c.getHeaderField("Content-Length"); if (cl != null) expected = Long.parseLong(cl.trim()); } catch (Throwable ignored) {}
                    InputStream is = c.getInputStream();
                    FileOutputStream fos = new FileOutputStream(out);
                    byte[] buf = new byte[65536];
                    int n; long total = 0, lastCb = 0;
                    while ((n = is.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        total += n;
                        if (cb != null && total - lastCb >= 32768) { lastCb = total; cb.on(total, expected); }
                    }
                    fos.flush(); try { fos.getFD().sync(); } catch (Throwable ignored) {}
                    fos.close(); is.close(); c.disconnect();
                    if (expected >= 0 && total != expected) { out.delete(); res.error = "Incomplete download"; return res; }
                    if (total <= 0) { out.delete(); res.error = "Empty file"; return res; }
                    if (cb != null) cb.on(total, expected < 0 ? total : expected);
                    res.ok = true;
                    return res;
                } catch (Throwable t) {
                    res.error = "Net: " + t.getClass().getSimpleName() + (t.getMessage() == null ? "" : " " + t.getMessage());
                    if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
                    return res;
                }
            }
            res.error = "Too many redirects";
        } catch (Throwable t) { res.error = String.valueOf(t.getMessage()); }
        return res;
    }

    public static String normalize(String url) {
        if (url == null) return null;
        url = url.trim();
        if (url.isEmpty()) return null;
        if (url.contains("github.com/") && url.contains("/blob/")) url = url.replace("github.com/", "raw.githubusercontent.com/").replace("/blob/", "/");
        if (url.contains("gist.github.com/") && !url.contains("/raw")) url = url.replaceAll("/+$", "") + "/raw";
        if (url.contains("dropbox.com")) {
            if (url.contains("dl=0")) url = url.replace("dl=0", "dl=1");
            else if (!url.contains("dl=1") && !url.contains("raw=1")) url = url + (url.contains("?") ? "&" : "?") + "dl=1";
        }
        if (url.contains("drive.google.com/file/d/")) {
            try {
                String id = url.substring(url.indexOf("/d/") + 3);
                if (id.contains("/")) id = id.substring(0, id.indexOf("/"));
                if (id.contains("?")) id = id.substring(0, id.indexOf("?"));
                url = "https://drive.google.com/uc?export=download&id=" + id;
            } catch (Throwable ignored) {}
        }
        return url;
    }

    public static String nameFromUrl(String url) {
        try {
            String path = new URL(url.trim()).getPath();
            int s = path.lastIndexOf('/');
            String seg = Uri.decode(s >= 0 ? path.substring(s + 1) : path);
            if (seg != null) { seg = seg.replace("/", "").replace("\\", "").trim(); if (!seg.isEmpty()) return seg; }
        } catch (Throwable ignored) {}
        return "";
    }

    static String nameFromDisposition(String cd) {
        try {
            if (cd == null) return "";
            String low = cd.toLowerCase();
            int i = low.indexOf("filename*=");
            if (i >= 0) {
                String v = cd.substring(i + 10).trim();
                int semi = v.indexOf(';'); if (semi >= 0) v = v.substring(0, semi);
                int q = v.indexOf("''"); if (q >= 0) v = v.substring(q + 2);
                return Uri.decode(v.replace("\"", "")).trim().replace("/", "").replace("\\", "");
            }
            i = low.indexOf("filename=");
            if (i >= 0) {
                String v = cd.substring(i + 9).trim();
                int semi = v.indexOf(';'); if (semi >= 0) v = v.substring(0, semi);
                return v.replace("\"", "").replace("'", "").trim().replace("/", "").replace("\\", "");
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] b = new byte[8192]; int n;
        while ((n = is.read(b)) > 0 && bos.size() < 3000000) bos.write(b, 0, n);
        is.close();
        return new String(bos.toByteArray(), "UTF-8");
    }

    private static String hrefNear(String html, int index) {
        try {
            String region = html.substring(Math.max(0, index - 800), Math.min(html.length(), index + 800));
            int h = Math.max(region.lastIndexOf("href=\""), region.lastIndexOf("href='"));
            if (h < 0) { int a = region.indexOf("href=\""), b = region.indexOf("href='"); h = a < 0 ? b : (b < 0 ? a : Math.min(a, b)); }
            if (h < 0) return null;
            char q = region.charAt(h + 5);
            int s = h + 6, e = region.indexOf(q, s);
            if (e <= s) return null;
            String l = region.substring(s, e);
            if (l.startsWith("http")) return l;
            if (l.startsWith("//")) return "https:" + l;
        } catch (Throwable ignored) {}
        return null;
    }

    private static String extractDirectLink(String html) {
        if (html == null || html.isEmpty()) return null;
        try {
            String low = html.toLowerCase();
            int b = low.indexOf("downloadbutton");
            if (b > 0) { String l = hrefNear(html, b); if (l != null) return l; }
            int mf = low.indexOf("download.mediafire.com");
            if (mf > 0) {
                String l = hrefNear(html, mf); if (l != null) return l;
                int h = html.lastIndexOf("http", mf);
                int e1 = html.indexOf("\"", mf), e2 = html.indexOf("'", mf);
                if (e2 > 0 && (e1 < 0 || e2 < e1)) e1 = e2;
                if (h >= 0 && e1 > h) return html.substring(h, e1);
            }
            int db = low.indexOf("dl.dropboxusercontent.com");
            if (db > 0) {
                String l = hrefNear(html, db); if (l != null) return l;
                int h = html.lastIndexOf("http", db); int e = html.indexOf("\"", db);
                if (h >= 0 && e > h) return html.substring(h, e);
            }
            int gd = low.indexOf("id=\"download-form\"");
            if (gd > 0) {
                int a = html.indexOf("action=\"", gd);
                if (a > 0) {
                    int e = html.indexOf("\"", a + 8);
                    String act = html.substring(a + 8, e).replace("&amp;", "&");
                    // collect hidden inputs (confirm / uuid / id) for the big-file Google Drive page
                    StringBuilder sb = new StringBuilder(act);
                    int p = gd, form = low.indexOf("</form>", gd);
                    boolean first = !act.contains("?");
                    while (true) {
                        int in = low.indexOf("<input", p);
                        if (in < 0 || (form > 0 && in > form)) break;
                        int end = low.indexOf(">", in);
                        String tag = html.substring(in, end);
                        String nm = attr(tag, "name"), val = attr(tag, "value");
                        if (nm != null && val != null) { sb.append(first ? "?" : "&").append(nm).append("=").append(val); first = false; }
                        p = end;
                    }
                    return sb.toString();
                }
            }
            int mr = low.indexOf("http-equiv=\"refresh\"");
            if (mr > 0) {
                int u = low.indexOf("url=", mr);
                if (u > 0) {
                    int s = u + 4; char q = html.charAt(s); int e;
                    if (q == '"' || q == '\'') { s++; e = html.indexOf(q, s); } else e = html.indexOf(">", s);
                    if (e > s) { String l = html.substring(s, e).trim(); if (l.startsWith("http")) return l; }
                }
            }
            for (String key : new String[]{"window.location.href", "location.href", "window.location"}) {
                int ji = low.indexOf(key);
                if (ji > 0) {
                    int h = html.indexOf("http", ji);
                    if (h > 0 && h - ji < 200) {
                        int e1 = html.indexOf("\"", h), e2 = html.indexOf("'", h);
                        if (e2 > 0 && (e1 < 0 || e2 < e1)) e1 = e2;
                        if (e1 > h && e1 - h < 2000) return html.substring(h, e1);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String attr(String tag, String name) {
        int i = tag.indexOf(name + "=\"");
        if (i < 0) return null;
        int s = i + name.length() + 2, e = tag.indexOf("\"", s);
        return e > s ? tag.substring(s, e) : null;
    }

    // ---------- synced rules for the UI / helper layer (parsing lives in LegendNet) ----------

    /** Read-only snapshot of the last synced button config. Never null; empty before the first sync. */
    public static final class Rules {
        public final int rev;
        public final String tier;
        public final List<LegendNet.PanelButton> buttons;
        public final List<LegendNet.DynamicButton> dynamicButtons;
        private final String token;

        private Rules(int rev, String tier, List<LegendNet.PanelButton> buttons,
                      List<LegendNet.DynamicButton> dynamicButtons, String token) {
            this.rev = rev;
            this.tier = tier;
            this.buttons = buttons;
            this.dynamicButtons = dynamicButtons;
            this.token = token;
        }

        /** The button with this id (for a "run_button" dynamic button), or null. */
        public LegendNet.PanelButton button(int id) {
            for (LegendNet.PanelButton b : buttons) if (b.id == id) return b;
            return null;
        }

        /** The unlocked button whose custom or Original file is this URL, or null. */
        public LegendNet.PanelButton buttonForUrl(String url) {
            String u = url == null ? "" : url.trim();
            if (u.isEmpty()) return null;
            for (LegendNet.PanelButton b : buttons) {
                if (!b.locked && (u.equals(b.json.optString("mod_url", "").trim())
                        || u.equals(b.json.optString("original_url", "").trim()))) return b;
            }
            return null;
        }

        public List<LegendNet.DynamicButton> enabledDynamicButtons() {
            List<LegendNet.DynamicButton> out = new ArrayList<>();
            for (LegendNet.DynamicButton d : dynamicButtons) if (d.enabled) out.add(d);
            return Collections.unmodifiableList(out);
        }
    }

    private static final Rules NO_RULES = new Rules(0, "",
            Collections.<LegendNet.PanelButton>emptyList(), Collections.<LegendNet.DynamicButton>emptyList(), "");
    private static volatile Rules current = NO_RULES;

    /** Rules of the logged-in session; empty after logout or a key change. */
    public static Rules rules() {
        Rules r = current;
        return r != NO_RULES && r.token.equals(LegendNet.token()) ? r : NO_RULES;
    }

    /**
     * Sync the rules from the server. Blocking: call off the main thread.
     * Returns false on failure, in which case the previous rules of this session are kept.
     */
    public static synchronized boolean refreshRules() {
        Rules old = rules();
        String token = LegendNet.token();
        LegendNet.Config c = LegendNet.fetchConfig(old.rev, old.tier);
        if (c == null || !token.equals(LegendNet.token())) return false;
        if (!c.same) current = new Rules(c.rev, c.tier, c.buttons, c.dynamicButtons, token);
        return true;
    }

    /** Call when a button is tapped. Does nothing unless it has a close_app rule. */
    public static void dispatchTap(LegendNet.PanelButton b) {
        if (b != null) LegendNet.dispatch(b.closeApp);
    }

    public static void dispatchTap(LegendNet.DynamicButton d) {
        if (d != null && d.enabled) LegendNet.dispatch(d.closeApp);
    }
}
