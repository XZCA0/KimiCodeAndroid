package com.kimicode.mobile;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机自启：仅启动本地服务守护，界面仍由用户打开 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                && Prefs.getBool(context, Prefs.AUTOSTART, false)) {
            try {
                context.startService(new Intent(context, KimiKeepAliveService.class));
            } catch (Exception ignored) {
            }
        }
    }
}
