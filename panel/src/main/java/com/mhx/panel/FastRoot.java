package com.mhx.panel;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * ONE persistent root shell (su --mount-master, falls back to plain su). Every command runs inside it, so there is no
 * process start / Magisk round-trip per command: snapshots, hash checks and copies of dozens of files are several times faster.
 * Each command runs in its own sub-shell, so `exit` or variables never leak. Dead / hung shell -> restarted automatically.
 */
final class FastRoot {
    private FastRoot() {}
    private static final Object LOCK = new Object();
    private static Process proc;
    private static OutputStream os;
    private static BufferedReader br;
    private static long seq = 0;

    private static boolean open() {
        close();
        String[][] tries = {{"su", "--mount-master"}, {"su"}};
        for (String[] t : tries) {
            try {
                Process p = new ProcessBuilder(t).redirectErrorStream(true).start();
                OutputStream o = p.getOutputStream();
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"));
                o.write("echo __MHX_UID__$(id -u)\n".getBytes("UTF-8"));
                o.flush();
                String l;
                boolean ok = false;
                while ((l = r.readLine()) != null) { if (l.contains("__MHX_UID__0")) { ok = true; break; } if (l.contains("__MHX_UID__")) break; }
                if (ok) { proc = p; os = o; br = r; return true; }
                p.destroy();
            } catch (Throwable ignored) { }
        }
        return false;
    }

    private static void close() {
        try { if (proc != null) proc.destroy(); } catch (Throwable ignored) { }
        proc = null; os = null; br = null;
    }

    /** Runs `cmd` as root, returns merged stdout+stderr and the exit code (code -1 = could not run / timeout). */
    static RootUtil.Res run(String cmd, long timeoutMs) {
        synchronized (LOCK) {
            for (int attempt = 0; attempt < 2; attempt++) {
                final RootUtil.Res res = new RootUtil.Res();
                try {
                    if (proc == null && !open()) break;
                    final String mark = "__MHX_END_" + (++seq) + "__";
                    final Process cur = proc;
                    final boolean[] finished = {false};
                    Thread wd = new Thread(new Runnable() { @Override public void run() {
                        try { Thread.sleep(timeoutMs); } catch (InterruptedException e) { return; }
                        if (!finished[0]) { try { cur.destroy(); } catch (Throwable ignored) { } }
                    } });
                    wd.setDaemon(true);
                    wd.start();
                    os.write(("(\n" + cmd + "\n) 2>&1\necho \"" + mark + ":$?\"\n").getBytes("UTF-8"));
                    os.flush();
                    StringBuilder sb = new StringBuilder();
                    String l;
                    boolean got = false;
                    while ((l = br.readLine()) != null) {
                        if (l.startsWith(mark + ":")) {
                            try { res.code = Integer.parseInt(l.substring(mark.length() + 1).trim()); } catch (Throwable ignored) { res.code = 0; }
                            got = true;
                            break;
                        }
                        sb.append(l).append('\n');
                    }
                    finished[0] = true;
                    wd.interrupt();
                    if (got) { res.out = sb.toString(); return res; }
                    close();                                   // shell died / timed out -> restart and retry once
                } catch (Throwable t) { close(); }
            }
            return RootUtil.su(cmd, timeoutMs);               // last resort: normal one-shot root
        }
    }
}
