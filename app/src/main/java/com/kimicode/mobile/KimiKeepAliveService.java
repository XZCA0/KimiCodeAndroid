package com.kimicode.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 前台保活：持有 proot + kimi web 进程，掉线自动拉起；可选持有唤醒锁（状态栏常驻） */
public class KimiKeepAliveService extends Service {

    public static final String ACTION_REFRESH = "com.kimicode.mobile.action.REFRESH";
    private static final String CHANNEL_ID = "kimi_keepalive";
    private static final int NOTIFICATION_ID = 2026;
    private static volatile boolean running = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wakeLock;
    private final Runnable checker = new Runnable() {
        @Override
        public void run() {
            // 网络检测放到后台线程，避免 NetworkOnMainThreadException 导致误判掉线
            worker.execute(() -> {
                final boolean alive = isAlive();
                handler.post(() -> {
                    if (!alive) restart();
                    handler.postDelayed(this, 15000L);
                });
            });
        }
    };

    public static boolean isRunning() {
        return running;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        startAsForeground();
        applyWakeLock();
        handler.post(checker);
    }

    private void startAsForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Kimi web 后台服务", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("保持 Ubuntu 中的 Kimi Code Web 服务运行");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        startForeground(NOTIFICATION_ID, buildNotification());
    }

    private Notification buildNotification() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_IMMUTABLE;
        Intent open = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);
        boolean lock = Prefs.getBool(this, Prefs.WAKE_LOCK, true);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        return b
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Kimi web")
                .setContentText(lock ? "后台守护中 · 唤醒锁已启用" : "后台守护中")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    /** 根据开关持有/释放 CPU 唤醒锁，让后台的 Ubuntu 与 kimi web 不被休眠 */
    private void applyWakeLock() {
        boolean want = Prefs.getBool(this, Prefs.WAKE_LOCK, true);
        try {
            if (want) {
                if (wakeLock == null) {
                    PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                    if (pm != null) {
                        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KimiWeb:keepalive");
                        wakeLock.setReferenceCounted(false);
                    }
                }
                if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
            } else if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                try { nm.notify(NOTIFICATION_ID, buildNotification()); } catch (Exception ignored) {}
            }
        }
    }

    private boolean isAlive() {
        if (!KimiEngine.isWebProcessAlive()) return false;
        String port = Prefs.getStr(this, Prefs.PORT, "58627");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/").openConnection();
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(1500);
            int code = conn.getResponseCode();
            return code > 0 && code < 500;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void restart() {
        KimiEngine.startWeb(this, new KimiEngine.WebCallback() {
            @Override
            public void onReady(String token, int port) {
                Prefs.setStr(getApplicationContext(), Prefs.TOKEN, token);
                Prefs.setStr(getApplicationContext(), Prefs.PORT, String.valueOf(port));
            }

            @Override
            public void onFail(String reason) {
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        applyWakeLock();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(checker);
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
