package com.kimicode.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** App 自身插件市场：从 JSON 清单加载插件，安装后在 WebView 中运行 */
public class PluginsActivity extends BaseActivity {

    static class Plugin {
        String id, name, version, desc, url;
        Plugin(JSONObject o) {
            id = o.optString("id", "");
            name = o.optString("name", id);
            version = o.optString("version", "1.0");
            desc = o.optString("desc", "");
            url = o.optString("url", "");
        }
        String label() {
            return name + "  v" + version + "\n" + desc;
        }
    }

    private EditText etManifestUrl;
    private ListView lvAvailable;
    private ListView lvInstalled;
    private TextView tvMsg;
    private final List<Plugin> available = new ArrayList<>();
    private final List<Plugin> installed = new ArrayList<>();
    private ArrayAdapter<String> availableAdapter;
    private ArrayAdapter<String> installedAdapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_plugins);

        etManifestUrl = findViewById(R.id.etManifestUrl);
        lvAvailable = findViewById(R.id.lvAvailable);
        lvInstalled = findViewById(R.id.lvInstalled);
        tvMsg = findViewById(R.id.tvPluginMsg);
        etManifestUrl.setText(Prefs.getStr(this, Prefs.PLUGIN_MANIFEST, Prefs.DEFAULT_MANIFEST));

        ((Button) findViewById(R.id.btnBack)).setOnClickListener(v -> finish());

        availableAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        installedAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        lvAvailable.setAdapter(availableAdapter);
        lvInstalled.setAdapter(installedAdapter);

        lvAvailable.setOnItemClickListener((parent, view, pos, id) -> {
            Plugin p = available.get(pos);
            new AlertDialog.Builder(this)
                    .setTitle("安装 " + p.name)
                    .setMessage(p.desc + "\n\n来源：" + p.url)
                    .setPositiveButton("安装", (d, i) -> install(p))
                    .setNegativeButton("取消", null)
                    .show();
        });

        lvInstalled.setOnItemClickListener((parent, view, pos, id) -> {
            Plugin p = installed.get(pos);
            Intent it = new Intent(this, WebPluginActivity.class);
            it.putExtra("title", p.name);
            it.putExtra("url", p.url);
            startActivity(it);
        });
        lvInstalled.setOnItemLongClickListener((parent, view, pos, id) -> {
            new AlertDialog.Builder(this)
                    .setTitle("卸载插件")
                    .setMessage("确定卸载 " + installed.get(pos).name + " ？")
                    .setPositiveButton("卸载", (d, i) -> uninstall(pos))
                    .setNegativeButton("取消", null)
                    .show();
            return true;
        });

        loadInstalled();
        loadManifest(etManifestUrl.getText().toString().trim());
    }

    private void loadManifest(String url) {
        tvMsg.setText("正在加载插件清单…");
        new Thread(() -> {
            String json = null;
            if (!url.isEmpty()) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(5000);
                    conn.setRequestMethod("GET");
                    if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                        json = readAll(conn.getInputStream());
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
            if (json == null || json.isEmpty()) {
                try {
                    InputStream in = getAssets().open("plugins.json");
                    json = readAll(in);
                    in.close();
                    tvMsg.post(() -> tvMsg.setText("远程清单不可用，已加载内置插件清单"));
                } catch (Exception e) {
                    json = "{\"plugins\":[]}";
                }
            }
            final String result = json;
            runOnUiThread(() -> parseAndShow(result));
        }).start();
    }

    private void parseAndShow(String json) {
        available.clear();
        try {
            JSONObject root = new JSONObject(json);
            JSONArray arr = root.optJSONArray("plugins");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    available.add(new Plugin(arr.getJSONObject(i)));
                }
            }
        } catch (Exception e) {
            tvMsg.setText("插件清单解析失败：" + e.getMessage());
        }
        availableAdapter.clear();
        for (Plugin p : available) availableAdapter.add(p.label());
        availableAdapter.notifyDataSetChanged();
        if (!available.isEmpty()) tvMsg.setText("共 " + available.size() + " 个可安装插件");
    }

    private String installedJson() {
        return Prefs.getStr(this, Prefs.INSTALLED_PLUGINS, "[]");
    }

    private void loadInstalled() {
        installed.clear();
        try {
            JSONArray arr = new JSONArray(installedJson());
            for (int i = 0; i < arr.length(); i++) installed.add(new Plugin(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
        refreshInstalled();
    }

    private void refreshInstalled() {
        installedAdapter.clear();
        for (Plugin p : installed) installedAdapter.add(p.label());
        installedAdapter.notifyDataSetChanged();
    }

    private void install(Plugin p) {
        for (Plugin x : installed) if (x.id.equals(p.id)) {
            Toast.makeText(this, "该插件已安装", Toast.LENGTH_SHORT).show();
            return;
        }
        installed.add(p);
        saveInstalled();
        refreshInstalled();
        Toast.makeText(this, "已安装 " + p.name, Toast.LENGTH_SHORT).show();
    }

    private void uninstall(int pos) {
        installed.remove(pos);
        saveInstalled();
        refreshInstalled();
        Toast.makeText(this, "已卸载", Toast.LENGTH_SHORT).show();
    }

    private void saveInstalled() {
        JSONArray arr = new JSONArray();
        for (Plugin p : installed) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", p.id); o.put("name", p.name); o.put("version", p.version);
                o.put("desc", p.desc); o.put("url", p.url);
            } catch (Exception ignored) {}
            arr.put(o);
        }
        Prefs.setStr(this, Prefs.INSTALLED_PLUGINS, arr.toString());
    }

    private static String readAll(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line).append('\n');
        r.close();
        return sb.toString();
    }
}
