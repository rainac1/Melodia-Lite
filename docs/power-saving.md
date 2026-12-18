# Android 功耗优化说明

本仓库是 Melodia 的 **Android 专属功耗优化分支**。项目目标并非与上游保持功能对等，而是在 Android 端尽可能减少后台唤醒、常驻渲染与无效网络请求；同时保持共享层与核心目录结构贴近上游，使后续 `git merge upstream/main` 的维护成本可控。

当前上游基线：`v2.7.0-beta.1`（`997b3764`，2026-12-19）。

---

## 取舍原则

1. **只删主动实现，保留被动模型**：共享层的数据模型、设置项声明与插件结构尽量与上游保持一致，Android 端不加载、不渲染对应特性，避免无谓的跨层分叉。
2. **明确移除的功能**：桌面端模块与桌面测试（含 Windows/Linux/macOS 打包）、歌词运行时与全部歌词 UI（含悬浮歌词）、Karaoke 逐字/振假名动画、播放器动态背景逐帧渲染、播放页动态封面视频与 MV 视频背景（含视频磁盘缓存与同步策略）、原生插件实现。
3. **随上游保留的功能**：五段参数均衡器（按需开启，默认关闭并保持直通与硬件卸载）、云盘歌曲详情与原文件下载及手动匹配修复、搜索系统多子 Store 重构与本地搜索优化、关闭相似漫游后队列清理、私信艺人分享卡片修复、酷狗首页音乐页与酷狗个人主页、酷狗歌单/专辑/排行榜下载、歌曲列表右滑加入播放队列、歌曲行 VIP 徽标显示开关、歌手页全部歌曲展示、播客队列默认正序、多歌手选择面板头像显示、播放页底部栏/宽屏适配、平板防点击穿透、全链路中英双语国际化、播放控制与每日推荐桌面小组件（按需刷新）、平板双卡片延伸至手势条开关、酷狗多平台账号与混排歌单、DLNA 投屏（按需发现/投放）、多账户切换、私信/消息页、一起听、私人 FM、局域网联动（默认关闭）、按需下载 ffmpeg 解码组件、音质流参数详情与列表最高音质本地缓存、外链与剪贴板识别、通知栏与播放页按钮自定义、界面精简开关、预见式返回、本地下载识别、Store 缓存架构、播客进度记忆与对称快进退、按需渲染的单曲与合集分享卡片（含二维码与多平台深链）等。这些能力默认不产生额外常驻后台开销，或仅在用户主动开启/进入对应页面/放置组件时工作。

---

## 功能范围对照

| 能力 | 状态 | 说明 |
| --- | --- | --- |
| 桌面端（`desktopApp`）、桌面源集/测试、Windows/Linux/macOS 打包（`packaging`）与官网 | 已移除 | 仅保留 Android 端（`:app`、`:shared`、`:baselineprofile`） |
| 歌词运行时、全屏/迷你/悬浮/外部歌词、歌词设置、歌词桌面小组件、播放器歌词分享入口 | 已移除 | `LyricsResolver`、`LyricSpringEngine`、`LyricWidget` 与 `PlayerViewModel` 歌词状态已移除 |
| 播放控制与每日推荐桌面小组件（`PlaybackWidget` / `DailyWidget`） | 保留（按需） | 未放置组件时不订阅刷新；日推 24h 定时任务（`DailyWidgetRefreshWorker`）仅在用户实际放置日推小组件后才调度，移除全部实例后自动取消 |
| Karaoke 逐字/振假名动画、播放器动态背景 / Mesh 动画 | 已移除 | 播放器统一使用静态渐变背景 |
| 播放页动态封面视频、MV 视频背景与视频磁盘缓存 | 已移除 | Android 端移除 `DynamicCoverBackground`、`VideoCacheManager`、`MvSyncPolicy` 与对应设置项，不引入第二路视频解码与视频网络拉取；`shared` 层仅保留被动设置项与 API 声明 |
| 原生插件实现（`plugin-api`） | 已移除 | 保留 `NativePluginHost` 接口定义，Android 端注入为 `null` |
| 共享歌词模型、`FloatingLyric*` 设置项、插件歌词与桌面布局枚举 | 保留（被动） | 仅保留类型定义与配置解析，不主动加载或渲染 |
| 分享卡片（`TrackShareCardSheet` / `CollectionShareSheet` / `ShareCard`） | 保留（按需） | 供曲目详情、歌单、专辑、歌手、搜索、本地音乐及私信分享使用，仅按需渲染 |
| 插件 `backdrops` 状态 | 保留（被动） | 仅解析插件声明，Android 端不绘制动态背景 |

---

## 功耗参数与后台策略

