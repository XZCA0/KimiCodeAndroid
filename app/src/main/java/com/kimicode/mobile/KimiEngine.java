package com.kimicode.mobile;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 在 Ubuntu rootfs 中安装 / 启动 / 连接 Kimi Code 本地 Web 服务 */
public final class KimiEngine {

    public interface Steps {
        void step(String title, String detail);
        void progress(String label, int percent);
        void done(String token, int port);
        void failed(String reason, boolean showGuide);
    }

    private static Process sWebProcess;
    /** 最近一次拿到的访问凭证：供"重试"快连与保活复用 */
    private static String sLastToken;
    private static int sLastPort = 0;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** 后台线程：所有下载、解压、网络验证都不能在 UI 线程执行 */
    private static final ExecutorService BG = Executors.newCachedThreadPool();

    private KimiEngine() {}

    /** 把 Steps 回调统一切回主线程，避免后台线程直接操作 UI */
    private static Steps ui(final Steps s) {
        return new Steps() {
            @Override public void step(String t, String d) {
                MAIN.post(() -> s.step(t, d));
            }
            @Override public void progress(String l, int p) {
                MAIN.post(() -> s.progress(l, p));
            }
            @Override public void done(String token, int port) {
                MAIN.post(() -> s.done(token, port));
            }
            @Override public void failed(String reason, boolean guide) {
                MAIN.post(() -> s.failed(reason, guide));
            }
        };
    }

    public static void bootstrap(Context context, Steps rawSteps) {
        final Steps steps = ui(rawSteps);
        BG.execute(() -> runBootstrap(context, steps));
    }

    /** 全过程运行在后台线程；steps 已包装为主线程回调 */
    private static void runBootstrap(Context context, Steps steps) {
        if (!UbuntuRunner.nativeReady(context)) {
            steps.failed("内置 proot 引擎缺失，请确认 APK 架构与手机匹配。", false);
            return;
        }

        if (!UbuntuRunner.rootfsReady(context)) {
            steps.step("① 准备 Ubuntu 系统", "首次运行将解压内置的 Ubuntu 24.04 系统到约 300MB；若内置资源不匹配则从网络下载。");
            try {
                UbuntuRunner.prepareRootfs(context, (label, percent) -> steps.progress(label, percent));
            } catch (Exception e) {
                steps.failed("Ubuntu rootfs 准备失败：" + describe(e), false);
                return;
            }
        }

        if (!UbuntuRunner.nodeReady(context)) {
            steps.step("② 安装 Node.js 24", "正在安装内置 Node.js 运行时…");
            try {
                UbuntuRunner.prepareNode(context, (label, percent) -> steps.progress(label, percent));
            } catch (Exception e) {
                steps.failed("Node.js 安装失败：" + describe(e), false);
                return;
            }
        }

        // 已安装则跳过 npm 安装，返回桌面后重新进入时秒开
        boolean installed = UbuntuRunner.runExit(context, "test -x /opt/node/bin/kimi") == 0;
        if (installed) {
            steps.step("③ 启动 Kimi Code", "已安装 Kimi Code，直接启动本地服务…");
            launchWeb(context, steps);
            return;
        }
        steps.step("③ 安装 Kimi Code", "在 Ubuntu 中执行 npm install -g @moonshot-ai/kimi-code，请耐心等待…");
        String installCmd =
                "export PATH=/opt/node/bin:$PATH\n" +
                "node --version\n" +
                "npm config set registry https://registry.npmmirror.com\n" +
                "npm install -g @moonshot-ai/kimi-code --registry=https://registry.npmmirror.com " +
                "|| npm install -g @moonshot-ai/kimi-code\n" +
                "kimi --version\n";
        UbuntuRunner.run(context, installCmd, (exit, out, err) -> {
            if (exit != 0) {
                steps.failed("Kimi Code 安装失败：" + shortText(err, out), false);
                return;
            }
            launchWeb(context, steps);
        });
    }

    /** 启动 kimi web 并唤起 Web UI：确认端口真正可访问后才交给 WebView */
    private static void launchWeb(Context context, Steps steps) {
        steps.step("④ 启动本地 Web 服务", "运行 kimi web 并读取访问凭证…");
        restartAndVerifyInner(context, steps, 3, 0);
    }

