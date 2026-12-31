# 洛雪音乐 Pro（lxpro-music 2.3.0）集成说明

本仓库是 AuraPlayer 的深度改造版：将洛雪音乐 Pro 插件（lxpro-music 2.3.0）的完整能力直接内置到 Android 应用中，不再依赖外部 Node 桥接服务或声明式插件。

## 实现方式

- `app/src/main/assets/lxpro/sandbox.js`：原插件 `sandbox.cjs` 的 Android WebView 适配版，保留 LX Music 脚本运行环境（`lx.request` / `lx.on` / `lx.send` / `lx.utils`），并通过 Proxy 为每个脚本提供隔离运行时。
- `app/src/main/assets/lxpro/catalog-wrapped.js`：原插件曲库适配（网易云 / QQ / 酷狗 / 酷我搜索、榜单、歌单曲目、歌词）。
- `app/src/main/assets/lxpro/procore-wrapped.js`：纯函数核心（跨平台合并去重、匹配打分、音质阶梯、LX 数据解码）。
- `app/src/main/assets/lxpro/engine.js`：WebView 内的统一入口 `window.LxPro`，通过 `AndroidLx` 桥接与原生交互。
- `app/src/main/java/btm/m/auraplayer/lxpro/`：原生引擎
  - `LxWebRuntime.kt`：无界面 WebView 管理器 + `LxNativeHttp`（OkHttp 原生 HTTP 出口，绕开 CORS，限制协议/内网地址/响应大小）。
  - `LxProEngine.kt`：脚本管理、歌单、排行/搜索、播放解析（脚本优先级、音质降级、失败冷却、跨平台匹配换源、音频缓存）、LX `user_api.json` 导入（含 `gz_` 解压）、`lx.data.db` 歌单导入、内置源替换。
  - `LxModels.kt`：曲目/脚本/歌单元数据与映射。
- `app/src/main/java/btm/m/auraplayer/ui/LxProPage.kt`：设置 → 洛雪音乐 页面（搜索 / 歌单 / 排行榜 / 音源 / 设置五个标签），复用 Aura 的 Miuix / Mochi 组件与主题。
- `AuraViewModel.kt`：LX 曲目队列播放、下一首播放、音质/音源/平台覆盖、歌词接入。
- `playback/PlaybackService.kt`：`aura://lxpro/...` 解析分支；网易云 / QQ / 酷狗内置源替换（off / fallback / always）。
- `ui/player/PlayerHost.kt`、`PlayerActionsSheet.kt`：播放界面音质菜单内新增音质、音源脚本、播放平台切换。
- `app/build.gradle.kts`：`applicationId` 改为 `btm.LX.auraplayer`（namespace 保持 `btm.m.auraplayer` 以兼容源码包结构）。
- 启动图标：背景改为 B 站风格粉红渐变（`#FF9FBE → #FB7299`，深色 `#F25C8C → #C93A6A`）。

## 功能覆盖（对应原插件）

| 原插件功能 | 集成后入口 |
| --- | --- |
| 四平台搜索、合并去重、分页、单平台筛选 | 设置 → 洛雪音乐 → 搜索 |
| 播放 / 下一首播放 / 加入歌单 | 搜索与排行榜卡片按钮 |
| 本地歌单 CRUD、改名、排序、删除 | 洛雪音乐 → 歌单 |
| 导入 LX Music `lx.data.db` | 歌单顶部「导入 lx.data.db」 |
| 四平台排行榜 → 榜单曲目 → 播放全部 | 洛雪音乐 → 排行榜 |
| 导入本地 js/json 脚本、URL 导入、`user_api.json`（含 `gz_` 解压） | 洛雪音乐 → 音源 |
| 启用/停用、排序、设为默认、检查更新、删除、展示声明平台与音质 | 音源标签脚本卡片 |
| 总开关、自动降级、最大尝试数、试听秒数、跨平台换源、严格匹配、通知、平台优先级 | 洛雪音乐 → 设置 |
| 内置音源替换（off / fallback / always；wy / tx / kg；替换音质与超时） | 洛雪音乐 → 设置 → 内置音源替换 |
| 歌词脚本 + 曲库歌词兜底 | 播放时自动加载 |
| 音质 / 音源脚本 / 平台切换 | 播放界面音质菜单、播放页面操作面板 |

## 构建

```bash
./gradlew assembleDebug
```

需 Android SDK 37.2、JDK 17。APK 输出：`app/build/outputs/apk/debug/app-debug.apk`（applicationId：`btm.LX.auraplayer`）。

## 使用提示

1. 安装 APK 后，进入「设置 → 洛雪音乐 → 音源」，导入可用的 LX Music 音源脚本（本地 `.js` 或订阅 URL）。
2. 在「搜索」「排行榜」中播放歌曲，播放界面底部的音质标签点开后即可切换 音质 / 音源脚本 / 播放平台。
3. 内置源替换按需在「洛雪音乐 → 设置 → 内置音源替换」开启。

## 说明与限制

- 脚本在应用内无界面 WebView 中执行，网络请求由原生 OkHttp 发出；脚本本身及其依赖的第三方接口可用性由脚本作者与对应平台决定。
- WebView 运行时与真机流程（搜索、导入脚本、播放解析、歌词、菜单切换）尚未在本构建环境（无 Android 设备的 Linux 容器）上做真机运行验证；已完成 Kotlin 编译、打包、APK 签名/包名校验与 WebView JS 引擎的 Node 无头冒烟测试。
