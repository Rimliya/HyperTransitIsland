# HyperTransitIsland 独立增强版

## 范围与交接

目标是逐步实现本地智能地铁到站提醒。基线为 Amadeusssssss/HyperTransitIsland v0.1.3，开发起点为 61625b3。保留现有包名、LSPosed 作用域、高德导航、公交、步行、骑行、HMC 共存和 Miuix 风格。分支开发并通过 PR 合并，禁止直接修改 main。避免无关重构，不引入服务器、云数据库或 AI 服务。不要提交定位轨迹、原始导航日志、签名密钥或本机配置。

- M0 维护构建、测试和调用链说明。
- M1 仅依赖高德实时导航。换乘和最终下车分别选择阈值、方式及持续模式，默认关闭。
- M2 手动开启 SamplingService，分别绑定活动订阅请求 LTE、NR 并记录加速度。联通主采、移动辅采。电话权限可选，未授权时仅尝试默认数据卡。schema 2 区分 SIM 请求来源与实际小区运营商，保留 schema 1 读取能力。SamplingBridge 只传递高德参考事件。手动标注与高德上报分离，高德退出不停止采集。数据存于 noBackupFilesDir，禁止提交真实样本。SamplingCard 仅按人工标注进度显示待标记站。SamplingNotification 的超级岛、锁屏和普通通知共用同一前台通知及带会话和版本的操作。通知正文直达独立采集页。
- M3 仅随手动采集对照。ShadowRecorder 在写入线程加载历史，StationLibrary 仅使用已结束的历史行程，MetroShadow 仅消费当前方向、小区和加速度。本趟点击、高德和推算标签均不得参与本趟识别。StationComparison 负责事后比较，schema 3 兼容历史导入。不得将本地估计接入 M1 提醒或自动推进人工标站。
- M3.1 历史和实时共用 12 秒小区连续性上限，样本新鲜度、时间戳去重独立检查。localStart.version 为 2。terminalHandover 仅用于倒数第二站已确认后的实验性终点估计，依赖完整小区匹配、双卡换区证据和运动变化。回放时单列此依据，严禁用终点前缀或当前高德状态替代。
- M4 以后再做通勤学习和自动启动。不要在 M1 采集相关数据。

## 运行链路

1. Main.java 分派高德和 SystemUI。AmapHost 捕获高德主进程 Application，读 LSPosed RemotePreferences，接收设置变更。MainActivity 保存设置并用共享发送方身份的广播同步。SysuiHost 负责系统侧协作。
2. AmapOppoBridge 使高德提供可穿戴通道数据。AmapTransitShare 在 worker 串行处理 103 导航开关及行程卡、113 的 24 方案和 25 实时进度、101 步行导航。方案浏览也会发 24，不能单独触发提醒。
3. update 与 ride 按胶囊索引匹配当前段。AmapTransitMilestones.resolveRemain 综合文案、实时站数、站名和卡片计数。observe 与 rideStatus 区分候车、乘车和到站。AmapTransitEntity.build 标记当前段及后续公共交通换乘。
4. MetroReminder 消费归一化实体，按乘车段去重。MetroOutput 在高德进程独立发布提醒通知，停止操作保留去重记录。换线、改下车站、退出、取消和结束需检查清理。演示、模拟、原始回放、模拟定位和定时刷新不得驱动真实输出。
5. 原超级岛通过 tell → send → show → AmapTransitIsland.update → AmapTransitCard → AmapTransitFocus.modelOf → post 中的 NotificationManager.notify 发布。提醒不可依赖卡片重绘或取代原通知。

## 验证

云端 Bash 先执行 `source /workspace/hypertransit-env.sh`。JDK 21、Android SDK 37.2、Build Tools 36.0.0。在仓库根运行 `./gradlew testDebugUnitTest assembleDebug assembleRelease --max-workers=4`，核对 app/build/test-results/testDebugUnitTest 和 APK 签名。Actions 的 HyperTransitIsland-debug-apk 用于测试。未配置发布密钥时 Release 也使用调试签名。

分别报告编译、自动化、真机结果。M3 使用 MetroShadowTest 和本地离线回放验证。留出行程做对照，使用相同行程建库和回放的结果不能作为准确率。MetroReminderTest 使用构造数据。真机需验证双向直达、换乘、锁屏、停止、重规划、取消和模拟静默。采集需另测双卡匹配更新、单卡失败时另一路继续、模块的锁屏标记、撤销、与高德双岛共存以及导航结束后继续标记。检查高德通知权限、地铁下车提醒频道、闹钟音量、振动和省电限制。M1 依赖高德导航进程及数据连续性，进程重启后不保留内存去重状态。