| 项目 | 当前取值 | 说明 |
| --- | --- | --- |
| 播放进度轮询（`PlaybackProgressTracker`） | 仅播放时运行；前台 `1s`，后台 `30s` | 暂停时完全退出轮询循环，避免每秒唤醒 |
| 播放状态落盘（`PlayerManager`） | 前台 `30s`，后台 `60s` | 暂停、Seek 与退出时仍会立即保存 |
| ExoPlayer 缓冲（`buildMelodiaLoadControl`） | 在线 `30s–120s` / `32MB`；本地续载下限对齐上限 | 起播 `2.5s` / 重缓冲 `5s`，降低后台播放时反复拉起射频与解码器的频率，同时避免本地硬件卸载周期性欠载卡顿 |
| 播放数据源 HTTP 超时（`MelodiaPlaybackService`） | 连接 `15s`，读取 `30s` | 放宽超时以减少弱网下频繁重连导致的射频唤醒 |
| AudioTrack 缓冲（`MelodiaRenderersFactory`） | PCM `1s`，直通 / 硬件卸载 `2s` | 拉长音频输出层缓冲，降低输出线程唤醒频次（保留输出层音量平衡与 FFmpeg 扩展解码器） |
| 硬件音频解码 / Audio Offload | 默认开启 | 交给 DSP 硬件解码；设备不支持、或开启交叉淡化 / 音量平衡 / 五段均衡器 / USB 独占输出时自动回退或互斥 |
| 插件进度事件（`PluginEventDispatcher`） | `5s` | 降低插件进度广播频率 |
| 播客进度采样（`PodcastProgressTracker`） | `5s` | 降低播客进度记录与持久化频率 |
| 外部打断恢复兜底轮询（`ExternalInterruptionResumeController`） | `3s` | 主要依赖系统 `AudioPlaybackCallback`，定时轮询仅作兜底 |
| 应用更新检查（`MelodiaApplication`） | 前台可见后延迟 `3s` 检查 | 等待 `AppVisibility.foreground == true`，避免后台被媒体键或蓝牙拉起时触发网络唤醒 |
| 私信未读轮询（`PrivateUnreadMonitor`） | 仅前台每 `60s` 轮询 | 随 `MelodiaApp` 生命周期 `ON_START` / `ON_STOP` 启停，退至后台即停止 |
| 日推桌面小组件刷新（`DailyWidgetRefreshWorker`） | 仅放置组件后每 `24h` 刷新 | `WidgetAvailabilityController` / `DailyWidgetReceiver` / `DailyWidgetRefreshWorker` 三重校验 `isWidgetPlaced`，未放置日推小组件时绝不调度或执行后台任务 |
| 内存回收（`MelodiaApplication.onTrimMemory`） | 退至后台或低内存时清理 | 清理 Coil 内存缓存并裁剪空闲 LX 插件沙箱 |
| 蓝牙常驻广播 | 已移除 | 移除原版 `BluetoothReceiver` 常驻 ACL 广播接收器 |

### 后台可见性收敛（`AppVisibility.foreground == false`）

当应用退到后台时，以下可能唤醒网络、解码器或 CPU 的任务会被跳过：

- 下一首封面预载（`PlayerManager.onPlaybackStateChanged` 中的 `coverPreloader.preload`）
- 下一首播放链接预取（`maybePrefetchNextTrackUrl`）
- 相似漫游续播与私人 FM 预取调度（`roaming.onProgressTick` / `personalFm.onProgressTick`）
- 自动交叉淡化预调度（`maybeScheduleAutoCrossfade`）
- 响度分析与预测量（`maybeMeasureCurrentLoudness` / `maybePremeasureNextLoudness`）
- 边听边存进度检查（`maybeCheckStreamCacheProgress`）

后台自然切歌由 ExoPlayer 的 `Player.STATE_ENDED` 回调直接兜底，不依赖进度轮询驱动。

---

## 构建与功耗验证

### 编译与单元测试

版本号不设默认值，缺失 `releaseVersionName` 或 `releaseVersionCode` 时 Gradle 会在配置阶段直接失败；`releaseVersionCode` 必须为正整数：

```bash
./gradlew :app:compileDebugKotlin \
  -PreleaseVersionName=2.3.0-powersaving.1 -PreleaseVersionCode=2030001

./gradlew :app:testDebugUnitTest \
  -PreleaseVersionName=2.3.0-powersaving.1 -PreleaseVersionCode=2030001

./gradlew :app:assembleDebug \
  -PreleaseVersionName=2.3.0-powersaving.1 -PreleaseVersionCode=2030001
```

### 真机功耗抽查

安装后可通过以下命令观察后台唤醒与锁屏表现：

```bash
adb shell dumpsys batterystats --charged com.lin0721.linmusic
adb shell dumpsys power | grep -iE "wake|suspend"
adb shell dumpsys alarm | grep com.lin0721
```

建议重点核查：

- 暂停状态下无进度轮询造成的周期性唤醒
- 后台持续播放时 CPU 唤醒控制在约 2 次/分钟以内
- 后台播放期间无预取、封面预载、响度分析或边听边存触发的额外网络请求
- 播放页处于静态渲染状态，无逐帧重绘开销

---

## 跟进上游维护指南

拉取并合入上游更新：

```bash
git fetch upstream
git merge upstream/main
```

### 冲突处理约定

- **桌面端 / 歌词 / 原生插件实现**：保持删除；仅在共享层保留不影响运行时与编译的被动类型及接口。
- **播放器 / 设置等双方均修改的文件**：优先采用上游实现，再对照上表重新套用本分支的功耗参数与后台 gating 逻辑。
- **新增后台任务核查**：合入后先完整运行编译与单元测试；若上游新增了后台轮询、预加载或常驻监听器，先评估其唤醒开销与前台 gating 必要性，再决定是否保留。
