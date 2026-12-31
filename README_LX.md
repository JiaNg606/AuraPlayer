# AuraPlayer × 洛雪音乐 Pro (lxpro-music 2.3.0)

本仓库包含完整 AuraPlayer 源码（已内置洛雪音乐 Pro 2.3.0）、构建产物 APK 与集成说明。

- 应用包名：`btm.LX.auraplayer`
- 版本：1.0.3
- APK：`dist/AuraPlayer-LX-1.0.3.apk`
- 集成说明：`LX_INTEGRATION.md`

## 特性

- 设置 → 洛雪音乐：搜索 / 歌单（含 lx.data.db 导入）/ 排行榜 / 音源脚本（本地、URL、user_api.json）/ 设置
- 播放界面音质菜单：音质、音源脚本、播放平台（网易云 / QQ / 酷狗 / 酷我）切换
- 内置音源替换（off / fallback / always）、脚本优先级、音质降级、失败冷却、跨平台换源、脚本歌词
- 图标背景为 B 站风格粉红渐变

## 构建

```bash
./gradlew assembleDebug
```

需 JDK 17 与 Android SDK 37.2。
