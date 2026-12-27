package top.niunaijun.blackbox.core.system.pm.installer;


import java.io.File;
import java.io.IOException;

import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.pm.BPackageSettings;
import top.niunaijun.blackbox.entity.pm.InstallOption;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.NativeUtils;

/**
 * Created by Milk on 4/24/21.
 * * ∧＿∧
 * (`･ω･∥
 * 丶　つ０
 * しーＪ
 * 此处无Bug
 * 拷贝文件相关
 */
public class CopyExecutor implements Executor {

    @Override
    public int exec(BPackageSettings ps, InstallOption option, int userId) {
        try {
            if (!option.isFlag(InstallOption.FLAG_SYSTEM)) {
                NativeUtils.copyNativeLib(new File(ps.pkg.baseCodePath), BEnvironment.getAppLibDir(ps.pkg.packageName));
                String[] splits = ps.pkg.applicationInfo.splitSourceDirs;
                if (splits != null) {
                    for (String split : splits) {
                        NativeUtils.copyNativeLib(new File(split), BEnvironment.getAppLibDir(ps.pkg.packageName));
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            return -1;
        }
        if (option.isFlag(InstallOption.FLAG_STORAGE)) {
            // 外部安装
            File origFile = new File(ps.pkg.baseCodePath);
            File newFile = BEnvironment.getBaseApkDir(ps.pkg.packageName);
            try {
                if (newFile.exists() && !newFile.equals(origFile)) newFile.delete();
                if (option.isFlag(InstallOption.FLAG_URI_FILE)) {
                    boolean b = FileUtils.renameTo(origFile, newFile);
                    if (!b) {
                        FileUtils.copyFile(origFile, newFile);
                    }
                } else {
                    FileUtils.copyFile(origFile, newFile);
                }
                // update baseCodePath
                ps.pkg.baseCodePath = newFile.getAbsolutePath();
                newFile.setReadOnly();
                String[] splits = ps.pkg.applicationInfo.splitSourceDirs;
                if (splits != null) {
                    String[] copied = new String[splits.length];
                    for (int i = 0; i < splits.length; i++) {
                        File from = new File(splits[i]);
                        File to = new File(BEnvironment.getAppDir(ps.pkg.packageName), from.getName());
                        if (!to.equals(from)) {
                            to.delete();
                            FileUtils.copyFile(from, to);
                        }
                        to.setReadOnly();
                        copied[i] = to.getAbsolutePath();
                    }
                    ps.pkg.applicationInfo.splitSourceDirs = copied;
                    ps.pkg.applicationInfo.splitPublicSourceDirs = copied;
                }
            } catch (IOException e) {
                e.printStackTrace();
                return -1;
            }
        } else if (option.isFlag(InstallOption.FLAG_SYSTEM)) {
            // 系统安装
        }
        return 0;
    }
}
