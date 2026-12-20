package com.kimicode.mobile;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.Toast;

import java.net.URLEncoder;

/** 内置浏览器：Agent 与 Kimi Web 中的链接都在这里打开，支持地址栏搜索与手势缩放 */
public class BrowserActivity extends BaseActivity {

    public static final String EXTRA_URL = "url";
    private static final String HOME_URL = "https://cn.bing.com/";
    private static final String SEARCH_URL = "https://cn.bing.com/search?q=";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Safari/537.36";

    /** 桌面比例适配：把网页 viewport 固定为桌面宽度（约 1280~1400），配合桌面 UA 呈现电脑版排版 */
    private static final String BROWSER_FIT_JS =
            "(function(){"
            + "if(window.__kcBrowserFit)return;"
            + "window.__kcBrowserFit=true;"
            + "var MINW=1280,TARGET_H=620;"
            + "var aspect=(window.innerWidth/Math.max(1,window.innerHeight));"
            + "if(aspect<1.2)aspect=1.6;"
            + "var width=Math.max(MINW,Math.round(TARGET_H*aspect));"
            + "var m=document.querySelector('meta[name=\"viewport\"]');"
            + "if(!m){m=document.createElement('meta');m.setAttribute('name','viewport');(document.head||document.documentElement).appendChild(m);}"
            + "m.setAttribute('content','width='+width+',user-scalable=yes');"
            + "})();";

    private EditText etUrl;
    private WebView web;
    private ProgressBar progress;

    public static void open(Context context, String url) {
        if (url == null || url.trim().isEmpty()) return;
        Intent i = new Intent(context, BrowserActivity.class);
        i.putExtra(EXTRA_URL, url.trim());
        if (!(context instanceof android.app.Activity)) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            context.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browser);

        etUrl = findViewById(R.id.etBrowserUrl);
        web = findViewById(R.id.browserWebView);
        progress = findViewById(R.id.browserProgress);
        Button btnBack = findViewById(R.id.btnBrowserBack);
        Button btnHome = findViewById(R.id.btnBrowserHome);
        Button btnGo = findViewById(R.id.btnBrowserGo);
        Button btnRefresh = findViewById(R.id.btnBrowserRefresh);

        setupWeb();

        btnBack.setOnClickListener(v -> {
            if (web.canGoBack()) web.goBack();
            else finish();
        });
        btnHome.setOnClickListener(v -> web.loadUrl(HOME_URL));
        btnRefresh.setOnClickListener(v -> web.reload());
        btnGo.setOnClickListener(v -> loadInput());
        etUrl.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                loadInput();
                return true;
            }
            return false;
        });

        String url = getIntent().getStringExtra(EXTRA_URL);
        if (url == null || url.trim().isEmpty()) url = HOME_URL;
        web.loadUrl(url);
    }

    private void loadInput() {
        String input = etUrl.getText().toString().trim();
        if (input.isEmpty()) return;
        String url = normalize(input);
        etUrl.setText(url);
        etUrl.clearFocus();
        web.loadUrl(url);
    }

    static String normalize(String input) {
        String s = input.trim();
        if (s.startsWith("http://") || s.startsWith("https://")
                || s.startsWith("file://") || s.startsWith("about:")) return s;
        if (!s.contains(" ") && s.matches("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}.*$")) {
            return "https://" + s;
        }
        try {
            return SEARCH_URL + URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return SEARCH_URL + s.replace(" ", "+");
        }
    }

    @SuppressWarnings("SetJavaScriptEnabled")
    private void setupWeb() {
        WebSettings ws = web.getSettings();
        ws.setUserAgentString(DESKTOP_UA);
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setTextZoom(100);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (url.startsWith("http://") || url.startsWith("https://")
                        || url.startsWith("file:") || url.startsWith("about:") || url.startsWith("data:")) {
                    return false;
                }
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (url != null && !url.equals("about:blank")) etUrl.setText(url);
                injectBrowserFit(v);
                // 补一次，覆盖页面异步渲染后又重置 viewport 的情况
                v.postDelayed(() -> injectBrowserFit(v), 600);
            }

            @Override
            public void onReceivedError(WebView v, int code, String desc, String failing) {
                if (failing != null && failing.startsWith("http")) {
                    Toast.makeText(BrowserActivity.this, "加载失败：" + desc, Toast.LENGTH_SHORT).show();
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int newProgress) {
                progress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                progress.setProgress(newProgress);
            }
        });
    }

    /** 注入桌面比例 viewport，让网页按电脑桌面宽度渲染 */
    private void injectBrowserFit(WebView v) {
        if (v == null) return;
        v.evaluateJavascript(BROWSER_FIT_JS, null);
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