    /** 用已保存/内存中的凭证快速重连，服务已就绪则直接连接，不再重走整套初始化 */
    public static void quickReconnect(Context context, final Steps rawSteps, Runnable onNotReady) {
        final Steps steps = ui(rawSteps);
        BG.execute(() -> {
            // 快连已跳过前 3 步（系统/Node/Kimi 均已就绪），直接把步骤条推进到「连接」阶段
            steps.step("连接本地服务", "正在连接本地服务…");
            String token = sLastToken;
            int port = sLastPort;
            if (token == null || token.isEmpty() || port <= 0) {
                token = Prefs.getStr(context, Prefs.TOKEN, null);
                try { port = Integer.parseInt(Prefs.getStr(context, Prefs.PORT, "0")); } catch (Exception e) { port = 0; }
            }
            // 兜底：从日志再读一次，覆盖进程重建后内存凭证丢失的情况
            if (token == null || token.isEmpty() || port <= 0) {
                String[] tp = UbuntuRunner.readTokenAndPort(context);
                if (tp != null && tp.length >= 2) {
                    token = tp[0];
                    try { port = Integer.parseInt(tp[1]); } catch (Exception e) { port = 0; }
                }
            }
            final String ft = token;
            final int fp = port;
            // 有凭证先确认端口真的可访问；通则直连，不通则重启服务（这正是"点重试就进"的原因）
            if (ft != null && !ft.isEmpty() && fp > 0 && reachable(fp)) {
                Prefs.setStr(context, Prefs.TOKEN, ft);
                Prefs.setStr(context, Prefs.PORT, String.valueOf(fp));
                steps.step("⑥ 完成", "已连接到 Kimi Code Web UI");
                steps.done(ft, fp);
            } else {
                restartAndVerifyInner(context, steps, 3, 0);
            }
        });
    }

    public interface WebCallback {
        void onReady(String token, int port);
        void onFail(String reason);
    }

