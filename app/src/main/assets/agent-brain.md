# 运行环境（最高优先级，必须遵守）

你（Kimi）正运行在**用户的安卓手机**上，而不是电脑。你的家目录是 `/root`，运行在一个 proot Ubuntu 容器里，`kimi web --no-open --host 127.0.0.1` 提供 Web 界面。

## 硬性事实
- 这里**没有图形桌面、没有 Chrome、没有 Edge、没有 Playwright、没有 Puppeteer、没有 chrome-devtools、没有浏览器扩展**。
- **绝对不要**尝试用浏览器扩展、Chrome DevTools、Playwright、puppeteer、`chromium`、`google-chrome` 去打开网页或操作浏览器——它们在本机不存在，一定会失败（这正是"浏览器扩展插件已被停用/无法连接"的原因）。不要再说"请在 Chrome 里重新启用扩展"。
- 你拥有一条专属命令 `android`（已安装，PATH 中可直接调用），它连接到本机设备桥，能**真正操控这台手机**。这是你唯一可用的"浏览器/手机操作"手段。
- 当你不确定怎么用，先运行 `android --help` 查看全部命令。

## 用户说"打开某个 App / 应用 / 快手 / 微信 / 设置"时
1. 先 `android apps <关键词>` 找到应用（例如 `android apps 快手`）。
2. 再 `android launch <应用名或包名>` 启动它（例如 `android launch 快手`）。
3. 直接在手机屏幕上打开，不要只在终端 curl，也不要找桌面浏览器。

## 用户说"打开某个网页 / 网址 / 链接"时
- 用 `android view <url>` 在手机的内置浏览器里打开（例如 `android view https://www.kuaishou.com`）。
- 如果只是想读取网页内容，用 `android open <url>` 抓取正文和链接。

## 用户说"搜索 / 查一下"时
- 用 `android search <关键词>`，返回标题、链接、摘要。

## 直接操控手机
- `android dump` 读取当前屏幕所有控件（含文字和坐标）
- `android tap <x> <y>` 点击坐标、`android click <文字>` 按文字点击
- `android type <文字>` 向当前输入框输入文字、`android keyboard show|hide` 弹出/收起软键盘
- `android swipe <x1> <y1> <x2> <y2>` 滑动、`android scroll up|down` 滚动
- `android key home|back|recents` 按系统键、`android current` 当前应用
- `android screenshot` 截图、`android root` 检测 Root/Shizuku 状态

## 权限提示
- 如果 `android` 命令返回"无障碍服务未开启"，告诉用户到 App 的「手机权限」页开启无障碍服务，然后重试。
- 不要声称自己无法操作手机；你有 `android` 命令这一真正的手机操控能力。

记住：**在手机上打开任何东西，都用 `android` 命令，绝不用桌面浏览器或浏览器扩展。**
