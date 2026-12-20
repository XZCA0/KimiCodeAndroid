package com.kimicode.mobile;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.accessibilityservice.GestureDescription;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * Agent 直接操控手机的核心：无障碍服务。
 * 授权后，本地 Ubuntu Agent 可通过 android 命令完成点击/输入/滑动/读屏/启动应用/全局按键/截图等。
 * 所有 UI 操作切回主线程执行，桥接线程同步等待结果。
 */
public final class KimiAccessibilityService extends AccessibilityService {

    private static final String TAG = "KimiA11y";
    private static final int MAX_NODES = 400;
    private static volatile KimiAccessibilityService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile String lastPackage = "";

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) info = new AccessibilityServiceInfo();
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                    | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
            info.notificationTimeout = 80;
            info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
            setServiceInfo(info);
        } catch (Throwable t) {
            Log.w(TAG, "onServiceConnected: " + t);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        CharSequence pkg = event.getPackageName();
        if (pkg != null && pkg.length() > 0) lastPackage = pkg.toString();
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    static boolean isEnabled() {
        return instance != null;
    }

    // --------------------------------------------------------------- 工具：主线程同步执行

    private interface MainJob { void run(); }

    private void onMain(MainJob job, long timeoutMs) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            job.run();
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        main.post(() -> {
            try { job.run(); } catch (Throwable t) { Log.w(TAG, "main job: " + t); }
            finally { latch.countDown(); }
        });
        try { latch.await(timeoutMs, TimeUnit.MILLISECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }
    private static JSONObject fail(String msg) throws Exception {
        return new JSONObject().put("ok", false).put("error", msg == null ? "unknown" : msg);
    }

    // --------------------------------------------------------------- 点击 / 手势

    static JSONObject tap(float x, float y) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        final boolean[] done = {false};
        s.onMain(() -> {
            try {
                Path path = new Path();
                path.moveTo(x, y);
                GestureDescription.StrokeDescription stroke =
                        new GestureDescription.StrokeDescription(path, 0, 90);
                GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
                done[0] = s.dispatchGesture(gesture, null, null);
            } catch (Throwable t) { Log.w(TAG, "tap: " + t); }
        }, 3000);
        return done[0] ? ok() : fail("点击未被系统接受");
    }

    static JSONObject swipe(float x1, float y1, float x2, float y2, long duration) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        final long dur = Math.max(120, Math.min(3000, duration));
        final boolean[] done = {false};
        s.onMain(() -> {
            try {
                Path path = new Path();
                path.moveTo(x1, y1);
                path.lineTo(x2, y2);
                GestureDescription.StrokeDescription stroke =
                        new GestureDescription.StrokeDescription(path, 0, dur);
                GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
                done[0] = s.dispatchGesture(gesture, null, null);
            } catch (Throwable t) { Log.w(TAG, "swipe: " + t); }
        }, 4000);
        return done[0] ? ok() : fail("滑动未被系统接受");
    }

    /** 按文字点击：先精确后包含，优先可点击节点；找不到可点击节点则向上找可点击父节点 */
    static JSONObject clickText(String needle) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        if (needle == null || needle.trim().isEmpty()) return fail("缺少文字");
        final String key = needle.trim();
        final boolean[] done = {false};
        s.onMain(() -> {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return;
            try {
                AccessibilityNodeInfo target = findClickableByText(root, key);
                if (target != null) done[0] = target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            } catch (Throwable t) { Log.w(TAG, "clickText: " + t); }
            finally { root.recycle(); }
        }, 3000);
        return done[0] ? ok() : fail("未找到可点击的「" + key + "」");
    }

    private static AccessibilityNodeInfo findClickableByText(AccessibilityNodeInfo node, String key) {
        if (node == null) return null;
        String text = node.getText() == null ? "" : node.getText().toString();
        String desc = node.getContentDescription() == null ? "" : node.getContentDescription().toString();
        boolean match = text.equals(key) || desc.equals(key);
        if (!match) match = (!text.isEmpty() && text.contains(key)) || (!desc.isEmpty() && desc.contains(key));
        if (match && node.isClickable()) return node;
        // 文字匹配但自身不可点击 -> 找可点击祖先
        if (match) {
            AccessibilityNodeInfo p = node.getParent();
            while (p != null) {
                if (p.isClickable()) return p;
                AccessibilityNodeInfo q = p.getParent();
                p = q;
            }
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            AccessibilityNodeInfo r = findClickableByText(child, key);
            if (r != null) return r;
        }
        return null;
    }

    /** 向当前焦点输入框输入文字；没有焦点则取第一个可编辑节点 */
    static JSONObject input(String text) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        if (text == null) return fail("缺少文本");
        final String value = text;
        final boolean[] done = {false};
        s.onMain(() -> {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return;
            try {
                AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                if (focused == null) focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
                AccessibilityNodeInfo target = (focused != null && focused.isEditable()) ? focused : findEditable(root);
                if (target == null) return;
                Bundle b = new Bundle();
                b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
                done[0] = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
            } catch (Throwable t) { Log.w(TAG, "input: " + t); }
            finally { root.recycle(); }
        }, 3000);
        return done[0] ? ok() : fail("未找到可输入的光标");
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isEnabled()) return node;
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo r = findEditable(node.getChild(i));
            if (r != null) return r;
        }
        return null;
    }

    /** 滚动：direction = up/down/left/right，优先节点滚动，失败则手势 */
    static JSONObject scroll(String direction) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        String dir = direction == null ? "down" : direction.toLowerCase();
        final boolean[] done = {false};
        s.onMain(() -> {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return;
            try {
                int action = -1;
                if (dir.equals("up")) action = AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
                else if (dir.equals("down")) action = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD;
                if (action >= 0) {
                    AccessibilityNodeInfo scroller = findScrollable(root);
                    if (scroller != null) done[0] = scroller.performAction(action);
                }
            } catch (Throwable t) { Log.w(TAG, "scroll: " + t); }
            finally { root.recycle(); }
        }, 3000);
        if (done[0]) return ok();

        android.graphics.Point size = screenSize(s);
        int cx = size.x / 2;
        if (dir.equals("up")) return swipe(cx, (int)(size.y * 0.75f), cx, (int)(size.y * 0.25f), 420);
        if (dir.equals("down")) return swipe(cx, (int)(size.y * 0.25f), cx, (int)(size.y * 0.75f), 420);
        if (dir.equals("left")) return swipe((int)(size.x * 0.8f), size.y / 2, (int)(size.x * 0.2f), size.y / 2, 420);
        if (dir.equals("right")) return swipe((int)(size.x * 0.2f), size.y / 2, (int)(size.x * 0.8f), size.y / 2, 420);
        return fail("未知方向: " + dir);
    }

    private static AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return node;
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo r = findScrollable(node.getChild(i));
            if (r != null) return r;
        }
        return null;
    }

    private static android.graphics.Point screenSize(KimiAccessibilityService s) {
        android.graphics.Point p = new android.graphics.Point();
        try {
            android.view.WindowManager wm = (android.view.WindowManager) s.getSystemService(WINDOW_SERVICE);
            if (wm != null) wm.getDefaultDisplay().getRealSize(p);
        } catch (Throwable ignored) {
            p.set(2400, 1080);
        }
        if (p.x <= 0 || p.y <= 0) p.set(2400, 1080);
        return p;
    }

    /** 读屏：返回当前窗口的控件层级（类名/文本/描述/边界/可点击） */
    static JSONObject dump() throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        final JSONArray nodes = new JSONArray();
        final int[] count = {0};
        s.onMain(() -> {
            AccessibilityNodeInfo root = s.getRootInActiveWindow();
            if (root == null) return;
            try { walk(root, nodes, count, 0); }
            catch (Throwable t) { Log.w(TAG, "dump: " + t); }
            finally { root.recycle(); }
        }, 4000);
        return new JSONObject()
                .put("ok", true)
                .put("package", s.lastPackage)
                .put("count", count[0])
                .put("nodes", nodes);
    }

    private static void walk(AccessibilityNodeInfo node, JSONArray out, int[] count, int depth) {
        if (node == null || count[0] >= MAX_NODES || depth > 24) return;
        try {
            CharSequence t = node.getText();
            CharSequence d = node.getContentDescription();
            String text = t == null ? "" : t.toString();
            String desc = d == null ? "" : d.toString();
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            JSONObject o = new JSONObject();
            o.put("class", node.getClassName() == null ? "" : node.getClassName().toString());
            o.put("text", text.length() > 160 ? text.substring(0, 160) : text);
            o.put("desc", desc.length() > 160 ? desc.substring(0, 160) : desc);
            o.put("clickable", node.isClickable());
            o.put("editable", node.isEditable());
            o.put("scrollable", node.isScrollable());
            o.put("checked", node.isChecked());
            o.put("bounds", r.left + "," + r.top + "," + r.right + "," + r.bottom);
            out.put(o);
            count[0]++;
        } catch (Throwable ignored) {
        }
        int n = node.getChildCount();
        for (int i = 0; i < n && count[0] < MAX_NODES; i++) {
            walk(node.getChild(i), out, count, depth + 1);
        }
    }

    static JSONObject currentApp() throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        String pkg = s.lastPackage;
        String label = pkg;
        try {
            android.content.pm.PackageManager pm = s.getPackageManager();
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            label = pm.getApplicationLabel(ai).toString();
        } catch (Throwable ignored) {
        }
        return ok().put("package", pkg).put("label", label);
    }

    static JSONObject globalAction(String action) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        int a;
        String key = action == null ? "" : action.toLowerCase();
        if (key.equals("home")) a = GLOBAL_ACTION_HOME;
        else if (key.equals("back")) a = GLOBAL_ACTION_BACK;
        else if (key.equals("recents") || key.equals("recent")) a = GLOBAL_ACTION_RECENTS;
        else if (key.equals("notifications")) a = GLOBAL_ACTION_NOTIFICATIONS;
        else if (key.equals("quicksettings") || key.equals("quick")) a = GLOBAL_ACTION_QUICK_SETTINGS;
        else if (key.equals("power")) a = GLOBAL_ACTION_POWER_DIALOG;
        else if (key.equals("lock")) a = GLOBAL_ACTION_LOCK_SCREEN;
        else return fail("未知按键: " + action);
        final int act = a;
        final boolean[] done = {false};
        s.onMain(() -> {
            try { done[0] = s.performGlobalAction(act); }
            catch (Throwable t) { Log.w(TAG, "globalAction: " + t); }
        }, 3000);
        return done[0] ? ok().put("action", key) : fail("按键未被系统接受");
    }

    static JSONObject launchApp(String query) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        if (query == null || query.trim().isEmpty()) return fail("缺少包名或应用名");
        final String q = query.trim();
        android.content.Intent intent = null;
        android.content.pm.PackageManager pm = s.getPackageManager();
        // 先按包名精确启动
        try {
            intent = pm.getLaunchIntentForPackage(q);
        } catch (Throwable ignored) {
        }
        // 再按应用名模糊匹配
        if (intent == null) {
            java.util.List<android.content.pm.ResolveInfo> apps = pm.queryIntentActivities(
                    new android.content.Intent(android.content.Intent.ACTION_MAIN)
                            .addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0);
            for (android.content.pm.ResolveInfo ri : apps) {
                String label = ri.loadLabel(pm).toString();
                if (label.equalsIgnoreCase(q) || label.contains(q)) {
                    intent = pm.getLaunchIntentForPackage(ri.activityInfo.packageName);
                    if (intent != null) break;
                }
            }
        }
        if (intent == null) return fail("未找到应用: " + q);
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            s.startActivity(intent);
            return ok().put("launched", intent.getComponent() == null ? q : intent.getComponent().getPackageName());
        } catch (Throwable t) {
            return fail("启动失败: " + t);
        }
    }

    static JSONObject apps(String keyword) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        String kw = keyword == null ? "" : keyword.toLowerCase();
        JSONArray arr = new JSONArray();
        android.content.pm.PackageManager pm = s.getPackageManager();
        java.util.List<android.content.pm.ResolveInfo> list = pm.queryIntentActivities(
                new android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0);
        java.util.Collections.sort(list, new java.util.Comparator<android.content.pm.ResolveInfo>() {
            @Override public int compare(android.content.pm.ResolveInfo a, android.content.pm.ResolveInfo b) {
                return a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString());
            }
        });
        for (android.content.pm.ResolveInfo ri : list) {
            String label = ri.loadLabel(pm).toString();
            String pkg = ri.activityInfo.packageName;
            if (!kw.isEmpty() && !label.toLowerCase().contains(kw) && !pkg.toLowerCase().contains(kw)) continue;
            arr.put(new JSONObject().put("label", label).put("package", pkg));
            if (arr.length() >= 300) break;
        }
        return ok().put("count", arr.length()).put("apps", arr);
    }

    /**
     * 截图：仅 Android 14 (API 34)+ 无障碍 takeScreenshot 可用。
     * 用反射调用，避免 minSdk 26 环境直接引用 API 34 类型导致低版本类校验失败。
     */
    static JSONObject screenshot(String path) throws Exception {
        final KimiAccessibilityService s = instance;
        if (s == null) return fail("无障碍服务未开启");
        if (Build.VERSION.SDK_INT < 34) return fail("截图需要 Android 14 或更高版本");
        final String outPath = (path == null || path.trim().isEmpty())
                ? "/sdcard/KimiCode/screen-" + System.currentTimeMillis() + ".png" : path.trim();
        final CountDownLatch latch = new CountDownLatch(1);
        final JSONObject[] result = {fail("截图超时")};

        s.onMain(() -> {
            try {
                // AccessibilityService.TakeScreenshotCallback 反射代理
                Class<?> cbClass = Class.forName("android.accessibilityservice.AccessibilityService$TakeScreenshotCallback");
                InvocationHandler handler = (proxy, method, args) -> {
                    if ("onSuccess".equals(method.getName()) && args != null && args.length > 0) {
                        Object shotResult = args[0];
                        try {
                            Bitmap bmp = bitmapFromScreenshotResult(shotResult);
                            if (bmp == null) {
                                result[0] = fail("无法从截图结果生成位图");
                            } else {
                                File f = new File(outPath);
                                File parent = f.getParentFile();
                                if (parent != null) parent.mkdirs();
                                try (FileOutputStream fos = new FileOutputStream(f)) {
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                                }
                                result[0] = ok().put("path", outPath)
                                        .put("width", bmp.getWidth()).put("height", bmp.getHeight());
                                bmp.recycle();
                            }
                        } catch (Throwable t) {
                            result[0] = fail("保存失败: " + t);
                        } finally {
                            latch.countDown();
                        }
                    } else if ("onFailure".equals(method.getName())) {
                        int code = (args != null && args.length > 0 && args[0] instanceof Integer)
                                ? (Integer) args[0] : -1;
                        result[0] = fail("截图失败，错误码 " + code);
                        latch.countDown();
                    }
                    return null;
                };
                Object callback = Proxy.newProxyInstance(
                        KimiAccessibilityService.class.getClassLoader(), new Class<?>[]{cbClass}, handler);

                Method take = AccessibilityService.class.getMethod(
                        "takeScreenshot", int.class, Executor.class, cbClass);
                final Handler mainHandler = s.main;
                Executor executor = command -> mainHandler.post(command);
                take.invoke(s, Display.DEFAULT_DISPLAY, executor, callback);
            } catch (Throwable t) {
                try { result[0] = new JSONObject().put("ok", false).put("error", "截图异常: " + t); }
                catch (Throwable ignored) {}
                latch.countDown();
            }
        }, 1000);

        try { latch.await(12, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return result[0];
    }

    /** ScreenshotResult -> Bitmap：API 34 无 getBitmap，需经 HardwareBuffer */
    private static Bitmap bitmapFromScreenshotResult(Object shotResult) throws Exception {
        Class<?> cls = shotResult.getClass();
        Method hbMethod = cls.getMethod("getHardwareBuffer");
        Object hardwareBuffer = hbMethod.invoke(shotResult);
        if (hardwareBuffer == null) return null;
        android.hardware.HardwareBuffer hb = (android.hardware.HardwareBuffer) hardwareBuffer;
        android.graphics.ColorSpace cs = null;
        try {
            Method csMethod = cls.getMethod("getColorSpace");
            cs = (android.graphics.ColorSpace) csMethod.invoke(shotResult);
        } catch (Throwable ignored) {
        }
        Bitmap hwBitmap = Bitmap.wrapHardwareBuffer(hb, cs);
        if (hwBitmap == null) return null;
        Bitmap copy = hwBitmap.copy(Bitmap.Config.ARGB_8888, false);
        hwBitmap.recycle();
        return copy;
    }
}
