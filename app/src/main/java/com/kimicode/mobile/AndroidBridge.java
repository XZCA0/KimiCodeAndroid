package com.kimicode.mobile;

import android.content.Context;
import android.content.Intent;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 仅供本机 Ubuntu Agent 使用的设备桥：loopback + 随机 token。
 * 能力：设备信息、权限状态、共享存储读写、录音、内置浏览器，
 * 以及经用户授权无障碍服务后的手机直接操控（点击/输入/滑动/读屏/启动应用/按键/截图）。
 * 不提供免 root 提权；仅如实报告设备已 root 时 su 的真实可用性。
 */
final class AndroidBridge {

    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    private static final Object RECORD_LOCK = new Object();
    private static Context app;
    private static ServerSocket server;
    private static String token;
    private static boolean started;

    private AndroidBridge() {}

    static synchronized void start(Context c) {
        if (started) return;
        app = c.getApplicationContext();
        try {
            token = UUID.randomUUID().toString().replace("-", "");
            server = new ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"));
            writeFile(new File(UbuntuRunner.share(app), "android-bridge.token"), token);
            writeFile(new File(UbuntuRunner.share(app), "android-bridge.port"), String.valueOf(server.getLocalPort()));
            started = true;
            Thread accept = new Thread(AndroidBridge::acceptLoop, "android-bridge");
            accept.start();
        } catch (Exception e) {
            started = false;
        }
    }

    private static void acceptLoop() {
        while (started && server != null && !server.isClosed()) {
            try {
                Socket socket = server.accept();
                POOL.execute(() -> handle(socket));
            } catch (Exception e) {
                if (server == null || server.isClosed()) break;
            }
        }
    }

