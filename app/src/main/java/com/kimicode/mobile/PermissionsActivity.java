package com.kimicode.mobile;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 手机权限与 Agent 直接操控能力：无障碍服务、麦克风、存储、通知、Root 说明 */
public class PermissionsActivity extends BaseActivity {

    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 28, 32, 28);
        scroll.addView(root);
        setContentView(scroll);

        root.addView(text("手机权限与 Agent 能力", 22, Color.WHITE));
        TextView desc = text("开启下面的「直接操控手机」后，Kimi Agent 就能像人一样点击、输入、滑动、读屏、启动应用。所有操作都经你主动授权，仅在本机生效。", 14, Color.LTGRAY);
        desc.setPadding(0, 12, 0, 6);
        root.addView(desc);

        // ---- 直接操控手机（无障碍服务）----
        root.addView(text("① 直接操控手机（核心）", 16, Color.WHITE));
        TextView a11yNote = text("开启无障碍服务后，Agent 才能点击屏幕、输入文字、读取界面、启动 App、按 Home/返回键。这是非 root 手机上合规的最强操控能力。", 13, Color.LTGRAY);
        a11yNote.setPadding(0, 6, 0, 4);
        root.addView(a11yNote);
        Button a11y = button("开启无障碍服务（Agent 直接操控手机）");
        a11y.setOnClickListener(v -> {
            try { startActivity(DeviceUtils.accessibilitySettings(this)); }
            catch (Exception e) { Toast.makeText(this, "请到 系统设置 → 无障碍 中手动开启", Toast.LENGTH_LONG).show(); }
        });
        root.addView(a11y);

        // ---- Root / Shizuku 说明 ----
        root.addView(text("② 最高权限（Root）", 16, Color.WHITE));
        TextView rootNote = text("普通 App 无法自行获取 Root 最高权限。若设备已 root，Agent 可在 Ubuntu 内通过 su 执行真正的 root 命令；装了 Shizuku 也可获得更高授权。下方「检测 Root 状态」会如实报告。", 13, Color.LTGRAY);
        rootNote.setPadding(0, 6, 0, 4);
        root.addView(rootNote);
        Button rootBtn = button("检测 Root / Shizuku 状态");
        rootBtn.setOnClickListener(v -> {
            boolean su = DeviceUtils.suAvailable();
            String msg = su ? "设备已 root，su 可用 ✅"
                    : (DeviceUtils.rootDetected() ? "检测到 su 文件，但当前不可用（未授权/未 root）"
                    : "设备未 root；可用无障碍服务实现直接操控");
            if (DeviceUtils.shizukuInstalled(this)) msg += "\n已安装 Shizuku";
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            refreshStatus();
        });
        root.addView(rootBtn);

        // ---- 常规权限 ----
        root.addView(text("③ 常规权限", 16, Color.WHITE));
        Button mic = button("授权麦克风（语音）");
        mic.setOnClickListener(v -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 41));
        root.addView(mic);

        Button storage = button(Build.VERSION.SDK_INT >= 30 ? "授权全部文件访问（存储）" : "授权存储读写");
        storage.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 30) {
                try { startActivity(DeviceUtils.allFilesSettings(this)); }
                catch (Exception e) {
                    try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                    catch (Exception e2) { Toast.makeText(this, "请手动到系统设置中允许全部文件访问", Toast.LENGTH_LONG).show(); }
                }
            } else {
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE}, 42);
            }
        });
        root.addView(storage);

        if (Build.VERSION.SDK_INT >= 33) {
            Button notify = button("授权通知");
            notify.setOnClickListener(v -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 43));
            root.addView(notify);
        }

        status = text("", 14, Color.WHITE);
        status.setLineSpacing(4, 1.2f);
        status.setPadding(0, 14, 0, 0);
        root.addView(status);

        TextView usage = text("Agent 终端命令（在 Kimi 里让它执行）：\n" +
                "android control              操控/Root 能力状态\n" +
                "android tap <x> <y>           点击坐标\n" +
                "android swipe <x1> <y1> <x2> <y2>  滑动\n" +
                "android click <文字>          按文字点击\n" +
                "android type <文字>           输入文字\n" +
                "android keyboard <show|hide>  弹出/收起键盘\n" +
                "android scroll <up|down>      滚动\n" +
                "android dump                  读取屏幕控件\n" +
                "android current               当前应用\n" +
                "android key <home|back|...>   全局按键\n" +
                "android launch <应用名>       启动应用\n" +
                "android apps [关键词]         应用列表\n" +
                "android screenshot [路径]     截图\n" +
                "android root                  Root/Shizuku 状态\n" +
                "—— 基础能力 ——\n" +
                "android info / permissions   设备/权限信息\n" +
                "android storage [目录]       列出共享存储\n" +
                "android read <文件>          读取文本\n" +
                "android write <文件> <内容>  写入存储\n" +
                "android record [秒数]        录音\n" +
                "android search <关键词>      浏览器搜索\n" +
                "android open <url>           读取网页\n" +
                "android view <url>           浏览器打开", 12, Color.LTGRAY);
        usage.setTypeface(Typeface.MONOSPACE);
        usage.setPadding(0, 20, 0, 0);
        root.addView(usage);
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setVisibility(View.VISIBLE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 10;
        b.setLayoutParams(lp);
        return b;
    }

    private void refreshStatus() {
        if (status == null) return;
        status.setText("状态一览：\n"
                + "无障碍（直接操控）：" + DeviceUtils.yesNo(DeviceUtils.accessibilityEnabled(this)) + "\n"
                + "服务运行中：" + DeviceUtils.yesNo(KimiAccessibilityService.isEnabled()) + "\n"
                + "su 可用（已 root）：" + DeviceUtils.yesNo(DeviceUtils.suAvailable()) + "\n"
                + "Shizuku：" + DeviceUtils.yesNo(DeviceUtils.shizukuInstalled(this)) + "\n"
                + "麦克风：" + DeviceUtils.yesNo(DeviceUtils.micGranted(this)) + "\n"
                + "共享存储：" + DeviceUtils.yesNo(DeviceUtils.storageGranted(this)) + "\n"
                + "通知：" + DeviceUtils.yesNo(DeviceUtils.notificationsGranted(this)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }
}
