package com.mhx.loader;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/** Puts a downloaded file into  Download/MHX Panel/  (the folder is created on the first save). */
public class FileSaver {
    public static final String FOLDER = "MHX Panel";

    /** @return null if saved, otherwise the reason */
    public static String save(Context ctx, File src, String name) {
        String safe = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (safe.isEmpty()) safe = "file.bin";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentResolver cr = ctx.getContentResolver();
                Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                try {   // same name saved earlier by this app -> replace it instead of "name (1)"
                    cr.delete(coll, MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                            new String[]{safe, "Download/" + FOLDER + "/"});
                } catch (Throwable ignored) { }
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime(safe));
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/" + FOLDER);
                Uri u = cr.insert(coll, v);
                if (u == null) return "could not create the file in Download";
                try (InputStream in = new FileInputStream(src); OutputStream o = cr.openOutputStream(u)) {
                    if (o == null) return "could not open the file for writing";
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                }
                return null;
            }
            // Android 8 / 9: no storage permission in this app -> root copies it
            String dir = "/sdcard/Download/" + FOLDER;
            RootUtil.Res r = RootUtil.su("mkdir -p " + RootUtil.q(dir) + " && cp -f " + RootUtil.q(src.getAbsolutePath()) + " "
                    + RootUtil.q(dir + "/" + safe) + " && chmod 666 " + RootUtil.q(dir + "/" + safe) + " && echo SAVE_OK", 60000L);
            return r.out.contains("SAVE_OK") ? null : "root could not copy the file to Download";
        } catch (Throwable e) {
            return e.getMessage() == null ? "save failed" : e.getMessage();
        }
    }

    private static String mime(String name) {
        int k = name.lastIndexOf('.');
        String ext = k < 0 ? "" : name.substring(k + 1).toLowerCase(Locale.ROOT);
        String m = ext.isEmpty() ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m == null ? "application/octet-stream" : m;
    }
}
