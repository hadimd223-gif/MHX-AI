package com.mhx.loader;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Server calls shared by the floating box (OverlayService) and the module page (MainActivity). */
public class Api {
    public static class Auth {
        public boolean ok;
        public String error = "";          // invalid_license / expired / device_limit / too_many_tries / NETWORK ...
        public long expires = 0;           // epoch seconds, 0 = no expiry
        public String pin = "", telegram = "";
        public JSONArray payloads = new JSONArray();
    }

    public interface Progress { void onBytes(long done, long total); }

    public static SharedPreferences prefs(Context c) { return c.getSharedPreferences("mhx", Context.MODE_PRIVATE); }

    public static String deviceId(Context c) {
        String id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
        return id == null ? "unknown" : id;
    }

    private static HttpURLConnection open(String server, String path) throws Exception {
        String u = path.startsWith("http") ? path : server + path;
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        return c;
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String l;
            while ((l = r.readLine()) != null) sb.append(l);
        }
        return sb.toString();
    }

    private static JSONObject post(String server, String path, JSONObject body) throws Exception {
        HttpURLConnection c = open(server, path);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes("UTF-8")); }
        int rc = c.getResponseCode();
        return new JSONObject(readAll(rc >= 400 ? c.getErrorStream() : c.getInputStream()));
    }

    /** Check the password on the server (registers this phone on first use). Never throws: network problems -> error NETWORK. */
    public static Auth activate(String server, String code, String device) {
        Auth a = new Auth();
        try {
            JSONObject b = new JSONObject();
            b.put("license", code);
            b.put("device_id", device);
            JSONObject j = post(server, "/api/ai/activate", b);
            if (j.optBoolean("ok")) {
                a.ok = true;
                a.expires = j.isNull("expires_at") ? 0 : (long) j.optDouble("expires_at", 0);
                a.pin = j.optString("support_pin", "");
                a.telegram = j.optString("telegram", "");
                JSONArray p = j.optJSONArray("payloads");
                if (p != null) a.payloads = p;
            } else {
                a.error = j.optString("error", "unknown");
            }
        } catch (Exception e) {
            a.error = "NETWORK";
        }
        return a;
    }

    /** Files tab: {categories:[{id,name,kind,files:[...]}], telegram, support_pin, expires_at}. */
    public static JSONObject library(String server, String code, String device) throws Exception {
        JSONObject b = new JSONObject();
        b.put("license", code);
        b.put("device_id", device);
        JSONObject j = post(server, "/api/ai/library", b);
        if (!j.optBoolean("ok")) throw new Exception(pretty(j.optString("error", "unknown")));
        return j;
    }

    /** Module ZIPs the admin published (needs a valid password). */
    public static JSONArray modules(String server, String code, String device) throws Exception {
        JSONObject b = new JSONObject();
        b.put("license", code);
        b.put("device_id", device);
        JSONObject j = post(server, "/api/ai/modules", b);
        if (!j.optBoolean("ok")) throw new Exception(pretty(j.optString("error", "unknown")));
        JSONArray m = j.optJSONArray("modules");
        return m == null ? new JSONArray() : m;
    }

    /** Download with licence + phone headers. Returns false on any non-200. */
    public static boolean download(String server, String path, String code, String device, File out, Progress pr) throws Exception {
        HttpURLConnection c = open(server, path);
        c.setRequestProperty("X-AI-License", code);
        c.setRequestProperty("X-AI-Device", device);
        if (c.getResponseCode() != 200) return false;
        long total = c.getContentLengthLong();
        try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            long done = 0;
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                done += n;
                if (pr != null) pr.onBytes(done, total);
            }
        }
        return true;
    }

    public static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    public static String pretty(String err) {
        switch (err) {
            case "invalid_license": return "Wrong password";
            case "expired": return "This password has expired";
            case "device_limit": return "Phone limit reached for this password";
            case "device_not_registered": return "This phone is not registered for this password";
            case "too_many_tries": return "Too many tries, wait a few minutes";
            case "missing_fields": return "Enter the password";
            case "NETWORK": return "No internet / server not reachable";
            default: return err;
        }
    }
}
