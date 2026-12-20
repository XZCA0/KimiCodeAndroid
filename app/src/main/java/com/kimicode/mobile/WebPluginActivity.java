package com.kimicode.mobile;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

/** 插件运行环境：WebView + JS 桥，插件可调用 Termux 命令与本地 Kimi Web */
public class WebPluginActivity extends BaseActivity {

    private WebView web;
    private String url;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_web_plugin);

        String title = getIntent().getStringExtra("title");
        url = getIntent().getStringExtra("url");
        ((TextView) findViewById(R.id.tvTitle)).setText(title == null ? "插件" : title);
        ((Button) findViewById(R.id.btnBack)).setOnClickListener(v -> finish());

        web = findViewById(R.id.webPlugin);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        web.addJavascriptInterface(new KimiBridge(), "KimiBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (u.startsWith("file:") || u.startsWith("http://127.0.0.1") || u.startsWith("data:")) return false;
                if (u.startsWith("http://") || u.startsWith("https://")) {
                    BrowserActivity.open(WebPluginActivity.this, u);
                    return true;
                }
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception ignored) {}
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient());

        if (url != null && !url.isEmpty()) web.loadUrl(url);
        else web.loadData("<h2>插件地址为空</h2>", "text/html", "UTF-8");
    }

    public class KimiBridge {
        @JavascriptInterface
        public String getToken() {
            return Prefs.getStr(WebPluginActivity.this, Prefs.TOKEN, "");
        }

        @JavascriptInterface
        public int getPort() {
            try { return Integer.parseInt(Prefs.getStr(WebPluginActivity.this, Prefs.PORT, "58627")); }
            catch (Exception e) { return 58627; }
        }

        @JavascriptInterface
        public void openKimiWeb() {
            String token = getToken();
            web.loadUrl("http://127.0.0.1:" + getPort() + "/#token=" + token);
        }

        @JavascriptInterface
        public void runCommand(String cmd) {
            UbuntuRunner.run(WebPluginActivity.this, cmd, (exit, out, err) -> {
                String msg = "exit=" + exit + "\n" + (out == null ? "" : out.trim());
                Toast.makeText(WebPluginActivity.this, msg.length() > 180 ? msg.substring(0, 180) : msg, Toast.LENGTH_LONG).show();
                web.loadUrl("javascript:if(window.onKimiResult)window.onKimiResult(" + exit + "," + jsString(msg) + ")");
            });
        }

        @JavascriptInterface
        public void toast(String msg) {
            Toast.makeText(WebPluginActivity.this, msg, Toast.LENGTH_SHORT).show();
        }

        private String jsString(String s) {
            if (s == null) return "''";
            return "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'";
        }
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
