<div align="center">

<img src="docs/preview/logo.svg" width="96px" alt="Hyper Transit Island Logo" />

# Hyper Transit Island

### HyperOS 公交 / 地铁导航超级岛 LSPosed 模块

[![Android](https://img.shields.io/badge/Android-15%2B-3DDC84?logo=android&logoColor=white)](https://www.android.com/)
[![LSPosed](https://img.shields.io/badge/libxposed-API%20102-246BFF)](https://github.com/libxposed)
[![License](https://img.shields.io/badge/License-AGPL--3.0-orange)](./LICENSE)
[![Version](https://img.shields.io/badge/Version-0.1.0-blue)](#)

</div>

---

## 简介

**Hyper Transit Island** 是一款面向 **小米 HyperOS** 的独立公交 / 地铁导航超级岛 LSPosed 模块，从 [HyperMusicCover](https://github.com/zyl6932/HyperMusicCover) 拆分并持续独立演进。当前已支持对接**高德地图**公交与地铁导航数据（架构上支持后续扩展其他导航源），将候车、乘车、换乘、出站与到站全流程以原生超级岛形态呈现于状态栏胶囊、展开卡片与通知中心。

> 非官方应用，与小米、高德地图均无关联。

---

## 界面与状态预览

<div align="center">
<table>
  <tr>
    <td align="center" width="50%"><img src="docs/preview/scenes/06_ride_bus.webp" width="380px" alt="乘车中 · 公交巡航"><br><sub>乘车中 · 公交巡航</sub></td>
    <td align="center" width="50%"><img src="docs/preview/scenes/02_wait_metro.webp" width="380px" alt="候车 · 地铁单线"><br><sub>候车 · 地铁单线</sub></td>
  </tr>
</table>
</div>

<details>
<summary>展开查看其余 10 个出行场景实机动效（出门步行 / 候车 / 换乘 / 出站 / 到达）</summary>

<div align="center">
<table>
  <tr>
    <td align="center" width="50%"><img src="docs/preview/scenes/01_walk_to_stop.webp" width="380px" alt="出门步行 · 步行至车站"><br><sub>01 · 出门步行 · 步行至车站</sub></td>
    <td align="center" width="50%"><img src="docs/preview/scenes/03_wait_bus.webp" width="380px" alt="候车 · 公交单线"><br><sub>03 · 候车 · 公交单线</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/preview/scenes/04_wait_suspended.webp" width="380px" alt="候车 · 线路停运告警"><br><sub>04 · 候车 · 线路停运告警</sub></td>
    <td align="center"><img src="docs/preview/scenes/05_wait_multi_bus.webp" width="380px" alt="候车 · 多备选公交同卡"><br><sub>05 · 候车 · 多备选公交同卡</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/preview/scenes/07_near_transfer.webp" width="380px" alt="即将换乘 · 提前引导"><br><sub>07 · 即将换乘 · 提前引导</sub></td>
    <td align="center"><img src="docs/preview/scenes/08_near_exit_metro.webp" width="380px" alt="即将下车 · 地铁出口与电梯提醒"><br><sub>08 · 即将下车 · 地铁出口与电梯提醒</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/preview/scenes/09_transfer_out.webp" width="380px" alt="站外换乘 · 步行导航入口"><br><sub>09 · 站外换乘 · 步行导航入口</sub></td>
    <td align="center"><img src="docs/preview/scenes/10_transfer_in.webp" width="380px" alt="站内换乘 · 通道距离推进"><br><sub>10 · 站内换乘 · 通道距离推进</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/preview/scenes/11_arrival_exit.webp" width="380px" alt="到站出站 · 出站口步行引导"><br><sub>11 · 到站出站 · 出站口步行引导</sub></td>
    <td align="center"><img src="docs/preview/scenes/12_final_dest.webp" width="380px" alt="到达终点 · 行程结束提醒"><br><sub>12 · 到达终点 · 行程结束提醒</sub></td>
  </tr>
</table>
</div>

</details>

---

## 核心特性

- **全流程 12 态超级岛覆盖**：
  - **出门步行**：静默展示前往车站的方向与距离，附带「步行导航」快捷入口。
  - **候车阶段**：支持单线路地铁/公交、停运告警，以及**多备选公交同卡展示**（主卡显示最快进站线路，底栏展示第二备选线路）。
  - **乘车推进**：到站/巡航胶囊自动切换（`下一站` ↔ `N站后`），多段比例进度条对已坐完路段自动降透明，到达换乘点显示下一段线路色靶心提示；即将换乘/下车时自动过滤「正常」等无意义出口状态。
  - **换乘与到站**：站内通道换乘实时距离推进（归零后锁定「即将到达」不回弹）、`<= 15m` 短距智能简化为「同站换乘 / 就近换乘」、站外步行引导、出站提示与到达终点提醒。
- **主动步行导航自动让位**：点击「步行导航」或开启导航源主动步行导航时，自动撤回自定义出行岛并将引导交还系统原生步行超级岛；步行结束或进站乘车后无缝恢复。
- **独立高频迭代 & 防冲突共存**：若设备上同时安装了 `HyperMusicCover`，建议在 HMC 设置中关闭内置公交功能，或开启本模块的防冲突接管以避免状态栏重复闪烁。

---

## 环境要求与安装

- **系统**：小米 HyperOS（支持焦点通知 / 超级岛），Android 15+（`minSdk = 35`）
- **框架**：支持 libxposed API 102 的 LSPosed（如 LSPosed / JingMatrix）
- **当前支持导航源**：高德地图（`com.autonavi.minimap`）

### 使用步骤

1. 安装 APK 并在 LSPosed 管理器中启用 **Hyper Transit Island**。
2. 确认作用域已勾选以下两项（默认声明）：
   - `com.autonavi.minimap`（高德地图：读取实时行程并绘制超级岛）
   - `com.android.systemui`（系统界面：焦点通知授权放行与乘车码出站识别）
3. 重启高德地图与系统界面（或在模块首页右上角点击重启相关应用）。
4. 打开模块首页即可查看连接状态、动态演示与 **12 个场景离线效果预览**。

### 地铁下车提醒（增强版）

开启超级岛后，在「地铁下车提醒」中分别配置换乘和最终下车。两类提醒默认关闭。点击设置行可循环切换选项。

- 每类提醒可提前 1 或 2 站。振动和响铃各自可选关闭、单次、5 秒、10 秒、30 秒或持续模式。两项都关闭时只显示提醒通知。
- 单次振动播放一组节奏，单次响铃最多 10 秒。持续模式可点击通知停止，离开乘车段或结束导航也会停止。手动停止后同一节点不再提醒。
- 铃声可选系统闹钟、来电或通知音，播放音量按系统闹钟音量缩放。振动强度需要设备支持振幅控制。
- 请允许高德地图后台运行并开启通知和锁屏显示。演示不会触发真实提醒。首次实测建议先用低音量，设置振动持续、响铃 5 秒，确认铃声停止后仍可手动停止振动。

#### 停止或延后提醒

- 按音量加减键、点击锁屏通知中的「停止提醒」、点击通知本身或展开超级岛点击「停止提醒」。停止振动与响铃后导航继续。音量键仍执行系统调音。
- 提前两站触发时，展开高德提醒通知并选「剩 1 站再提醒」。本次提醒立即停止，当前乘车段实际收到剩一站的进度时才会再提醒一次。普通停止不会安排第二次提醒。已到站、取消或改线后不补发。
- 安装后重启高德和系统界面。锁屏通知样式和按键回调取决于系统版本及权限。为兼容不同系统，提醒期间的系统音量变化也会停止提醒，包括拖动音量条。若系统未提供按键回调且音量已到边界，可按反方向或使用通知按钮。

---

## 本地构建（零后台模式）

本工程默认关闭 Gradle Daemon（`org.gradle.daemon=false`），配合 JDK 21 构建结束后不留后台进程：

```powershell
$env:JAVA_HOME = "D:\Software\jdk-21"
.\gradlew.bat testDebugUnitTest assembleRelease --no-daemon
```

---

## 免责声明与许可证

- 本模块仅供学习、研究与个人使用。模块会 Hook 高德地图与系统界面进程，使用风险由使用者自行承担。
- 本项目以 **GNU Affero General Public License v3.0（AGPL-3.0）** 开源发布，全文见 [LICENSE](./LICENSE)。

### 开源致谢

- [HyperMusicCover](https://github.com/zyl6932/HyperMusicCover) — 原始架构、出行数据解析与超级岛基础框架
- [miuix](https://github.com/compose-miuix-ui/miuix) — 设置界面使用的 Compose 组件与视觉规范
- [libxposed](https://github.com/libxposed) — 现代 Xposed API 102 与 RemotePreferences 支持
