# Kimi web（KimiCodeAndroid）

把 [Kimi Code](https://www.moonshot.cn/)（`@moonshot-ai/kimi-code`）的 Web 界面「装进」安卓手机：在 App 内部署一套 Ubuntu + Node.js 环境，本地启动 `kimi web` 服务，并以全局横屏、沉浸式全屏、桌面比例的方式呈现。

无需 root、无需 Termux、无需手动敲命令——首次启动自动完成环境准备，之后秒开。

> ⚠️ 本项目是 **Kimi Code 的第三方 Android 运行器/容器**，与 Moonshot AI（月之暗面）无隶属关系。Kimi Code 及其图标、商标归其各自权利人所有。使用前请遵守 Kimi Code 的服务条款。

---

## 📌 项目状态

| 模块 | 状态      | 说明                          |
| ---- | --------- | ----------------------------- |
| 源码 | ✅ 已开源 | 完整 Android 工程，可直接构建 |
| 文档 | ✅ 已完成 | 本 README                     |
| APK  | ✅ 已发布 | v4.7.8，见 Releases           |
| 许可 | MIT       | 内置第三方组件遵循各自许可    |

### 关键版本

| 组件          | 版本                                     |
| ------------- | ---------------------------------------- |
| 应用版本      | 4.7.8（versionCode 30）                  |
| 系统要求      | Android 8.0+（minSdk 26 / targetSdk 34） |
| Node.js       | 24.24.0（arm64）                         |
| Ubuntu rootfs | 24.04.5 base（arm64）                    |
| Gradle / AGP  | 8.9 / 8.6.1                              |

---

## ✨ 特性

| 类别           | 说明                                                                                          |
| -------------- | --------------------------------------------------------------------------------------------- |
| 本地运行       | 内置 Ubuntu 24.04 rootfs + Node.js 24，通过 proot 在无 root 环境运行                          |
| 一键部署       | 自动解压系统 → 安装 Node → `npm install -g @moonshot-ai/kimi-code` → 启动 `kimi web`          |
| 全局横屏       | 锁定横屏，全局沉浸式全屏，隐藏状态栏/导航栏、覆盖刘海区域                                     |
| 桌面比例       | WebView 注入桌面 UA + viewport 自适应，按电脑桌面版比例缩放显示                               |
| 内置浏览器     | 外链自动在内置浏览器打开，同样支持桌面 UA 与电脑比例                                          |
| Agent 手机操控 | 通过无障碍服务暴露 `tap/swipe/type/screenshot/launch` 等能力，供 Kimi 里的 Agent 直接操作手机 |
| 后台保活       | 前台服务 + 唤醒锁 + 开机自启 + 电池优化白名单，降低被系统回收概率                             |
| 完备权限       | 存储、录音、通知、文件上传、软键盘主动弹出等                                                  |

---

## 🧠 工作原理

```
Android App
|- MainActivity               横屏 · 沉浸式全屏 · 隐藏状态栏 / 导航栏
|- WebView                    桌面 UA · 桌面比例缩放
|     <->                     http://127.0.0.1:端口（仅本机回环 + token）
|- KimiEngine                 bootstrap · 快连 · 自动重启
|- AndroidBridge              loopback HTTP + token
|- KimiAccessibilityService   tap / swipe / type / screenshot
|- KimiKeepAliveService       前台服务 + 唤醒锁
`- proot                      exec kimi web --host 127.0.0.1
   `- Ubuntu 24.04 rootfs（内置，arm64）
      |- /opt/node/bin        Node.js 24
      `- kimi                 @moonshot-ai/kimi-code
```

- **rootfs**：内置 `ubuntu-base`（arm64），用自研 `TarGzExtractor` 解压（兼容 gzip + PAX/长路径/软硬链接）。
- **Node**：内置 Node.js 24（arm64），其他架构首次运行时自动从镜像下载。
- **proot**：`jniLibs` 内置 proot 相关 `.so`（arm64-v8a / armeabi-v7a / x86_64）。
- **连接**：`kimi web` 仅监听 `127.0.0.1`，App 通过共享日志读取 token 与端口，带「端口可达性探测 + 自动重启」自愈闭环。

---

## 📁 目录结构

```
KimiCodeAndroid/
├── app/
│   ├── build.gradle                     # 应用构建配置
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/kimicode/mobile/    # 全部 Java 源码（无 AndroidX，纯 framework API）
│       ├── jniLibs/                     # proot 相关 .so（3 个 ABI）
│       ├── res/                         # 布局、图标、主题
│       └── assets/
│           ├── agent-brain.md           # 注入给 Kimi Agent 的手机操作说明
│           ├── android-cli.js           # 手机能力 CLI（权限/存储/录音/操控等）
│           ├── plugins.json / plugins/  # 插件描述
│           ├── node-arm64.bin           # ★ 内置 Node.js（需自行下载，见下）
│           └── ubuntu-base-arm64.bin    # ★ 内置 Ubuntu rootfs（需自行下载，见下）
├── scripts/
│   └── fetch_assets.sh                  # 一键下载内置资源
├── build.gradle / settings.gradle / gradle.properties
├── gradlew / gradle/wrapper/            # Gradle 8.9 wrapper
├── LICENSE
└── README.md
```

---

## 🔨 构建

### 环境要求

| 依赖                  | 版本                                  |
| --------------------- | ------------------------------------- |
| JDK                   | 17                                    |
| Android SDK           | compileSdk 34                         |
| Gradle                | 8.9（使用自带 wrapper，无需手动安装） |
| Android Gradle Plugin | 8.6.1                                 |

### 1. 准备内置资源（可选）

内置资源体积较大（约 88MB），**不随仓库分发**。二选一：

- **方式 A（推荐，离线安装）**：运行脚本下载并内置资源

  ```bash
  bash scripts/fetch_assets.sh
  ```

  脚本会下载 `node-arm64.bin` 与 `ubuntu-base-arm64.bin` 到 `app/src/main/assets/`。

- **方式 B（轻量构建）**：跳过本步直接构建，APK 首次启动时会自动从镜像联网下载资源。

### 2. 构建 APK

```bash
./gradlew assembleRelease
```

产物位于 `app/build/outputs/apk/release/app-release.apk`。

> 说明：`release` 目前使用 debug 签名以便直接安装；如需正式发布，请在 `app/build.gradle` 中替换为自己的 `signingConfig`。

---

## 📱 使用

1. 安装 APK，打开 **Kimi web**。
2. 首次启动会自动完成：解压 Ubuntu → 安装 Node → 安装 Kimi Code → 启动 `kimi web`（首次耗时较长，请耐心等待）。
3. 进入界面后，按 Kimi Code 的引导登录账号即可使用。
4. 建议在「权限」页授予所需权限，并在系统设置中开启无障碍服务、加入电池优化白名单，以获得完整体验。

### 权限一览

| 权限                | 用途                                    |
| ------------------- | --------------------------------------- |
| 网络                | 连接本地服务、下载资源、Agent 联网      |
| 存储 / 全部文件访问 | 读写文件、Agent 管理本地文件            |
| 录音                | 语音输入                                |
| 无障碍服务          | Agent 操控手机（点击/滑动/输入/截图等） |
| 忽略电池优化        | 后台保活                                |
| 开机自启            | 开机后恢复本地服务                      |
| 前台服务 + 唤醒锁   | 保持本地服务存活                        |
| 通知                | 前台服务通知                            |

---

## 🛡️ 安全与免责声明

- 本项目会下载并执行第三方程序（Node.js、`@moonshot-ai/kimi-code`），请自行评估来源可信度。
- 无障碍服务、文件访问等权限能力较强，请仅在你信任的场景下开启。
- 本项目仅供学习、研究与个人使用，**请勿用于任何违反法律法规或 Kimi Code 服务条款的用途**。使用者需自行承担相应责任。

---

## 📄 License

[MIT](./LICENSE)

---

## ❓ FAQ

**Q：为什么 APK 很大 / 为什么首次启动很慢？**
A：因为内置了 Ubuntu 系统与 Node.js（约 88MB），首次启动还要安装 Kimi Code。之后再次进入会走快连，秒开。

**Q：非 arm64 手机能用吗？**
A：可以。arm64 有内置资源；armeabi-v7a / x86_64 首次启动时会自动联网下载对应架构的资源。

**Q：为什么是横屏？**
A：为了让 Kimi Code 的桌面版 Web 界面以电脑比例完整显示，本项目设计为全局横屏沉浸式。

**Q：和 Moonshot AI 是什么关系？**
A：无任何隶属关系。本项目只是把官方的 Kimi Code 跑在手机上并套了一个横屏容器。

---

## 🗓️ 版本记录

| 版本   | 日期       | 说明                                                  |
| ------ | ---------- | ----------------------------------------------------- |
| v4.7.8 | 2026-12-21 | 首个公开发布：源码开源、APK 发布，内置 arm64 运行环境 |

---

## 📮 联系方式

有问题请联系：

- **邮箱**：XZCA0@outlook.com
- **QQ**：1828736059
