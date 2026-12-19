package com.google.firebase.database;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

public class DataSnapshot {
    private final String key;
    private final Object val; // JSONObject / JSONArray / String / Number / Boolean / null

    DataSnapshot(String key, Object val) {
        this.key = key;
        this.val = (val == null || val == JSONObject.NULL) ? null : val;
    }

    public String getKey() { return key; }
    public boolean exists() { return val != null; }
    public boolean hasChild(String name) { return child(name).exists(); }

    public DataSnapshot child(String path) {
        Object cur = val;
        String last = key;
        for (String seg : path.split("/")) {
            if (seg.isEmpty()) continue;
            Object nx = null;
            if (cur instanceof JSONObject) nx = ((JSONObject) cur).opt(seg);
            else if (cur instanceof JSONArray) {
                JSONArray a = (JSONArray) cur;
                for (int i = 0; i < a.length() && nx == null; i++) {
                    Object o = a.opt(i);
                    if (seg.equals(keyOf(o, i))) nx = o;
                }
            }
            cur = nx; last = seg;
            if (cur == null) break;
        }
        return new DataSnapshot(last, cur);
    }

    private static String keyOf(Object o, int i) {
        if (o instanceof JSONObject && ((JSONObject) o).has("_id")) return ((JSONObject) o).optString("_id");
        return String.valueOf(i);
    }

    public Iterable<DataSnapshot> getChildren() {
        List<DataSnapshot> out = new ArrayList<>();
        if (val instanceof JSONObject) {
            JSONObject o = (JSONObject) val;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) { String k = it.next(); out.add(new DataSnapshot(k, o.opt(k))); }
        } else if (val instanceof JSONArray) {
            JSONArray a = (JSONArray) val;
            for (int i = 0; i < a.length(); i++) out.add(new DataSnapshot(keyOf(a.opt(i), i), a.opt(i)));
        }
        return out;
    }

    public Object getValue() {
        if (val instanceof JSONObject || val instanceof JSONArray) return null;
        return val;
    }

    @SuppressWarnings("unchecked")
    public <T> T getValue(Class<T> cls) {
        Object v = getValue();
        if (v == null) return null;
        try {
            if (cls == Boolean.class) return (T) Boolean.valueOf(String.valueOf(v));
            if (cls == String.class) return (T) String.valueOf(v);
            if (cls == Integer.class) return (T) Integer.valueOf(String.valueOf(v));
            if (cls == Long.class) return (T) Long.valueOf(String.valueOf(v));
        } catch (Throwable ignored) { return null; }
        return cls.isInstance(v) ? cls.cast(v) : null;
    }
}
