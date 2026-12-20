#!/opt/node/bin/node
// Kimi web 本机设备桥 CLI；token 只存在于 App 私有的 proot 共享目录
const fs = require('fs');
const http = require('http');

const port = fs.readFileSync('/kimi-share/android-bridge.port', 'utf8').trim();
const token = fs.readFileSync('/kimi-share/android-bridge.token', 'utf8').trim();

function request(method, route, body) {
  return new Promise((resolve, reject) => {
    const data = body == null ? null : Buffer.from(body, 'utf8');
    const headers = { 'X-Kimi-Android-Token': token };
    if (data) headers['Content-Length'] = data.length;
    const req = http.request({ host: '127.0.0.1', port, path: route, method, headers }, res => {
      const chunks = [];
      res.on('data', c => chunks.push(c));
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8');
        if (res.statusCode < 200 || res.statusCode >= 300) return reject(new Error(text));
        const type = String(res.headers['content-type'] || '');
        if (type.includes('application/json')) {
          try { resolve(JSON.parse(text)); } catch (_) { resolve(text); }
        } else resolve(text);
      });
    });
    req.on('error', reject);
    if (data) req.write(data);
    req.end();
  });
}

function usage() {
  console.log(`android info                 设备信息
android permissions          权限状态
android storage [目录]        列出共享存储，默认 /sdcard
android read <文件>           读取文本文件（最大 1MiB）
android write <文件> <内容>   写入共享存储
android record [秒数]         录音 1-60 秒，保存至 /sdcard/KimiCode

内置浏览器（AI Agent 搜索与看网页）：
android search <关键词>       用内置浏览器搜索引擎搜索，返回标题/链接/摘要
android open <url>            打开网页并提取正文与可点击链接（别名 browse / fetch）
android view <url>            在手机屏幕上用内置浏览器打开该网页

直接操控手机（需先在「手机权限」页开启无障碍服务）：
android control               查看操控/Root 能力状态
android tap <x> <y>           点击屏幕坐标（像素）
android swipe <x1> <y1> <x2> <y2> [毫秒]   滑动
android click <文字>          点击屏幕上包含该文字的控件
android type <文字>           向当前输入框输入文字
android keyboard <show|hide>  弹出/收起软键盘
android scroll <up|down|left|right>        滚动页面
android dump                  读取当前屏幕所有控件（文字/位置/可点击）
android current               当前前台应用
android key <home|back|recents|notifications|quicksettings|power|lock>  全局按键
android launch <应用名|包名>   启动应用
android apps [关键词]         列出已安装应用
android screenshot [路径]     截图（Android 14+，默认存 /sdcard/KimiCode）
android root                  检测 Root/su/Shizuku 真实状态`);
}

