package com.kimicode.mobile;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 内置 proot 引擎：在 App 内运行 Ubuntu rootfs，无需 Termux、无需 root */
public final class UbuntuRunner {

    public interface Callback {
        void onResult(int exitCode, String stdout, String stderr);
    }

    public interface Progress {
        void onProgress(String label, int percent);
    }

    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String NODE_VERSION = "v24.24.0";
    private static final String UBUNTU_RELEASE = "24.04.5";

    // 国内镜像优先，官方源兜底。任一可用即可完成安装。
    private static final String[] UBUNTU_MIRRORS = {
            "https://mirrors.aliyun.com/ubuntu-cdimage/ubuntu-base/releases/",
            "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/",
            "https://repo.huaweicloud.com/ubuntu-cdimage/ubuntu-base/releases/",
            "https://cdimage.ubuntu.com/ubuntu-base/releases/"
    };
    private static final String[] NODE_MIRRORS = {
            "https://npmmirror.com/mirrors/node/",
            "https://mirrors.aliyun.com/nodejs-release/",
            "https://mirrors.tuna.tsinghua.edu.cn/nodejs-release/",
            "https://nodejs.org/dist/"
    };

    private UbuntuRunner() {}

    static File rootfs(Context c) { return new File(c.getFilesDir(), "ubuntu"); }
    static File share(Context c) {
        File f = new File(c.getFilesDir(), "share");
        if (!f.exists()) f.mkdirs();
        return f;
    }
    static File cache(Context c) {
        File f = new File(c.getFilesDir(), "cache");
        if (!f.exists()) f.mkdirs();
        return f;
    }
    static String nativeDir(Context c) { return c.getApplicationInfo().nativeLibraryDir; }

    static boolean nativeReady(Context c) {
        return new File(nativeDir(c), "libproot.so").exists();
    }

    /** rootfs 结构标记：解压逻辑升级后更换此值，强制重建旧版残缺 rootfs */
    private static final String ROOTFS_MARK = "kc-rootfs-4-pax";
    /** Node 版本 + 解压器格式标记：PAX 修复前的同名 Node 24 也必须重装 */
    private static final String NODE_MARK = NODE_VERSION + "-pax2";

    static boolean rootfsReady(Context c) {
        // Ubuntu 24.04 中 /bin 是指向 usr/bin 的符号链接，Android 上符号链接可能创建失败，
        // 因此直接检查真实文件 usr/bin/bash，并要求结构标记一致，避免复用旧版残缺 rootfs。
        File r = rootfs(c);
        File mf = new File(r, ".kc_ready");
        boolean markOk = false;
        if (mf.exists()) {
            try {
                byte[] b = new byte[256];
                java.io.FileInputStream in = new java.io.FileInputStream(mf);
                int n = in.read(b);
                in.close();
                markOk = ROOTFS_MARK.equals(new String(b, 0, Math.max(n, 0), StandardCharsets.UTF_8).trim());
            } catch (Exception ignored) {}
        }
        boolean bashOk = new File(r, "usr/bin/bash").exists();
        return markOk && bashOk;
    }