    private static void handle(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(120000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            // 逐字节读取 HTTP 头，避免 BufferedReader 预读 POST body 导致写入内容丢失
            String headerBlock = readHeaderBlock(in);
            String[] lines = headerBlock.split("\\r?\\n");
            if (lines.length == 0 || lines[0].isEmpty()) return;
            String requestLine = lines[0];
            String[] parts = requestLine.split(" ", 3);
            if (parts.length < 2) return;
            String method = parts[0];
            String target = parts[1];
            Map<String, String> headers = new HashMap<>();
            int contentLength = 0;
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i];
                if (line.isEmpty()) continue;
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(colon + 1).trim();
                    headers.put(k, v);
                    if (k.equals("content-length")) {
                        try { contentLength = Integer.parseInt(v); } catch (Exception ignored) {}
                    }
                }
            }
            if (!token.equals(headers.get("x-kimi-android-token"))) {
                json(out, 401, error("unauthorized"));
                return;
            }
            if (contentLength < 0 || contentLength > 1024 * 1024) {
                json(out, 413, error("body too large"));
                return;
            }
            byte[] body = new byte[contentLength];
            int off = 0;
            while (off < body.length) {
                int n = in.read(body, off, body.length - off);
                if (n < 0) break;
                off += n;
            }

            String path = target;
            String query = "";
            int q = target.indexOf('?');
            if (q >= 0) { path = target.substring(0, q); query = target.substring(q + 1); }
            Map<String, String> params = parseQuery(query);

            if (path.equals("/ping")) {
                json(out, 200, new JSONObject().put("ok", true));
            } else if (path.equals("/device/info")) {
                JSONObject o = new JSONObject()
                        .put("manufacturer", Build.MANUFACTURER)
                        .put("model", Build.MODEL)
                        .put("device", Build.DEVICE)
                        .put("android", Build.VERSION.RELEASE)
                        .put("sdk", Build.VERSION.SDK_INT)
                        .put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : Build.CPU_ABI)
                        .put("rootDetected", DeviceUtils.rootDetected())
                        .put("rootUsable", DeviceUtils.suAvailable())
                        .put("accessibility", DeviceUtils.accessibilityEnabled(app))
                        .put("rootNote", "未 root 设备无法获取系统最高权限；开启无障碍服务后 Agent 可直接操控手机");
                json(out, 200, o);
            } else if (path.equals("/permissions")) {
                json(out, 200, permissionJson());
            } else if (path.equals("/control/status")) {
                json(out, 200, controlStatus());
            } else if (path.equals("/control/tap")) {
                float x = parseFloat(params.get("x"), -1);
                float y = parseFloat(params.get("y"), -1);
                if (x < 0 || y < 0) { json(out, 400, error("需要 x 与 y")); return; }
                json(out, 200, KimiAccessibilityService.tap(x, y));
            } else if (path.equals("/control/swipe")) {
                float x1 = parseFloat(params.get("x1"), -1), y1 = parseFloat(params.get("y1"), -1);
                float x2 = parseFloat(params.get("x2"), -1), y2 = parseFloat(params.get("y2"), -1);
                long dur = parseLong(params.get("duration"), 400);
                if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) { json(out, 400, error("需要 x1 y1 x2 y2")); return; }
                json(out, 200, KimiAccessibilityService.swipe(x1, y1, x2, y2, dur));
            } else if (path.equals("/control/click_text")) {
                json(out, 200, KimiAccessibilityService.clickText(params.get("text")));
            } else if (path.equals("/control/input")) {
                json(out, 200, KimiAccessibilityService.input(params.get("text")));
            } else if (path.equals("/control/scroll")) {
                json(out, 200, KimiAccessibilityService.scroll(params.get("direction")));
            } else if (path.equals("/control/dump")) {
                json(out, 200, KimiAccessibilityService.dump());
            } else if (path.equals("/control/current")) {
                json(out, 200, KimiAccessibilityService.currentApp());
            } else if (path.equals("/control/key")) {
                json(out, 200, KimiAccessibilityService.globalAction(params.get("action")));
            } else if (path.equals("/control/keyboard")) {
                json(out, 200, keyboard(params.get("action")));
            } else if (path.equals("/control/launch")) {
                json(out, 200, KimiAccessibilityService.launchApp(params.get("app")));
            } else if (path.equals("/control/apps")) {
                json(out, 200, KimiAccessibilityService.apps(params.get("keyword")));
            } else if (path.equals("/control/screenshot")) {
                json(out, 200, KimiAccessibilityService.screenshot(params.get("path")));
            } else if (path.equals("/device/root")) {
                json(out, 200, rootStatus());
            } else if (path.equals("/storage/list")) {
                File dir = resolveShared(params.get("path"));
                if (!dir.isDirectory()) { json(out, 404, error("not a directory")); return; }
                File[] files = dir.listFiles();
                JSONObject o = new JSONObject().put("path", displayPath(dir));
                JSONArray items = new JSONArray();
                if (files != null) {
                    int count = 0;
                    for (File f : files) {
                        if (++count > 500) break;
                        items.put(new JSONObject().put("name", f.getName())
                                .put("directory", f.isDirectory()).put("size", f.isFile() ? f.length() : 0));
                    }
                }
                o.put("items", items);
                json(out, 200, o);
            } else if (path.equals("/storage/read")) {
                File f = resolveShared(params.get("path"));
                if (!f.isFile()) { json(out, 404, error("not a file")); return; }
                if (f.length() > 1024 * 1024) { json(out, 413, error("file too large; limit 1MiB")); return; }
                byte[] data = readAll(new FileInputStream(f));
                send(out, 200, "text/plain; charset=utf-8", data);
            } else if (path.equals("/storage/write") && method.equals("POST")) {
                File f = resolveShared(params.get("path"));
                File parent = f.getParentFile();
                if (parent != null) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(body); }
                json(out, 200, new JSONObject().put("ok", true).put("path", displayPath(f)).put("bytes", body.length));
            } else if (path.equals("/browser/search")) {
                browserSearch(out, params.get("q"));
            } else if (path.equals("/browser/fetch") || path.equals("/browser/page")) {
                browserFetch(out, params.get("url"));
            } else if (path.equals("/browser/open")) {
                browserOpenUi(out, params.get("url"));
            } else if (path.equals("/audio/record")) {
                int seconds = 5;
                try { seconds = Integer.parseInt(params.get("seconds")); } catch (Exception ignored) {}
                seconds = Math.max(1, Math.min(60, seconds));
                recordAudio(out, seconds);
            } else {
                json(out, 404, error("unknown endpoint"));
            }
        } catch (SecurityException e) {
            try { json(socket.getOutputStream(), 403, error("permission denied: " + e)); } catch (Exception ignored) {}
        } catch (Exception e) {
            try { json(socket.getOutputStream(), 500, error(e.toString())); } catch (Exception ignored) {}
        }
    }


    // ---------------------------------------------------------- 内置浏览器能力

    private static final String BROWSER_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/131.0.0.0 Safari/537.36";

    private static final class FetchResult {
        String url; int status; String contentType; String body;
    }

    private static boolean isHttpUrl(String u) {
        return u != null && (u.startsWith("http://") || u.startsWith("https://"));
    }

    private static String normalizeUrl(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (u.startsWith("http://") || u.startsWith("https://")) return u;
        if (u.startsWith("//")) return "https:" + u;
        if (!u.isEmpty() && !u.contains(" ") && u.matches("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}.*$")) return "https://" + u;
        return u;
    }

    private static FetchResult httpGet(String urlStr) {
        FetchResult r = new FetchResult();
        r.url = urlStr;
        r.status = -1;
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", BROWSER_UA);
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            r.status = conn.getResponseCode();
            r.url = conn.getURL().toString();
            r.contentType = conn.getContentType();
            InputStream in = r.status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] data = in == null ? new byte[0] : readLimited(in, 2 * 1024 * 1024);
            String charset = "UTF-8";
            String ct = r.contentType;
            if (ct != null) {
                Matcher m = Pattern.compile("charset\\s*=\\s*[\"']?([\\w-]+)", Pattern.CASE_INSENSITIVE).matcher(ct);
                if (m.find()) charset = m.group(1);
            } else {
                String head = new String(data, 0, Math.min(data.length, 2048), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
                Matcher m = Pattern.compile("charset\\s*=\\s*[\"']?([\\w-]+)").matcher(head);
                if (m.find()) charset = m.group(1);
            }
            try {
                r.body = new String(data, charset);
            } catch (Exception e) {
                r.body = new String(data, StandardCharsets.UTF_8);
            }
            return r;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] readLimited(InputStream in, int max) throws Exception {
        try (InputStream input = in; ByteArrayOutputStream bout = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n, total = 0;
            while ((n = input.read(buf)) >= 0) {
                int take = Math.min(n, max - total);
                if (take > 0) { bout.write(buf, 0, take); total += take; }
                if (total >= max) break;
            }
            return bout.toByteArray();
        }
    }

    private static String decodeEntities(String s) {
        if (s == null || s.indexOf('&') < 0) return s == null ? "" : s;
        String t = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&apos;", "'").replace("&ldquo;", "“").replace("&rdquo;", "”")
                .replace("&hellip;", "…").replace("&middot;", "·").replace("&mdash;", "—");
        Matcher num = Pattern.compile("&#(x?[0-9a-fA-F]+);").matcher(t);
        StringBuffer sb = new StringBuffer();
        while (num.find()) {
            String v = num.group(1);
            try {
                int cp = v.startsWith("x") || v.startsWith("X")
                        ? Integer.parseInt(v.substring(1), 16) : Integer.parseInt(v);
                num.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception e) {
                num.appendReplacement(sb, "");
            }
        }
        num.appendTail(sb);
        return sb.toString();
    }

    private static String stripHtml(String html) {
        if (html == null) return "";
        String s = html
                .replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                .replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                .replaceAll("(?is)<noscript[^>]*>.*?</noscript>", " ")
                .replaceAll("(?is)<svg[^>]*>.*?</svg>", " ")
                .replaceAll("(?is)<!--.*?-->", " ")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(p|div|li|h[1-6]|tr|section|article|header|footer|title)>", "\n")
                .replaceAll("(?s)<[^>]+>", " ");
        s = decodeEntities(s).replace('\u00A0', ' ');
        s = s.replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        s = s.replaceAll(" *\\n *", "\n");
        s = s.replaceAll("\\n{3,}", "\n\n");
        return s.trim();
    }

    private static String extractTitle(String html) {
        Matcher m = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        return m.find() ? stripHtml(m.group(1)).replace('\n', ' ').trim() : "";
    }

    private static JSONArray extractLinks(String html, String baseUrl) {
        JSONArray links = new JSONArray();
        if (html == null) return links;
        Matcher m = Pattern.compile("(?is)<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>").matcher(html);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        while (m.find() && links.length() < 80) {
            String href = decodeEntities(m.group(1)).trim();
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:") || href.startsWith("mailto:")) continue;
            String abs;
            try {
                abs = new URL(new URL(baseUrl), href).toString();
            } catch (Exception e) {
                continue;
            }
            if (!isHttpUrl(abs)) continue;
            if (!seen.add(abs)) continue;
            String text = stripHtml(m.group(2)).replace('\n', ' ').trim();
            if (text.isEmpty()) text = abs;
            if (text.length() > 120) text = text.substring(0, 120);
            try {
                links.put(new JSONObject().put("text", text).put("url", abs));
            } catch (Exception ignored) {}
        }
        return links;
    }

    private static void browserSearch(OutputStream out, String q) throws Exception {
        String query = q == null ? "" : q.trim();
        if (query.isEmpty()) { json(out, 400, error("missing q")); return; }
        String url = "https://cn.bing.com/search?q=" + URLEncoder.encode(query, "UTF-8") + "&setlang=zh-Hans";
        FetchResult r = httpGet(url);
        JSONArray results = new JSONArray();
        boolean ok = r != null && r.status > 0 && r.status < 500 && r.body != null;
        if (ok) {
            String html = r.body;
            Matcher block = Pattern.compile("(?is)<li class=\"b_algo\"[^>]*>.*?</li>").matcher(html);
            while (block.find() && results.length() < 8) {
                String part = block.group();
                String link = null, title = null, snippet = "";
                Matcher a = Pattern.compile("(?is)<h2[^>]*>\\s*<a[^>]*?href=\"([^\"]+)\"[^>]*>(.*?)</a>").matcher(part);
                if (a.find()) {
                    link = decodeEntities(a.group(1));
                    title = stripHtml(a.group(2)).replace('\n', ' ').trim();
                }
                Matcher p = Pattern.compile("(?is)<p[^>]*>(.*?)</p>").matcher(part);
                if (p.find()) snippet = stripHtml(p.group(1)).replace('\n', ' ').trim();
                if (link != null && title != null && !title.isEmpty()) {
                    if (snippet.length() > 240) snippet = snippet.substring(0, 240) + "…";
                    results.put(new JSONObject().put("title", title).put("url", decodeEntities(link)).put("snippet", snippet));
                }
            }
            if (results.length() == 0) {
                Matcher a = Pattern.compile("(?is)<h2[^>]*>\\s*<a[^>]*?href=\"(https?://[^\"]+)\"[^>]*>(.*?)</a>").matcher(html);
                while (a.find() && results.length() < 8) {
                    String link = decodeEntities(a.group(1));
                    String title = stripHtml(a.group(2)).replace('\n', ' ').trim();
                    if (title.isEmpty() || link.contains("bing.com")) continue;
                    results.put(new JSONObject().put("title", title).put("url", link).put("snippet", ""));
                }
            }
            // 兜底：抓取页面正文前 1500 字返回，避免解析不到结果时完全无信息
            if (results.length() == 0) {
                String text = stripHtml(html);
                if (text.length() > 1500) text = text.substring(0, 1500);
                json(out, 200, new JSONObject().put("ok", true).put("engine", "bing").put("query", query)
                        .put("results", results).put("pageText", text));
                return;
            }
        }
        json(out, ok ? 200 : 502, new JSONObject().put("ok", ok).put("engine", "bing").put("query", query)
                .put("searchUrl", url).put("results", results)
                .put("error", ok ? JSONObject.NULL : "无法访问搜索服务"));
    }

    private static void browserFetch(OutputStream out, String rawUrl) throws Exception {
        String url = normalizeUrl(rawUrl);
        if (!isHttpUrl(url)) { json(out, 400, error("only http/https url is supported")); return; }
        FetchResult r = httpGet(url);
        if (r == null) { json(out, 502, new JSONObject().put("ok", false).put("url", url).put("error", "请求失败")); return; }
        String html = r.body == null ? "" : r.body;
        String title = extractTitle(html);
        String text = stripHtml(html);
        boolean truncated = false;
        if (text.length() > 12000) { text = text.substring(0, 12000) + "\n…"; truncated = true; }
        JSONArray links = extractLinks(html, r.url);
        json(out, 200, new JSONObject()
                .put("ok", r.status > 0 && r.status < 500)
                .put("url", r.url)
                .put("status", r.status)
                .put("contentType", r.contentType == null ? "" : r.contentType)
                .put("title", title)
                .put("text", text)
                .put("links", links)
                .put("truncated", truncated));
    }

    private static void browserOpenUi(OutputStream out, String rawUrl) throws Exception {
        String url = normalizeUrl(rawUrl);
        if (!isHttpUrl(url)) { json(out, 400, error("only http/https url is supported")); return; }
        try {
            Intent i = new Intent(app, BrowserActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            i.putExtra(BrowserActivity.EXTRA_URL, url);
            app.startActivity(i);
            json(out, 200, new JSONObject().put("ok", true).put("opened", url));
        } catch (Exception e) {
            json(out, 500, error("cannot open browser: " + e));
        }
    }

    private static JSONObject keyboard(String action) throws Exception {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm == null) return error("无法获取输入法服务");
            String a = action == null ? "show" : action.toLowerCase();
            if (a.equals("hide")) {
                imm.toggleSoftInput(android.view.inputmethod.InputMethodManager.HIDE_IMPLICIT_ONLY, 0);
            } else {
                imm.toggleSoftInput(android.view.inputmethod.InputMethodManager.SHOW_FORCED, 0);
            }
            return new JSONObject().put("ok", true).put("action", a);
        } catch (Throwable t) {
            return error("键盘控制失败: " + t);
        }
    }

    private static JSONObject controlStatus() throws Exception {
        return new JSONObject()
                .put("accessibility", DeviceUtils.accessibilityEnabled(app))
                .put("deviceControlReady", KimiAccessibilityService.isEnabled())
                .put("hint", DeviceUtils.accessibilityEnabled(app)
                        ? "无障碍服务已开启，Agent 可直接操控手机"
                        : "请到 App 的「手机权限」页开启无障碍服务");
    }

    private static JSONObject rootStatus() throws Exception {
        boolean file = DeviceUtils.rootDetected();
        boolean usable = DeviceUtils.suAvailable();
        return new JSONObject()
                .put("suFileFound", file)
                .put("suUsable", usable)
                .put("shizukuInstalled", DeviceUtils.shizukuInstalled(app))
                .put("note", usable
                        ? "设备已 root 且 su 可用，Agent 可在 Ubuntu 内通过 su 执行 root 命令"
                        : (file ? "检测到 su 文件但当前不可用（未授权或未 root）"
                                : "设备未 root；普通应用无法获取系统最高权限，无障碍服务是合规的最强操控能力"));
    }

    private static float parseFloat(String s, float def) {
        try { return Float.parseFloat(s); } catch (Throwable t) { return def; }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s); } catch (Throwable t) { return def; }
    }

    private static JSONObject permissionJson() throws Exception {
        return new JSONObject()
                .put("microphone", DeviceUtils.micGranted(app))
                .put("sharedStorage", DeviceUtils.storageGranted(app))
                .put("notifications", DeviceUtils.notificationsGranted(app))
                .put("accessibility", DeviceUtils.accessibilityEnabled(app))
                .put("deviceControl", KimiAccessibilityService.isEnabled())
                .put("rootDetected", DeviceUtils.rootDetected())
                .put("rootUsable", DeviceUtils.suAvailable());
    }

    private static void recordAudio(OutputStream out, int seconds) throws Exception {
        if (!DeviceUtils.micGranted(app)) { json(out, 403, error("RECORD_AUDIO not granted")); return; }
        if (!DeviceUtils.storageGranted(app)) { json(out, 403, error("shared storage not granted")); return; }
        synchronized (RECORD_LOCK) {
            File dir = new File(Environment.getExternalStorageDirectory(), "KimiCode");
            if (!dir.exists() && !dir.mkdirs()) { json(out, 500, error("cannot create KimiCode directory")); return; }
            File output = new File(dir, "record-" + System.currentTimeMillis() + ".m4a");
            MediaRecorder recorder = new MediaRecorder();
            boolean recording = false;
            try {
                recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
                recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
                recorder.setAudioSamplingRate(44100);
                recorder.setAudioEncodingBitRate(96000);
                recorder.setOutputFile(output.getAbsolutePath());
                recorder.prepare();
                recorder.start();
                recording = true;
                Thread.sleep(seconds * 1000L);
                recorder.stop();
                recording = false;
                json(out, 200, new JSONObject().put("ok", true).put("path", displayPath(output))
                        .put("seconds", seconds).put("bytes", output.length()));
            } finally {
                if (recording) try { recorder.stop(); } catch (Exception ignored) {}
                recorder.release();
            }
        }
    }

    /** 只允许共享存储，避免桥接命令越权读取 App 或系统私有目录 */
    private static File resolveShared(String raw) throws Exception {
        File root = Environment.getExternalStorageDirectory().getCanonicalFile();
        String value = raw == null || raw.trim().isEmpty() ? "/sdcard" : raw.trim();
        if (value.equals("/sdcard")) return root;
        String relative;
        if (value.startsWith("/sdcard/")) relative = value.substring(8);
        else if (value.startsWith(root.getAbsolutePath() + "/")) relative = value.substring(root.getAbsolutePath().length() + 1);
        else if (!value.startsWith("/")) relative = value;
        else throw new SecurityException("only /sdcard is accessible");
        File result = new File(root, relative).getCanonicalFile();
        if (!result.getAbsolutePath().equals(root.getAbsolutePath())
                && !result.getAbsolutePath().startsWith(root.getAbsolutePath() + File.separator)) {
            throw new SecurityException("path escapes shared storage");
        }
        return result;
    }

    private static String displayPath(File f) throws Exception {
        String root = Environment.getExternalStorageDirectory().getCanonicalPath();
        String path = f.getCanonicalPath();
        if (path.equals(root)) return "/sdcard";
        return path.startsWith(root + "/") ? "/sdcard/" + path.substring(root.length() + 1) : path;
    }

    private static String readHeaderBlock(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int matched = 0;
        while (out.size() < 32768) {
            int b = in.read();
            if (b < 0) break;
            out.write(b);
            if ((matched == 0 || matched == 2) && b == '\r') matched++;
            else if ((matched == 1 || matched == 3) && b == '\n') matched++;
            else matched = b == '\r' ? 1 : 0;
            if (matched == 4) break;
        }
        return out.toString("ISO-8859-1");
    }

    private static Map<String, String> parseQuery(String q) throws Exception {
        Map<String, String> out = new HashMap<>();
        if (q == null || q.isEmpty()) return out;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            out.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
        }
        return out;
    }

    private static JSONObject error(String message) throws Exception {
        return new JSONObject().put("ok", false).put("error", message == null ? "unknown" : message);
    }

    private static void json(OutputStream out, int code, JSONObject value) throws Exception {
        send(out, code, "application/json; charset=utf-8", value.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void send(OutputStream out, int code, String type, byte[] body) throws Exception {
        String reason = code == 200 ? "OK" : "ERROR";
        String head = "HTTP/1.1 " + code + " " + reason + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = input.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static void writeFile(File f, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