function normalizeUrl(input) {
  let u = String(input || '').trim();
  if (!u) return '';
  if (/^https?:\/\//i.test(u)) return u;
  if (u.startsWith('//')) return 'https:' + u;
  if (!/\s/.test(u) && /^[A-Za-z0-9.-]+\.[A-Za-z]{2,}/.test(u)) return 'https://' + u;
  return u;
}

async function runSearch(query) {
  const r = await request('GET', '/browser/search?q=' + encodeURIComponent(query));
  console.log('搜索: ' + (r.query || query) + '（' + (r.engine || 'bing') + '）');
  const list = r.results || [];
  if (!list.length) {
    if (r.pageText) console.log('\n未解析到结构化结果，页面正文：\n' + r.pageText);
    else console.log('没有找到结果。');
    return;
  }
  list.forEach((x, i) => {
    console.log(`\n${i + 1}. ${x.title || ''}\n   ${x.url || ''}`);
    if (x.snippet) console.log('   ' + x.snippet);
  });
}

async function runFetch(url) {
  const r = await request('GET', '/browser/fetch?url=' + encodeURIComponent(url));
  if (!r.ok) console.log('加载失败：' + (r.error || ('HTTP ' + r.status)));
  console.log('标题: ' + (r.title || '(无)'));
  console.log('URL: ' + (r.url || url) + '  [HTTP ' + r.status + ']');
  console.log('\n' + (r.text || '(无正文)'));
  const links = r.links || [];
  if (links.length) {
    console.log('\n可点击链接（用 android open <url> 继续查看）：');
    links.slice(0, 40).forEach((l, i) => console.log(`[${i + 1}] ${l.text} - ${l.url}`));
  }
}

async function main() {
  const [cmd, ...args] = process.argv.slice(2);
  if (!cmd || cmd === 'help' || cmd === '--help') return usage();
  let result;
  if (cmd === 'info') result = await request('GET', '/device/info');
  else if (cmd === 'permissions') result = await request('GET', '/permissions');
  else if (cmd === 'storage') result = await request('GET', '/storage/list?path=' + encodeURIComponent(args[0] || '/sdcard'));
  else if (cmd === 'read') {
    if (!args[0]) throw new Error('用法: android read <文件>');
    result = await request('GET', '/storage/read?path=' + encodeURIComponent(args[0]));
  } else if (cmd === 'write') {
    if (!args[0] || args.length < 2) throw new Error('用法: android write <文件> <内容>');
    result = await request('POST', '/storage/write?path=' + encodeURIComponent(args[0]), args.slice(1).join(' '));
  } else if (cmd === 'record') result = await request('GET', '/audio/record?seconds=' + encodeURIComponent(args[0] || '5'));
  else if (cmd === 'search') {
    if (!args.length) throw new Error('用法: android search <关键词>');
    return runSearch(args.join(' '));
  } else if (cmd === 'open' || cmd === 'browse' || cmd === 'fetch') {
    if (!args.length) throw new Error('用法: android open <url>');
    const url = normalizeUrl(args.join(' '));
    if (!/^https?:\/\//i.test(url)) return runSearch(args.join(' '));
    return runFetch(url);
  } else if (cmd === 'view') {
    if (!args.length) throw new Error('用法: android view <url>');
    const url = normalizeUrl(args.join(' '));
    if (!/^https?:\/\//i.test(url)) throw new Error('请提供 http/https 链接');
    result = await request('GET', '/browser/open?url=' + encodeURIComponent(url));
    console.log('已在内置浏览器中打开：' + (result.opened || url));
    return;
  } else if (cmd === 'control') {
    result = await request('GET', '/control/status');
  } else if (cmd === 'tap') {
    if (args.length < 2) throw new Error('用法: android tap <x> <y>');
    result = await request('GET', `/control/tap?x=${encodeURIComponent(args[0])}&y=${encodeURIComponent(args[1])}`);
  } else if (cmd === 'swipe') {
    if (args.length < 4) throw new Error('用法: android swipe <x1> <y1> <x2> <y2> [毫秒]');
    const q = `/control/swipe?x1=${encodeURIComponent(args[0])}&y1=${encodeURIComponent(args[1])}` +
      `&x2=${encodeURIComponent(args[2])}&y2=${encodeURIComponent(args[3])}` +
      (args[4] ? `&duration=${encodeURIComponent(args[4])}` : '');
    result = await request('GET', q);
  } else if (cmd === 'click') {
    if (!args.length) throw new Error('用法: android click <文字>');
    result = await request('GET', '/control/click_text?text=' + encodeURIComponent(args.join(' ')));
  } else if (cmd === 'type' || cmd === 'input') {
    if (!args.length) throw new Error('用法: android type <文字>');
    result = await request('GET', '/control/input?text=' + encodeURIComponent(args.join(' ')));
  } else if (cmd === 'keyboard') {
    result = await request('GET', '/control/keyboard?action=' + encodeURIComponent(args[0] || 'show'));
  } else if (cmd === 'scroll') {
    result = await request('GET', '/control/scroll?direction=' + encodeURIComponent(args[0] || 'down'));
  } else if (cmd === 'dump') {
    result = await request('GET', '/control/dump');
    if (result.ok) {
      console.log('当前应用: ' + (result.package || '?') + '  控件数: ' + result.count);
      (result.nodes || []).forEach((n, i) => {
        const label = n.text || n.desc || '';
        const flags = (n.clickable ? ' [可点]' : '') + (n.editable ? ' [可输入]' : '') + (n.scrollable ? ' [可滚]' : '');
        console.log(`${i} ${n.class}${flags} ${label} @${n.bounds}`);
      });
      return;
    }
  } else if (cmd === 'current') {
    result = await request('GET', '/control/current');
  } else if (cmd === 'key') {
    if (!args.length) throw new Error('用法: android key <home|back|recents|...>');
    result = await request('GET', '/control/key?action=' + encodeURIComponent(args[0]));
  } else if (cmd === 'launch') {
    if (!args.length) throw new Error('用法: android launch <应用名|包名>');
    result = await request('GET', '/control/launch?app=' + encodeURIComponent(args.join(' ')));
  } else if (cmd === 'apps') {
    result = await request('GET', '/control/apps?keyword=' + encodeURIComponent(args.join(' ') || ''));
    if (result.ok) {
      console.log('应用数: ' + result.count);
      (result.apps || []).forEach((a, i) => console.log(`${i + 1}. ${a.label}  (${a.package})`));
      return;
    }
  } else if (cmd === 'screenshot') {
    result = await request('GET', '/control/screenshot' + (args[0] ? '?path=' + encodeURIComponent(args.join(' ')) : ''));
  } else if (cmd === 'root') {
    result = await request('GET', '/device/root');
    console.log('su 文件: ' + (result.suFileFound ? '有' : '无') +
      ' | su 可用: ' + (result.suUsable ? '是（已 root）' : '否') +
      ' | Shizuku: ' + (result.shizukuInstalled ? '已安装' : '未安装'));
    console.log(result.note);
    return;
  } else throw new Error('未知命令: ' + cmd);
  if (typeof result === 'string') process.stdout.write(result);
  else console.log(JSON.stringify(result, null, 2));
}

main().catch(e => { console.error(e.message || String(e)); process.exit(1); });
