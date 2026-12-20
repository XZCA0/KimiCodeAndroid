package com.kimicode.mobile;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;

import java.io.File;

/** 手机权限与设备能力的统一判断；不包含也不伪造 root 提权 */
final class DeviceUtils {

    private static final String[][] AUTOSTART_COMPONENTS = {
            {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            {"com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"},
            {"com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
            {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"},
            {"com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"},
            {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"},
            {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
            {"com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"},
            {"com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"},
            {"com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"},
    };

    private DeviceUtils() {}

    static boolean micGranted(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean storageGranted(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
            return c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean notificationsGranted(Context c) {
        return Build.VERSION.SDK_INT < 33
                || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    /** 只检测设备是否已有 su 文件，不代表已授权 */
    static boolean rootDetected() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su", "/system/sd/xbin/su"};
        for (String p : paths) if (new File(p).canExecute()) return true;
        return false;
    }

    /** 真实探测 su 是否可用：执行 su -c id，得到 uid=0 才说明设备已 root 且已授权 */
    static boolean suAvailable() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", "id -u"});
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()));
            String line = r.readLine();
            int code = p.waitFor();
            return code == 0 && line != null && line.trim().equals("0");
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    /** 本 App 的无障碍服务是否已在系统设置里开启 */
    static boolean accessibilityEnabled(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flat == null) return false;
            String id = c.getPackageName() + "/" + KimiAccessibilityService.class.getName();
            String[] items = flat.split(":");
            for (String s : items) if (s.equalsIgnoreCase(id)) return true;
        } catch (Throwable ignored) {
        }
        return KimiAccessibilityService.isEnabled();
    }

    /** 打开系统无障碍设置页，让用户手动开启本 App 的操控服务 */
    static Intent accessibilitySettings(Context c) {
        return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
    }

    /** 检测是否安装了 Shizuku（可提供更高级别的 ADB 授权能力） */
    static boolean shizukuInstalled(Context c) {
        try {
            c.getPackageManager().getPackageInfo("moe.shizuku.privileged.api", 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static Intent allFilesSettings(Context c) {
        Intent i;
        if (Build.VERSION.SDK_INT >= 30) {
            i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + c.getPackageName()));
        } else {
            i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + c.getPackageName()));
        }
        return i;
    }

    /** 是否已加入电池优化白名单（忽略电池优化） */
    static boolean batteryOptimizationIgnored(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        }
        return true;
    }

    /** 申请忽略电池优化；系统不支持直接弹窗时回退到电池优化列表 */
    static Intent batteryOptimizationIntent(Context c) {
        Intent direct = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + c.getPackageName()));
        if (Build.VERSION.SDK_INT >= 33 || direct.resolveActivity(c.getPackageManager()) != null) return direct;
        return new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
    }

    /** 打开厂商的后台自启动 / 后台运行管理页，找不到则回退到应用详情 */
    static boolean openAutostart(Activity a) {
        for (String[] item : AUTOSTART_COMPONENTS) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(item[0], item[1]));
                a.startActivity(i);
                return true;
            } catch (Exception ignored) {
            }
        }
        try {
            a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + a.getPackageName())));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    static String yesNo(boolean b) { return b ? "已授权" : "未授权"; }
}
