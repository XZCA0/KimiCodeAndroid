package com.kimicode.mobile;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.ValueCallback;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

/** 沉浸式全屏横屏容器：卡片式启动进度页 + WebView 显示 Kimi Code Web UI */
public class MainActivity extends BaseActivity implements KimiEngine.Steps {

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Safari/537.36";

    /**
     * 桌面比例自适应缩放脚本：
     * 先按 1280 宽（约 620 CSS 高）布局；若页面高度仍超出视口，就逐步增大 viewport 宽度，
     * 直到文档高度 ≤ 视口高度，再锁死外层纵向滚动 —— 页面小到「滑不动」为止。
     * 同时注入 text-size-adjust:100% 禁止系统字体缩放/自动放大导致个别文字突然变大。
     */
    private static final String VIEWPORT_FIT_JS =
            "(function(){"
            + "function fixText(){try{if(document.getElementById('__kcNoTextZoom'))return;"
            + "var s=document.createElement('style');s.id='__kcNoTextZoom';"
            + "s.textContent='*{-webkit-text-size-adjust:100%!important;text-size-adjust:100%!important;}';"
            + "(document.head||document.documentElement).appendChild(s);}catch(e){}}"
            + "fixText();"
            + "if(window.__kcFitStart){window.__kcFitStart();return;}"
            + "var MINW=1280,MAXW=2560,TARGET_H=620;"
            + "var aspect=(window.__kcAspect&&window.__kcAspect>1)?window.__kcAspect:(window.innerWidth/Math.max(1,window.innerHeight));"
            + "var width=Math.max(MINW,Math.round(TARGET_H*aspect));"
            + "var timer=null,fitting=false;"
            + "function meta(){var m=document.querySelector('meta[name=\"viewport\"]');"
            + "if(!m){m=document.createElement('meta');m.setAttribute('name','viewport');(document.head||document.documentElement).appendChild(m);}return m;}"
            + "function apply(w){width=w;meta().setAttribute('content','width='+w+',user-scalable=no');}"
            + "function fullH(){var vh=window.innerHeight||document.documentElement.clientHeight||1;"
            + "var ih=window.innerWidth||1;var expected=Math.round(ih/aspect);return Math.max(vh,expected);}"
            + "function contentH(){var de=document.documentElement,b=document.body;return Math.max(de.scrollHeight||0,b?b.scrollHeight:0);}"
            + "function fit(){if(fitting)return;fitting=true;try{fixText();var vh=fullH();var sh=contentH();"
            + "if(sh>vh+2&&width<MAXW){var nw=Math.min(MAXW,Math.ceil(width*(sh/vh)*1.015/10)*10);"
            + "if(nw<=width)nw=Math.min(MAXW,width+20);apply(nw);fitting=false;schedule(240);return;}"
            + "if(sh<=vh+4){document.documentElement.style.overflowY='hidden';if(document.body)document.body.style.overflowY='hidden';}"
            + "}catch(e){}fitting=false;}"
            + "function schedule(ms){clearTimeout(timer);timer=setTimeout(fit,ms);}"
            + "window.__kcFitStart=function(){fixText();schedule(150);schedule(900);};"
            + "window.__kcFit=fit;"
            + "apply(width);schedule(100);"
            + "try{if(window.MutationObserver&&document.body){var mo=new MutationObserver(function(){schedule(400);});mo.observe(document.body,{childList:true,subtree:true});}}catch(e){}"
            + "window.addEventListener('resize',function(){schedule(300);});"
            + "})();";