    /** 启动常驻的 proot + kimi web 进程，并从共享日志中读取 token */
    public static void startWeb(Context context, WebCallback callback) {
        // 关键：先删除旧日志，避免 pollLog 读到上次遗留的 token/端口，
        // 拿到已失效的地址导致 ERR_CONNECTION_REFUSED。
        try {
            File log = new File(UbuntuRunner.share(context), "kimi-web.log");
            if (log.exists() && !log.delete()) {
                // 删除失败则清空内容，效果等同
                new java.io.FileOutputStream(log).close();
            }
        } catch (Exception ignored) {
        }
        String cmd =
                "cd /root\n" +
                "export PATH=/opt/node/bin:$PATH\n" +
                "exec kimi web --no-open --host 127.0.0.1 --port 58627 > /kimi-share/kimi-web.log 2>&1\n";
        try {
            if (sWebProcess != null) {
                try { sWebProcess.destroy(); } catch (Exception ignored) {}
            }
            // 旧进程销毁后端口释放需要一点时间，稍等再拉起，减少端口占用冲突
            try { Thread.sleep(400); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            sWebProcess = UbuntuRunner.execLong(context, cmd);
        } catch (Exception e) {
            if (callback != null) callback.onFail("启动 kimi web 失败：" + describe(e));
            return;
        }
        pollLog(context, callback, 0);
    }

    /** 重启本地服务并对新端口做可达性确认；不可达会自动再重启，最多 maxRound 轮。
     *  全程回调切主线程，供 WebView 加载失败时自愈调用。 */
    public static void restartAndVerify(Context context, final Steps rawSteps, int maxRound) {
        final Steps steps = ui(rawSteps);
        BG.execute(() -> restartAndVerifyInner(context, steps, maxRound, 0));
    }

    private static void restartAndVerifyInner(Context context, Steps steps, int maxRound, int round) {
        if (round >= maxRound) {
            steps.failed("本地服务多次重启后仍无法访问，请确认 Kimi 账号已登录，或点下方重试。", false);
            return;
        }
        final int nextRound = round + 1;
        steps.step("启动本地服务", "正在启动本地服务…");
        startWeb(context, new WebCallback() {
            @Override public void onReady(String token, int port) {
                sLastToken = token;
                sLastPort = port;
                BG.execute(() -> {
                    boolean reachable = waitReachable(port, 12);
                    if (reachable) {
                        Prefs.setStr(context, Prefs.TOKEN, token);
                        Prefs.setStr(context, Prefs.PORT, String.valueOf(port));
                        steps.step("⑥ 完成", "已连接到 Kimi Code Web UI");
                        steps.done(token, port);
                    } else {
                        // 端口仍不通 => 重启进程再来一轮
                        restartAndVerifyInner(context, steps, maxRound, nextRound);
                    }
                });
            }
            @Override public void onFail(String reason) {
                restartAndVerifyInner(context, steps, maxRound, nextRound);
            }
        });
    }

    /** 后台探测端口是否监听，最多等约 seconds 秒 */
    private static boolean waitReachable(int port, int seconds) {
        for (int i = 0; i < seconds; i++) {
            if (reachable(port)) return true;
            try { Thread.sleep(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }

    private static boolean reachable(int port) {
        java.net.HttpURLConnection conn = null;
        try {
            conn = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + "/").openConnection();
            conn.setConnectTimeout(1200);
            conn.setReadTimeout(1500);
            int code = conn.getResponseCode();
            return code > 0 && code < 500;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void pollLog(Context context, WebCallback callback, int attempt) {
        BG.execute(() -> {
            String[] tp = UbuntuRunner.readTokenAndPort(context);
            if (tp != null) {
                int port;
                try { port = Integer.parseInt(tp[1]); } catch (Exception e) { port = 58627; }
                if (callback != null) callback.onReady(tp[0], port);
                return;
            }
            if (!isWebProcessAlive()) {
                if (callback != null) callback.onFail("kimi web 进程已退出，请检查 Ubuntu 日志或重新登录 Kimi 账号。");
                return;
            }
            if (attempt < 60) {
                MAIN.postDelayed(() -> pollLog(context, callback, attempt + 1), 1000L);
            } else if (callback != null) {
                callback.onFail("等待 Web 服务凭证超时。请确认 Kimi Code 已登录（在 CLI 中执行 /login）。");
            }
        });
    }

    public static boolean isWebProcessAlive() {
        return sWebProcess != null && sWebProcess.isAlive();
    }

    public static void stopService(Context context, UbuntuRunner.Callback callback) {
        if (sWebProcess != null) {
            try { sWebProcess.destroy(); } catch (Exception ignored) {}
            sWebProcess = null;
        }
        UbuntuRunner.run(context, "pkill -f 'kimi web' >/dev/null 2>&1 || true; echo stopped", callback);
    }

    public static void checkUpdate(Context context, UbuntuRunner.Callback callback) {
        // 只有「当前版本」与「registry 最新版本」确实不同才安装并输出 UPDATED:old->new，
        // 否则输出 LATEST。避免旧逻辑里 npm install @latest 恒成功导致的误报。
        String cmd =
                "export PATH=/opt/node/bin:$PATH\n" +
                "ROOT=$(npm root -g 2>/dev/null)\n" +
                "CUR=$(node -e \"try{console.log(require('$ROOT/@moonshot-ai/kimi-code/package.json').version)}catch(e){}\" 2>/dev/null)\n" +
                "LATEST=$(npm view @moonshot-ai/kimi-code version 2>/dev/null)\n" +
                "if [ -n \"$CUR\" ] && [ -n \"$LATEST\" ] && [ \"$CUR\" != \"$LATEST\" ]; then\n" +
                "  npm install -g @moonshot-ai/kimi-code@latest >/dev/null 2>&1 && echo \"UPDATED:$CUR->$LATEST\" || echo FAILED\n" +
                "else\n" +
                "  echo LATEST\n" +
                "fi\n";
        UbuntuRunner.run(context, cmd, callback);
    }

    /** 生成可读的错误描述：即便 getMessage() 为 null 也能看到异常类型与原因 */
    private static String describe(Throwable e) {
        String s = e.toString();
        Throwable cause = e.getCause();
        int depth = 0;
        while (cause != null && depth < 4) {
            if (!s.contains(cause.toString())) s += " ← " + cause;
            cause = cause.getCause();
            depth++;
        }
        return s.length() > 600 ? s.substring(0, 600) : s;
    }

    private static String shortText(String err, String out) {
        String s = (err != null && !err.trim().isEmpty()) ? err : out;
        if (s == null) return "";
        s = s.trim();
        // 同时保留错误头和结尾：Cannot find module 的名称在开头，requireStack 在结尾
        if (s.length() > 700) return s.substring(0, 350) + "\n...\n" + s.substring(s.length() - 350);
        return s;
    }
}
