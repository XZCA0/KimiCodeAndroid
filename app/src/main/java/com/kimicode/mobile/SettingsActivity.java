package com.kimicode.mobile;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends BaseActivity {

    private CheckBox cbAutoUpdate;
    private CheckBox cbAutostart;
    private CheckBox cbWakeLock;
    private EditText etManifest;
    private EditText etApkUrl;
    private TextView tvInfo;
    private TextView tvPowerStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        cbAutoUpdate = findViewById(R.id.cbAutoUpdate);
        cbAutostart = findViewById(R.id.cbAutostart);
        cbWakeLock = findViewById(R.id.cbWakeLock);
        etManifest = findViewById(R.id.etPluginManifest);
        etApkUrl = findViewById(R.id.etApkUrl);
        tvInfo = findViewById(R.id.tvInfo);
        tvPowerStatus = findViewById(R.id.tvPowerStatus);

        cbAutoUpdate.setChecked(Prefs.getBool(this, Prefs.AUTO_UPDATE, true));
        cbAutostart.setChecked(Prefs.getBool(this, Prefs.AUTOSTART, false));
        etManifest.setText(Prefs.getStr(this, Prefs.PLUGIN_MANIFEST, Prefs.DEFAULT_MANIFEST));
        etApkUrl.setText(Prefs.getStr(this, Prefs.APK_URL, ""));
        cbWakeLock.setChecked(Prefs.getBool(this, Prefs.WAKE_LOCK, true));

        tvInfo.setText("Kimi Code 版本：" + Prefs.getStr(this, Prefs.TOKEN, "").substring(0, Math.min(8, Prefs.getStr(this, Prefs.TOKEN, "").length())) + "…\n端口：" + Prefs.getStr(this, Prefs.PORT, "58627"));

        cbWakeLock.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setBool(this, Prefs.WAKE_LOCK, checked);
            applyWakeLockState(checked);
            updatePowerStatus();
        });

        ((Button) findViewById(R.id.btnBatteryOpt)).setOnClickListener(v -> {
            if (DeviceUtils.batteryOptimizationIgnored(this)) {
                Toast.makeText(this, "已忽略电池优化，后台不受系统限制", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                startActivity(DeviceUtils.batteryOptimizationIntent(this));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                } catch (Exception e2) {
                    Toast.makeText(this, "请在系统设置 → 电池 → 电池优化 中允许本应用", Toast.LENGTH_LONG).show();
                }
            }
        });

        ((Button) findViewById(R.id.btnAutostart)).setOnClickListener(v -> {
            boolean ok = DeviceUtils.openAutostart(this);
            Toast.makeText(this, ok ? "已打开后台/自启动设置，请允许 Kimi web 自启动与后台运行"
                    : "未找到厂商后台设置，请在系统设置中手动允许", Toast.LENGTH_LONG).show();
        });

        ((Button) findViewById(R.id.btnSave)).setOnClickListener(v -> {
            Prefs.setBool(this, Prefs.AUTO_UPDATE, cbAutoUpdate.isChecked());
            Prefs.setBool(this, Prefs.AUTOSTART, cbAutostart.isChecked());
            Prefs.setStr(this, Prefs.PLUGIN_MANIFEST, etManifest.getText().toString().trim());
            Prefs.setStr(this, Prefs.APK_URL, etApkUrl.getText().toString().trim());
            applyWakeLockState(cbWakeLock.isChecked());
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
        });

        ((Button) findViewById(R.id.btnCheckUpdate)).setOnClickListener(v -> {
            tvInfo.setText("正在检查 Kimi Code 更新…");
            KimiEngine.checkUpdate(this, (exit, out, err) -> {
                String result = out == null ? "" : out.trim();
                if (result.contains("UPDATED")) {
                    tvInfo.setText("Kimi Code 已更新到最新版，重启 App 后生效。");
                } else if (result.contains("CURRENT=")) {
                    tvInfo.setText("版本信息：" + result + "\n" + (result.contains("LATEST=") ? "" : "无法获取最新版本"));
                } else {
                    tvInfo.setText("检查失败：" + (err == null ? "未知错误" : err.trim()));
                }
            });
            String apk = etApkUrl.getText().toString().trim();
            if (!apk.isEmpty()) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(apk)));
                } catch (Exception ignored) { }
            }
        });

        ((Button) findViewById(R.id.btnReset)).setOnClickListener(v -> {
            KimiEngine.stopService(this, (exit, out, err) -> {
                Prefs.setStr(this, Prefs.TOKEN, "");
                Toast.makeText(this, "本地服务已停止，重新打开 App 会再次自动安装/启动", Toast.LENGTH_LONG).show();
            });
        });
    }

    /** 唤醒锁开关生效：已运行则刷新服务，开启但服务未运行则拉起常驻服务 */
    private void applyWakeLockState(boolean enabled) {
        Intent si = new Intent(this, KimiKeepAliveService.class).setAction(KimiKeepAliveService.ACTION_REFRESH);
        try {
            if (KimiKeepAliveService.isRunning()) {
                startService(si);
            } else if (enabled) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(si);
                else startService(si);
            }
        } catch (Exception ignored) {
        }
    }

    private void updatePowerStatus() {
        boolean ignored = DeviceUtils.batteryOptimizationIgnored(this);
        boolean lock = Prefs.getBool(this, Prefs.WAKE_LOCK, true);
        tvPowerStatus.setText("电池优化：" + (ignored ? "已忽略（后台不受限）" : "未忽略（建议点「忽略电池优化」）")
                + "\n唤醒锁：" + (lock ? "已启用（CPU 持续运行，状态栏常驻）" : "已关闭")
                + "\n后台自启动：若系统仍杀后台，请点「厂商后台自启动设置」允许自启动");
    }

    @Override
    protected void onResume() {
        super.onResume();
        updatePowerStatus();
    }
}