    /** 监听输入框获得焦点时通知原生弹出软键盘，解决「点输入框才弹、其他情况不弹」 */
    private static final String INPUT_FOCUS_JS =
            "(function(){if(window.__kcFocusHook)return;window.__kcFocusHook=true;"
            + "function notify(el){try{if(window.KimiHost&&window.KimiHost.showKeyboard)window.KimiHost.showKeyboard();}catch(e){}}"
            + "function bind(el){if(!el||el.__kcBound)return;el.__kcBound=true;"
            + "el.addEventListener('focus',function(){notify(el);});"
            + "el.addEventListener('click',function(){notify(el);});}"
            + "function scan(){var els=document.querySelectorAll('input,textarea,[contenteditable=\"true\"]');"
            + "for(var i=0;i<els.length;i++)bind(els[i]);}"
            + "scan();"
            + "try{if(window.MutationObserver&&document.body){var mo=new MutationObserver(function(){scan();});"
            + "mo.observe(document.body,{childList:true,subtree:true});}}catch(e){}"
            + "})();";

    /** 让 Kimi Web 里的外链（含 target=_blank / window.open）都交给 App 内置浏览器打开 */
    private static final String EXTERNAL_LINK_JS =
            "(function(){if(window.__kcLinkHook)return;window.__kcLinkHook=true;"
            + "function openExt(u){if(!u)return;u=String(u);if(!/^https?:\\/\\//i.test(u))return;"
            + "try{if(window.KimiHost){window.KimiHost.openExternal(u);return;}}catch(e){}"
            + "try{window.location.href=u;}catch(e){}}"
            + "try{var _open=window.open;window.open=function(u){if(u){openExt(u);return null;}return _open?_open.apply(window,arguments):null;};}catch(e){}"
            + "document.addEventListener('click',function(e){var el=e.target;"
            + "while(el&&el!==document&&!(el.tagName==='A'&&el.href))el=el.parentElement;"
            + "if(!el||el===document)return;var href=el.href;if(!/^https?:/i.test(href))return;"
            + "if(/^https?:\\/\\/(127\\.0\\.0\\.1|localhost)(:|\\/|$)/i.test(href))return;"
            + "var t=el.getAttribute('target');"
            + "if(t==='_blank'||e.ctrlKey||e.metaKey||e.shiftKey||e.altKey){e.preventDefault();e.stopPropagation();openExt(href);}"
            + "},true);})();";

    private View statusPanel;
    private View startCard;
    private ImageView logoImage;
    private TextView statusTitle;
    private TextView statusDetail;
    private TextView tvPercent;
    private TextView stepBadge;
    private View[] stepDots;
    private WebView webView;
    private ProgressGlowView progressBar;
    private Button btnRetry;
    private boolean webReady = false;
    private int loadRetry = 0;
    private boolean recovering = false;
    private ObjectAnimator logoPulseX;
    private ObjectAnimator logoPulseY;
    /** WebView 文件上传回调（页面 input type=file 触发） */
    private ValueCallback<Uri[]> uploadMessage;
    private static final int REQUEST_FILE_CHOOSER = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusPanel = findViewById(R.id.statusPanel);
        startCard = findViewById(R.id.startCard);
        logoImage = findViewById(R.id.logoImage);
        statusTitle = findViewById(R.id.statusTitle);
        statusDetail = findViewById(R.id.statusDetail);
        tvPercent = findViewById(R.id.tvPercent);
        stepBadge = findViewById(R.id.stepBadge);
        stepDots = new View[]{
                findViewById(R.id.stepDot1),
                findViewById(R.id.stepDot2),
                findViewById(R.id.stepDot3),
                findViewById(R.id.stepDot4)
        };
        webView = findViewById(R.id.webView);
        progressBar = findViewById(R.id.progressBar);
        btnRetry = findViewById(R.id.btnRetry);

