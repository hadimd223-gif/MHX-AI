package top.niunaijun.blackbox.core.system.pm;

import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.utils.FileUtils;

/** Split-APK bundles (.apks / .xapk / .apkm) and OBB files. */
final class BundleInstaller {
    private static final Pattern OBB = Pattern.compile("(?:main|patch)\\.\\d+\\.([A-Za-z0-9_.]+)\\.obb");
    private static final String[] ABIS = {"arm64_v8a", "armeabi_v7a", "armeabi", "x86_64", "x86"};

    File base;
    // bundle has per-ABI splits, but none for this box
    private boolean sawAbiSplit;
    private boolean sawMyAbiSplit;

    boolean isWrongAbi() {
        return sawAbiSplit && !sawMyAbiSplit;
    }
    final List<File> splits = new ArrayList<>();
    final List<File> obbs = new ArrayList<>();

    static boolean isBundle(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            if (zip.getEntry("AndroidManifest.xml") != null) return false;
            Enumeration<? extends ZipEntry> e = zip.entries();
            while (e.hasMoreElements()) {
                if (e.nextElement().getName().endsWith(".apk")) return true;
            }
        } catch (IOException ignored) {
        }
        return false;
    }

    static BundleInstaller extract(File file, File dir) throws IOException {
        BundleInstaller out = new BundleInstaller();
        FileUtils.mkdirs(dir);
        String abi = Build.SUPPORTED_ABIS[0].replace('-', '_');
        if (!BlackBoxCore.is64Bit()) abi = "armeabi_v7a";
        try (ZipFile zip = new ZipFile(file)) {
            Enumeration<? extends ZipEntry> e = zip.entries();
            while (e.hasMoreElements()) {
                ZipEntry entry = e.nextElement();
                // only the file name is used, so entries cannot escape dir
                String name = new File(entry.getName()).getName();
                boolean apk = name.endsWith(".apk");
                if (entry.isDirectory() || (!apk && !name.endsWith(".obb"))) continue;
                if (apk && isAbiSplit(name)) {
                    out.sawAbiSplit = true;
                    if (isOtherAbi(name, abi)) continue;
                    out.sawMyAbiSplit = true;
                }
                File target = new File(dir, name);
                FileUtils.copyFile(zip.getInputStream(entry), target);
                if (!apk) {
                    out.obbs.add(target);
                } else if (isSplitName(name)) {
                    out.splits.add(target);
                } else if (out.base == null || name.equals("base.apk") || target.length() > out.base.length()) {
                    if (out.base != null) out.splits.add(out.base);
                    out.base = target;
                } else {
                    out.splits.add(target);
                }
            }
        }
        if (out.base == null) throw new IOException("Bundle has no base APK");
        return out;
    }

    private static boolean isSplitName(String name) {
        return name.startsWith("config.") || name.startsWith("split_");
    }

    private static boolean isAbiSplit(String name) {
        for (String abi : ABIS) {
            if (name.endsWith("config." + abi + ".apk") || name.endsWith("config_" + abi + ".apk")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOtherAbi(String name, String mine) {
        for (String abi : ABIS) {
            if (name.endsWith("config." + abi + ".apk") || name.endsWith("config_" + abi + ".apk")) {
                return !abi.equals(mine);
            }
        }
        return false;
    }

    static File obbDir(String pkg, int userId) {
        return new File(BEnvironment.getExternalUserDir(userId), "Android/obb/" + pkg);
    }

    static void copyObb(File obb, String pkg, int userId) throws IOException {
        File dir = obbDir(pkg, userId);
        FileUtils.mkdirs(dir);
        FileUtils.copyFile(obb, new File(dir, obb.getName()));
    }

    /** Cloning an installed app: copy its OBB if Android lets us read it. */
    static void copyHostObb(String pkg, int userId) {
        File[] files = new File(Environment.getExternalStorageDirectory(), "Android/obb/" + pkg).listFiles();
        if (files == null) return;
        for (File obb : files) {
            try {
                if (obb.isFile()) copyObb(obb, pkg, userId);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    static String displayName(String uri) {
        try (Cursor c = BlackBoxCore.getContext().getContentResolver().query(Uri.parse(uri),
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Package name if this is an OBB file name, else null. */
    static String obbPackage(String name) {
        if (name == null) return null;
        Matcher m = OBB.matcher(name);
        return m.matches() ? m.group(1) : null;
    }
}
