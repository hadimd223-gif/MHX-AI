package top.niunaijun.blackbox.core;

import top.niunaijun.blackbox.BlackBoxCore;

/**
 * Created by Milk on 4/30/21.
 * * ∧＿∧
 * (`･ω･∥
 * 丶　つ０
 * しーＪ
 * 此处无Bug
 */
public class CrashHandler implements Thread.UncaughtExceptionHandler {
    private Thread.UncaughtExceptionHandler mDefaultHandler;

    public static java.io.File logFile() {
        return new java.io.File(BlackBoxCore.getContext().getFilesDir(), "mhx_crash.txt");
    }

    private static void save(Throwable e) {
        try {
            java.io.File file = logFile();
            boolean append = file.length() < 60000;
            try (java.io.PrintWriter out = new java.io.PrintWriter(new java.io.FileWriter(file, append))) {
                out.println("---- " + new java.util.Date() + " pid " + android.os.Process.myPid()
                        + " app " + top.niunaijun.blackbox.app.BActivityThread.getAppPackageName());
                e.printStackTrace(out);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void create() {
        new CrashHandler();
    }

    public CrashHandler() {
        mDefaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(this);
    }

    @Override
    public void uncaughtException(Thread t, Throwable e) {
        save(e);
        if (BlackBoxCore.get().getExceptionHandler() != null) {
            BlackBoxCore.get().getExceptionHandler().uncaughtException(t, e);
        }
        mDefaultHandler.uncaughtException(t, e);
    }
}