        setupWebView();
        AndroidBridge.start(getApplicationContext());
        btnRetry.setOnClickListener(v -> {
            statusTitle.setText("正在重启本地服务…");
            statusDetail.setText("正在重新启动并确认服务可访问，请稍候");
            recovering = false;
            // 走引擎的"重启+可达性确认"闭环，确保连的是真正监听中的端口
            KimiEngine.restartAndVerify(this, this, 3);
        });
        // 已有本地服务凭证时：跳过卡片滑入动画，直接以「连接中」状态快连，秒开不再闪「初始化」
        boolean hasCred = !Prefs.getStr(this, Prefs.TOKEN, "").isEmpty()
                && !Prefs.getStr(this, Prefs.PORT, "").isEmpty();
        if (hasCred) {
            startCard.setAlpha(1f);
            startCard.setTranslationY(0f);
            startCard.setScaleX(1f);
            startCard.setScaleY(1f);
        } else {
            animateCardIn();
        }
        startOrResume();
    }

    private void animateCardIn() {
        startCard.setAlpha(0f);
        startCard.setTranslationY(28f);
        startCard.setScaleX(0.97f);
        startCard.setScaleY(0.97f);
        startCard.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(460)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void startLogoPulse() {
        stopLogoPulse();
        logoPulseX = ObjectAnimator.ofFloat(logoImage, View.SCALE_X, 1f, 1.05f);
        logoPulseY = ObjectAnimator.ofFloat(logoImage, View.SCALE_Y, 1f, 1.05f);
        logoPulseX.setRepeatCount(ValueAnimator.INFINITE);
        logoPulseY.setRepeatCount(ValueAnimator.INFINITE);
        logoPulseX.setRepeatMode(ValueAnimator.REVERSE);
        logoPulseY.setRepeatMode(ValueAnimator.REVERSE);
        logoPulseX.setDuration(950);
        logoPulseY.setDuration(950);
        logoPulseX.start();
        logoPulseY.start();
    }

    private void stopLogoPulse() {
        if (logoPulseX != null) { logoPulseX.cancel(); logoPulseX = null; }
        if (logoPulseY != null) { logoPulseY.cancel(); logoPulseY = null; }
        if (logoImage != null) { logoImage.setScaleX(1f); logoImage.setScaleY(1f); }
    }

    /** 有凭证则先探测本地服务是否可达（可达秒开、不可达自动重启），否则走完整启动流程 */
    private void startOrResume() {
        String token = Prefs.getStr(this, Prefs.TOKEN, "");
        String portStr = Prefs.getStr(this, Prefs.PORT, "");
        if (!token.isEmpty() && !portStr.isEmpty()) {
            // quickReconnect 内部会探测端口；若进程已不在或端口不通会自动重启服务
            KimiEngine.quickReconnect(this, this, null);
            // 无法恢复时它不会回调 onNotReady（传了 null），兜底交给超时探测的内部重启
            return;
        }
        startBootstrap();
    }

    private void startBootstrap() {
        webReady = false;
        stopLogoPulse();
        btnRetry.setVisibility(View.GONE);
        statusPanel.setVisibility(View.VISIBLE);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        tvPercent.setText("请稍候…");
        statusTitle.setText("正在初始化…");
        statusDetail.setText("正在准备运行环境");
        stepBadge.setText("初始化");
        updateStepDots(0);
        webView.setVisibility(View.GONE);
        startLogoPulse();
        KimiEngine.bootstrap(this, this);
    }

    /** 根据步骤文案同步右侧的步骤点 */
    private void updateStepDots(int index) {
        for (int i = 0; i < stepDots.length; i++) {
            int res;
            if (index >= stepDots.length || i < index) res = R.drawable.step_dot_on;
            else if (i == index) res = R.drawable.step_dot_cur;
            else res = R.drawable.step_dot_off;
            stepDots[i].setBackgroundResource(res);
        }
    }

    private static int stepIndexOf(String title) {
        if (title == null) return 0;
        if (title.contains("⑥") || title.contains("完成")) return 4;
        if (title.contains("③") || title.contains("Kimi Code")) return 2;
        if (title.contains("②") || title.contains("Node")) return 1;
        if (title.contains("④") || title.contains("⑤") || title.contains("启动") || title.contains("连接")) return 3;
        return 0;
    }

    // KimiEngine.Steps -------------------------------------------------------

    @Override
    public void step(String title, String detail) {
        statusTitle.setText(title);
        statusDetail.setText(detail);
        statusTitle.setAlpha(0.3f);
        statusTitle.animate().alpha(1f).setDuration(240).start();
        int idx = stepIndexOf(title);
        updateStepDots(idx);
        if (idx >= 4) stepBadge.setText("就绪");
        else stepBadge.setText("步骤 " + (idx + 1) + " / 4");
        stepBadge.setScaleX(0.9f);
        stepBadge.setScaleY(0.9f);
        stepBadge.animate().scaleX(1f).scaleY(1f).setDuration(260)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    @Override
    public void progress(String label, int percent) {
        statusTitle.setText(label);
        if (percent < 0) {
            progressBar.setIndeterminate(true);
            tvPercent.setText("请稍候…");
            statusDetail.setText("请稍候…");
        } else {
            progressBar.setIndeterminate(false);
            progressBar.setProgress(percent);
            tvPercent.setText(percent + "%");
        }
    }

    @Override
    public void done(String token, int port) {
        showWeb(token, port);
        if (Prefs.getBool(this, Prefs.AUTO_UPDATE, true)) {
            KimiEngine.checkUpdate(this, (exit, out, err) -> {
                // 回调已在主线程；只有确认真有新版本（UPDATED:旧->新）才处理
                if (out != null && out.contains("UPDATED:")) {
                    String info = out.replace("UPDATED:", "").trim();
                    String ver = info.contains("->") ? info.substring(info.indexOf("->") + 2).trim() : info;
                    Toast.makeText(this, "Kimi Code 已更新到 " + ver + "，正在自动重启服务", Toast.LENGTH_LONG).show();
                    // 自动重启本地服务使新版本生效，重启完成会回调 done 再次加载页面
                    webReady = false;
                    recovering = false;
                    btnRetry.setVisibility(View.GONE);
                    statusPanel.setVisibility(View.VISIBLE);
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setIndeterminate(true);
                    tvPercent.setText("请稍候…");
                    webView.setVisibility(View.GONE);
                    statusTitle.setText("正在重启本地服务…");
                    statusDetail.setText("Kimi Code 已更新，重启后生效");
                    KimiEngine.restartAndVerify(this, this, 3);
                }
            });
        }
    }

    private void showWeb(String token, int port) {
        stopLogoPulse();
        statusPanel.setVisibility(View.GONE);
        progressBar.setVisibility(View.GONE);
        btnRetry.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        webReady = true;
        recovering = false;
        loadRetry = 0;
        applyImmersive();
        webView.loadUrl("http://127.0.0.1:" + port + "/#token=" + token);
        try {
            startService(new Intent(this, KimiKeepAliveService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void failed(String reason, boolean showGuide) {
        stopLogoPulse();
        progressBar.setVisibility(View.GONE);
        tvPercent.setText("");
        btnRetry.setVisibility(View.VISIBLE);
        statusTitle.setText("启动失败");
        statusDetail.setText(reason);
        statusPanel.setVisibility(View.VISIBLE);
        webView.setVisibility(View.GONE);
    }

    /** WebView 主框架加载本地服务失败：拦住系统错误页，自动重启服务恢复 */
    private void handleLoadError(String desc, String failing) {
        if (!webReady || recovering) return;
        recovering = true;
        loadRetry = 0;
        webReady = false;
        webView.setVisibility(View.GONE);
        statusPanel.setVisibility(View.VISIBLE);
        btnRetry.setVisibility(View.GONE);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        statusTitle.setText("正在恢复连接…");
        statusDetail.setText("本地服务暂时无法访问，正在自动重启，请稍候");
        KimiEngine.restartAndVerify(this, this, 2);
    }

    // WebView ---------------------------------------------------------------

    @SuppressWarnings("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings ws = webView.getSettings();
        ws.setUserAgentString(DESKTOP_UA);
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        // 禁止文字自动放大，固定 100% 字号，避免个别页面文字突然变大
        ws.setLayoutAlgorithm(WebSettings.LayoutAlgorithm.NORMAL);
        // 固定画面比例：禁用双指缩放，避免用户手动放大后又能滑动
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        ws.setTextZoom(100);
        ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.addJavascriptInterface(new HostBridge(), "KimiHost");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) return false;
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    BrowserActivity.open(MainActivity.this, url);
                    return true;
                }
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                loadRetry = 0;
                v.evaluateJavascript(EXTERNAL_LINK_JS, null);
                v.evaluateJavascript(INPUT_FOCUS_JS, null);
                injectViewportFit(v);
                // 首屏渲染完成后补两次，覆盖异步布局
                v.postDelayed(() -> {
                    v.evaluateJavascript(EXTERNAL_LINK_JS, null);
                    v.evaluateJavascript(INPUT_FOCUS_JS, null);
                    injectViewportFit(v);
                }, 1200);
                v.postDelayed(() -> {
                    v.evaluateJavascript(INPUT_FOCUS_JS, null);
                    injectViewportFit(v);
                }, 2600);
            }

            @Override
            public void onReceivedError(WebView v, int code, String desc, String failing) {
                // 旧回调：仅在主框架且是本地服务地址时处理，避免露出系统白底错误页
                if (failing != null && (failing.contains("127.0.0.1") || failing.contains("localhost"))) {
                    handleLoadError(desc, failing);
                }
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest request, WebResourceError error) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
                if (request == null || !request.isForMainFrame()) return; // 子资源失败忽略
                String url = request.getUrl() != null ? request.getUrl().toString() : "";
                if (url.contains("127.0.0.1") || url.contains("localhost")) {
                    handleLoadError(error.getDescription().toString(), url);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                if (!webReady) return;
                progressBar.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
                if (p < 100) {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(p);
                }
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback,
                                             FileChooserParams fileChooserParams) {
                if (uploadMessage != null) {
                    uploadMessage.onReceiveValue(null);
                }
                uploadMessage = filePathCallback;
                Intent intent = fileChooserParams.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(intent, REQUEST_FILE_CHOOSER);
                } catch (Exception e) {
                    uploadMessage = null;
                    Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });
    }

    /** 供页面 JS 调用：把外链交给内置浏览器打开 / 输入框聚焦时弹出软键盘 */
    public class HostBridge {
        @JavascriptInterface
        public void openExternal(final String url) {
            if (url == null) return;
            runOnUiThread(() -> {
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    BrowserActivity.open(MainActivity.this, url);
                }
            });
        }

        @JavascriptInterface
        public void showKeyboard() {
            runOnUiThread(() -> {
                try {
                    webView.requestFocus();
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(webView, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                } catch (Exception ignored) {
                }
            });
        }
    }

    /** 注入桌面比例自适应脚本（附带屏幕宽高比） */
    private void injectViewportFit(WebView v) {
        if (v == null) return;
        float aspect = displayAspect();
        v.evaluateJavascript("window.__kcAspect=" + aspect + ";" + VIEWPORT_FIT_JS, null);
    }

    private float displayAspect() {
        int w = 0, h = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect b = getWindowManager().getCurrentWindowMetrics().getBounds();
            w = b.width();
            h = b.height();
        } else {
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            w = dm.widthPixels;
            h = dm.heightPixels;
        }
        if (w <= 0 || h <= 0) return 2f;
        float big = Math.max(w, h), small = Math.min(w, h);
        return Math.round((big / small) * 1000f) / 1000f;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_FILE_CHOOSER) {
            if (uploadMessage == null) return;
            uploadMessage.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            uploadMessage = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (webReady && webView.canGoBack()) {
            webView.goBack();
        } else {
            // 回到桌面而不是销毁界面：再次进入无需重走启动流程
            moveTaskToBack(true);
        }
    }
}
