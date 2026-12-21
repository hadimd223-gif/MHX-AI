package com.mhx.loader;

import java.io.File;
import java.util.zip.ZipFile;

/** Flashes a Magisk / KernelSU / APatch module ZIP with root (same as "Install from storage"), then the phone needs a reboot. */
public class ModuleInstaller {
    private static final String TMP = "/data/local/tmp/mhx_mod_install.zip";
    private static final String LOG = "/data/local/tmp/mhx_mod_install.log";

    /** Looks like a real module ZIP (PK header + module.prop inside). Returns null if fine, else the problem. */
    public static String check(File zip) {
        try (ZipFile z = new ZipFile(zip)) {
            if (z.getEntry("module.prop") == null) return "not a module ZIP (module.prop missing)";
            return null;
        } catch (Exception e) {
            return "not a valid ZIP file";
        }
    }

    /** null = flashed OK (reboot to activate). Otherwise the reason; the ZIP is then left in Download for a manual install. */
    public static String install(File zip, String displayName) {
        String q = RootUtil.q(TMP);
        RootUtil.Res cp = RootUtil.su("cp -f " + RootUtil.q(zip.getAbsolutePath()) + " " + q + " && chmod 644 " + q + " && echo CP_OK", 120000L);
        if (!cp.out.contains("CP_OK")) return "root could not read the downloaded file (is root granted?)";

        String z = "Z=" + q + "; L=" + RootUtil.q(LOG) + "; ";
        String script = z
                + "for M in magisk /data/adb/magisk/magisk /debug_ramdisk/magisk /sbin/magisk; do "
                + "  if command -v $M >/dev/null 2>&1 || [ -x $M ]; then $M --install-module \"$Z\" >\"$L\" 2>&1; echo MHX_RC=$?; echo MHX_TOOL=magisk; tail -n 4 \"$L\"; exit 0; fi; done; "
                + "for K in /data/adb/ksud ksud; do "
                + "  if command -v $K >/dev/null 2>&1 || [ -x $K ]; then $K module install \"$Z\" >\"$L\" 2>&1; echo MHX_RC=$?; echo MHX_TOOL=ksu; tail -n 4 \"$L\"; exit 0; fi; done; "
                + "for A in /data/adb/apd apd; do "
                + "  if command -v $A >/dev/null 2>&1 || [ -x $A ]; then $A module install \"$Z\" >\"$L\" 2>&1; echo MHX_RC=$?; echo MHX_TOOL=apatch; tail -n 4 \"$L\"; exit 0; fi; done; "
                + "echo MHX_NOTOOL";
        RootUtil.Res r = RootUtil.su(script, 600000L);
        boolean ok = r.out.contains("MHX_RC=0");
        String why = r.out.contains("MHX_NOTOOL") ? "no Magisk / KernelSU / APatch command found" : r.out.replace('\n', ' ');
        RootUtil.su("rm -f " + q + " " + RootUtil.q(LOG), 15000L);
        if (ok) return null;

        String safe = (displayName == null ? "module.zip" : displayName).replaceAll("[^A-Za-z0-9._-]", "_");
        RootUtil.su("mkdir -p /sdcard/Download; cp -f " + RootUtil.q(zip.getAbsolutePath()) + " " + RootUtil.q("/sdcard/Download/" + safe), 60000L);
        return "auto flash failed (" + (why.length() > 160 ? why.substring(0, 160) : why) + "). ZIP saved in Download/" + safe + " - install it from Magisk > Modules.";
    }

    public static void reboot() {
        RootUtil.su("svc power reboot || reboot", 15000L);
    }
}