    private static void writeRootfsMark(Context c) {
        try {
            File f = new File(rootfs(c), ".kc_ready");
            FileOutputStream out = new FileOutputStream(f);
            out.write(ROOTFS_MARK.getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Exception ignored) {}
    }

    static boolean nodeReady(Context c) {
        File bin = new File(rootfs(c), "opt/node/bin/node");
        if (!bin.exists()) return false;
        // 版本标记必须与内置 Node 版本一致：旧版残留（如 Node 22）没有标记或版本不符，
        // 会被判为未就绪，触发 prepareNode 清空旧目录并重装新版本。
        File mf = new File(rootfs(c), "opt/node/.kc_node_version");
        if (!mf.exists()) return false;
        try {
            byte[] b = new byte[64];
            java.io.FileInputStream in = new java.io.FileInputStream(mf);
            int n = in.read(b);
            in.close();
            String v = new String(b, 0, Math.max(n, 0), StandardCharsets.UTF_8).trim();
            return NODE_MARK.equals(v);
        } catch (Exception e) {
            return false;
        }
    }

    private static String abi() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && Build.SUPPORTED_ABIS.length > 0) {
                return Build.SUPPORTED_ABIS[0];
            }
        } catch (Exception ignored) {}
        return Build.CPU_ABI;
    }

    private static String rootArch() {
        String a = abi();
        if (a.startsWith("arm64")) return "arm64";
        if (a.startsWith("armeabi")) return "armhf";
        return "amd64";
    }

    private static String nodeArch() {
        String a = abi();
        if (a.startsWith("arm64")) return "arm64";
        if (a.startsWith("armeabi")) return "armv7l";
        return "x64";
    }

    // ---------------------------------------------------------------- 内置资源

    /** 该架构是否有内置 rootfs（当前仅 arm64 内置了用户提供的 24.04.3 rootfs） */
    private static boolean hasBuiltinRootfs() {
        return "arm64".equals(rootArch());
    }

    /** 该架构是否有内置 Node.js（当前仅 arm64） */
    private static boolean hasBuiltinNode() {
        return "arm64".equals(nodeArch());
    }

    /** 从 APK assets 复制内置 tar.gz 到 cache，返回是否成功。
     *  注意：aapt 打包时会去掉 .gz 后缀，APK 内实际名字是不带 .gz 的。 */
    private static boolean copyAsset(Context c, String assetName, File dest, Progress progress, String label) {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            in = c.getAssets().open(assetName);
            long total = in.available();
            out = new FileOutputStream(dest);
            byte[] buf = new byte[32768];
            long read = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                read += n;
                if (total > 0 && progress != null) {
                    progress.onProgress(label, (int) (read * 100 / total));
                }
            }
            return true;
        } catch (Exception e) {
            if (dest.exists()) dest.delete();
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
        }
    }

    // ---------------------------------------------------------------- 下载与解压

    /** 依次尝试多个镜像，任一成功即返回；全部失败则抛出汇总异常 */
    private static void download(String[] urls, File dest, Progress progress, String label, long minBytes) throws IOException {
        StringBuilder errors = new StringBuilder();
        for (String url : urls) {
            try {
                downloadOne(url, dest, progress, label);
                // 完整性校验：文件大小 + gzip 魔数 (0x1f 0x8b)
                if (dest.length() < minBytes) {
                    throw new IOException("文件过小(" + dest.length() + "字节)");
                }
                java.io.FileInputStream check = new java.io.FileInputStream(dest);
                int b1 = check.read(), b2 = check.read();
                check.close();
                if (b1 != 0x1f || b2 != 0x8b) {
                    throw new IOException("文件内容不是有效的 gzip 格式");
                }
                return; // 成功
            } catch (Exception e) {
                String msg = e.toString();
                errors.append("\n• ").append(url).append("\n   ").append(msg);
                if (dest.exists()) dest.delete();
            }
        }
        throw new IOException(label + "失败，已尝试全部镜像：" + errors.toString());
    }

    private static void downloadOne(String url, File dest, Progress progress, String label) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "KimiCodeMobile/2.0");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new IOException("HTTP " + code);
        }
        long total = conn.getContentLengthLong();
        byte[] buf = new byte[32768];
        long read = 0;
        try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(dest)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                read += n;
                if (total > 0 && progress != null) {
                    progress.onProgress(label, (int) (read * 100 / total));
                }
            }
        } finally {
            conn.disconnect();
        }
    }

    static void prepareRootfs(Context c, Progress progress) throws Exception {
        File tgz = new File(cache(c), "ubuntu-base.tar.gz");
        boolean builtinOk = false;
        if (hasBuiltinRootfs()) {
            if (progress != null) progress.onProgress("正在解压 Ubuntu 24.04（内置）", 0);
            builtinOk = copyAsset(c, "ubuntu-base-arm64.bin", tgz, progress, "正在读取内置 Ubuntu")
                    || copyAsset(c, "ubuntu-base-arm64.tar.gz", tgz, progress, "正在读取内置 Ubuntu");
            builtinOk = builtinOk && tgz.length() > 3 * 1024 * 1024;
        }
        if (!builtinOk) {
            String tail = UBUNTU_RELEASE + "/release/ubuntu-base-" + UBUNTU_RELEASE + "-base-" + rootArch() + ".tar.gz";
            String[] urls = new String[UBUNTU_MIRRORS.length];
            for (int i = 0; i < UBUNTU_MIRRORS.length; i++) urls[i] = UBUNTU_MIRRORS[i] + tail;
            if (progress != null) progress.onProgress("下载 Ubuntu 系统（自动选择最快镜像）", 0);
            download(urls, tgz, progress, "下载 Ubuntu 系统", 3 * 1024 * 1024);
        }
        // 重建时清空旧 rootfs，避免旧版残缺文件残留导致 bash 路径错乱
        File rf = rootfs(c);
        if (rf.exists()) deleteRecursively(rf);
        rf.mkdirs();

        if (progress != null) progress.onProgress("正在解压 Ubuntu 系统（首次约需 1-2 分钟）", -1);
        TarGzExtractor.extract(tgz, rootfs(c), 0, null);

        File etc = new File(rootfs(c), "etc");
        if (!etc.exists()) etc.mkdirs();
        try { new File(etc, "resolv.conf").delete(); } catch (Exception ignored) {}
        writeFile(new File(etc, "resolv.conf"),
                "nameserver 223.5.5.5\nnameserver 119.29.29.29\nnameserver 8.8.8.8\n");
        writeFile(new File(etc, "hostname"), "kimicode");
        File rootHome = new File(rootfs(c), "root");
        if (!rootHome.exists()) rootHome.mkdirs();
        File profile = new File(rootHome, ".profile");
        if (!profile.exists()) writeFile(profile, "export PATH=/opt/node/bin:$PATH\nexport HOME=/root\n");
        // proot 及部分程序需要 /tmp 存在且可写
        File tmpDir = new File(rootfs(c), "tmp");
        if (!tmpDir.exists()) tmpDir.mkdirs();
        tmpDir.setWritable(true, false);
        tmpDir.setExecutable(true, false);
        tmpDir.setReadable(true, false);

        // 关键：创建 /bin -> usr/bin 的兼容链接（若符号链接不可用，则退化为复制 bash）
        ensureBinLink(c);

        // 写入结构标记，表示这是一个完整的新版 rootfs
        writeRootfsMark(c);
    }

    /** 确保 /bin/bash 可用：符号链接优先，失败则把 bash 及常用命令复制过去 */
    private static void ensureBinLink(Context c) {
        File r = rootfs(c);
        File usrBin = new File(r, "usr/bin");
        File bin = new File(r, "bin");
        if (bin.exists() && new File(bin, "bash").exists()) return;
        // 尝试符号链接 bin -> usr/bin
        if (!bin.exists()) {
            try {
                java.nio.file.Files.createSymbolicLink(bin.toPath(), usrBin.toPath());
                return;
            } catch (Exception ignored) {}
        }
        // 符号链接不可用：建目录并复制 bash 与 sh
        bin.mkdirs();
        String[] keyCmds = {"bash", "sh", "env", "ln", "mkdir", "rm", "cat", "chmod"};
        for (String cmd : keyCmds) {
            File src = new File(usrBin, cmd);
            if (src.exists()) {
                try {
                    java.nio.file.Files.copy(src.toPath(), new File(bin, cmd).toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    new File(bin, cmd).setExecutable(true, false);
                } catch (Exception ignored) {}
            }
        }
    }

    private static void deleteRecursively(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        f.delete();
    }

    static void prepareNode(Context c, Progress progress) throws Exception {
        File tgz = new File(cache(c), "node.tar.gz");
        boolean builtinOk = false;
        if (hasBuiltinNode()) {
            if (progress != null) progress.onProgress("载入内置 Node.js 24（无需下载）", 0);
            builtinOk = copyAsset(c, "node-arm64.bin", tgz, progress, "载入内置 Node.js")
                    || copyAsset(c, "node-arm64.tar.gz", tgz, progress, "载入内置 Node.js");
            builtinOk = builtinOk && tgz.length() > 3 * 1024 * 1024;
        }
        if (!builtinOk) {
            String tail = NODE_VERSION + "/node-" + NODE_VERSION + "-linux-" + nodeArch() + ".tar.gz";
            String[] urls = new String[NODE_MIRRORS.length];
            for (int i = 0; i < NODE_MIRRORS.length; i++) urls[i] = NODE_MIRRORS[i] + tail;
            if (progress != null) progress.onProgress("下载 Node.js（自动选择最快镜像）", 0);
            download(urls, tgz, progress, "下载 Node.js " + NODE_VERSION, 3 * 1024 * 1024);
        }
        if (progress != null) progress.onProgress("解压 Node.js", -1);
        File dest = new File(rootfs(c), "opt/node");
        // 先清空旧目录，避免旧版本（如 Node 22）的残留文件与新版本混在一起
        if (dest.exists()) deleteRecursively(dest);
        dest.mkdirs();
        TarGzExtractor.extract(tgz, dest, 1, null);
        new File(dest, "bin/node").setExecutable(true, false);
        new File(dest, "bin/npm").setExecutable(true, false);
        // 写入版本标记，供 nodeReady 判断是否需要重装
        writeFile(new File(dest, ".kc_node_version"), NODE_MARK);
    }

    private static void writeFile(File f, String content) throws IOException {
        File p = f.getParentFile();
        if (p != null) p.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    // ---------------------------------------------------------------- proot 执行

    private static List<String> prootArgs(Context c, String command) {
        List<String> a = new ArrayList<>();
        a.add(nativeDir(c) + "/libproot.so");
        a.add("-r");
        a.add(rootfs(c).getAbsolutePath());
        a.add("-0");
        a.add("-w");
        a.add("/root");
        a.add("-b");
        a.add(share(c).getAbsolutePath() + ":/kimi-share");

        // 共享存储映射到 Ubuntu 的 /sdcard；实际读写仍受 Android 存储权限约束
        File external = Environment.getExternalStorageDirectory();
        if (external.exists()) {
            new File(rootfs(c), "sdcard").mkdirs();
            a.add("-b");
            a.add(external.getAbsolutePath() + ":/sdcard");
        }

        addBind(a, "/dev");
        addBind(a, "/dev/pts");
        addBind(a, "/proc");
        addBind(a, "/sys");
        addBind(a, "/apex");

        installAndroidCli(c);
        installAgentBrain(c);
        String full =
                "export PATH=/opt/node/bin:/usr/local/bin:/usr/bin:/bin\n" +
                "export HOME=/root\n" +
                "export LANG=C.UTF-8\n" +
                "export TMPDIR=/tmp\n" +
                "export npm_config_cache=/kimi-share/npm-cache\n" +
                "export npm_config_update_notifier=false\n" +
                command + "\n";
        // 直接用真实路径，避免 /bin 符号链接在 Android 上创建失败时找不到 bash
        File realBash = new File(rootfs(c), "usr/bin/bash");
        String bashPath = realBash.exists() ? "/usr/bin/bash" : "/bin/bash";
        a.add(bashPath);
        a.add("-c");
        a.add(full);
        return a;
    }

    /** 安装供 Agent 使用的 android 命令；通过本机 token 桥调用 Android 能力 */
    private static void installAndroidCli(Context c) {
        File target = new File(rootfs(c), "usr/local/bin/android");
        try (InputStream in = c.getAssets().open("android-cli.js");
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            target.setExecutable(true, false);
        } catch (Exception ignored) {}
    }

    /**
     * 把环境指令写进 Kimi Code 会自动读取的位置，让 Agent 知道自己在手机上、有 android 命令可用。
     * 幂等：内容未变化则不重写，避免影响启动速度。
     */
    private static void installAgentBrain(Context c) {
        byte[] data;
        try (InputStream in = c.getAssets().open("agent-brain.md")) {
            java.io.ByteArrayOutputStream bout = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bout.write(buf, 0, n);
            data = bout.toByteArray();
        } catch (Exception e) {
            return;
        }
        // 工作目录 /root：Kimi Code 会在会话开始时自动读取这些常驻指令
        String[] plainTargets = {
                "root/CLAUDE.md",
                "root/AGENTS.md",
                "root/.kimi-code/AGENTS.md",
                "root/.kimi/AGENTS.md"
        };
        for (String rel : plainTargets) {
            writeIfChanged(c, rel, data);
        }
        // Skill：需要 frontmatter 才能被识别，description 决定触发时机
        String front =
                "---\n" +
                "name: android-phone\n" +
                "description: 在安卓手机上操控设备、打开App或网页、搜索、读屏、点击、输入、截图时使用。当用户说打开某个应用/网页/快手/微信、搜索、查看手机、点击、输入文字时必须使用本技能。\n" +
                "---\n\n";
        byte[] skillData = new byte[front.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + data.length];
        System.arraycopy(front.getBytes(java.nio.charset.StandardCharsets.UTF_8), 0, skillData, 0, front.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
        System.arraycopy(data, 0, skillData, front.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, data.length);
        writeIfChanged(c, "root/.kimi-code/skills/android-phone/SKILL.md", skillData);
        writeIfChanged(c, "root/.kimi/skills/android-phone/SKILL.md", skillData);
    }

    private static void writeIfChanged(Context c, String rel, byte[] data) {
        File f = new File(rootfs(c), rel);
        try {
            if (f.exists() && java.util.Arrays.equals(readAllBytes(f), data)) return;
            File parent = f.getParentFile();
            if (parent != null) parent.mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) { out.write(data); }
        } catch (Exception ignored) {
        }
    }

    private static byte[] readAllBytes(File f) throws IOException {
        try (InputStream in = new java.io.FileInputStream(f); java.io.ByteArrayOutputStream bout = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bout.write(buf, 0, n);
            return bout.toByteArray();
        }
    }

    private static void addBind(List<String> a, String path) {
        if (new File(path).exists()) {
            a.add("-b");
            a.add(path);
        }
    }

    static Process execLong(Context c, String command) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(prootArgs(c, command));
        String lib = nativeDir(c);

        // proot 需要一个宿主机上可写的临时目录来创建 glue rootfs。
        // 默认 /tmp 在安卓 App 沙箱里 often 不可写，必须显式指定 PROOT_TMP_DIR。
        File tmp = new File(c.getCacheDir(), "proot-tmp");
        if (!tmp.exists()) tmp.mkdirs();
        File tmpInner = new File(share(c), "tmp");
        if (!tmpInner.exists()) tmpInner.mkdirs();

        pb.environment().put("LD_LIBRARY_PATH", lib);
        pb.environment().put("PROOT_LOADER", lib + "/libloader.so");
        if (new File(lib, "libloader32.so").exists()) {
            pb.environment().put("PROOT_LOADER_32", lib + "/libloader32.so");
        }
        pb.environment().put("PROOT_TMP_DIR", tmp.getAbsolutePath());
        pb.environment().put("TMPDIR", tmp.getAbsolutePath());
        // 保证宿主 PATH 非空，否则 proot 报 $PATH=(null) 并找不到 /bin/bash
        pb.environment().put("PATH", "/system/bin:/system/xbin:/vendor/bin:" + lib);
        pb.environment().put("HOME", c.getFilesDir().getAbsolutePath());
        pb.environment().put("LANG", "C.UTF-8");
        return pb.start();
    }

    static void run(Context c, String command, Callback callback) {
        POOL.execute(() -> {
            String out = "", err = "";
            int exit = -1;
            try {
                Process p = execLong(c, command);
                out = readAll(p.getInputStream());
                err = readAll(p.getErrorStream());
                exit = p.waitFor();
            } catch (Exception e) {
                err = e.toString();
            }
            final String o = out, e = err;
            final int x = exit;
            if (callback != null) MAIN.post(() -> callback.onResult(x, o, e));
        });
    }

    /** 同步执行一条短命令并返回退出码（在后台线程调用），用于快速探测文件/程序是否存在 */
    static int runExit(Context c, String command) {
        Process p = null;
        try {
            p = execLong(c, command);
            final Process fp = p;
            Thread drain = new Thread(() -> {
                try { readAll(fp.getErrorStream()); } catch (Exception ignored) {}
            }, "proot-stderr");
            drain.setDaemon(true);
            drain.start();
            readAll(p.getInputStream());
            return p.waitFor();
        } catch (Exception e) {
            return -1;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Exception ignored) {}
            }
        }
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (sb.length() < 200000) sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 日志解析

    /** 从共享目录的日志中解析 token 与端口 */
    static String[] readTokenAndPort(Context c) {
        File log = new File(share(c), "kimi-web.log");
        if (!log.exists()) return null;
        String token = null, port = null;
        Pattern tp = Pattern.compile("Token:\\s*(\\S+)");
        Pattern pp = Pattern.compile("http://127\\.0\\.0\\.1:(\\d+)");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new java.io.FileInputStream(log), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                Matcher m = tp.matcher(line);
                if (m.find()) token = m.group(1);
                m = pp.matcher(line);
                if (m.find()) port = m.group(1);
            }
        } catch (Exception ignored) {}
        return token == null ? null : new String[]{token, port == null ? "58627" : port};
    }
}
