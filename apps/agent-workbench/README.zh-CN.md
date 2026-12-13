# Agent 工作台（PICO Spatial SDK 原生应用）

[English](README.md) · 简体中文

面向 Pico Space Pro（PICO OS 6）的原生 AI Agent 工作台应用，基于 PICO Spatial SDK（Kotlin + Jetpack Compose）。

## 架构与扩展设计

首版默认以 **Shared Space 的 `Planar`（平面空间窗口）** 起步，便于与其他系统窗口并排协作并保证文字、日志与审批信息清晰可读。

- **多容器混排与多主题有状态空间（Planar + 多串流窗 + 3D Volume + Stage）**：[Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt)、[StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt)、[AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt) 与 [AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt) 同时注册了可自由拖动缩放的多实例 Planar 串流画面窗（含鼠标/拖拽/键盘联动）、独立可缩放 3D Volumetric 体积窗，以及多主题（`Twilight Studio` / `Cyber Ops` / `Warm Atelier` / `MR Room`）动态应用状态 `Stage`（含应用健康度灯柱、USDZ 模型与顶部全景状态牌）。
- **统一多模态键鼠与手势输入**：[InputBridgeContract.kt](app/src/main/java/com/spatialworkbench/agentworkbench/input/InputBridgeContract.kt) 与 [HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt) 同步支持原生 `TextField`（唤起系统虚拟键盘并兼容物理键盘快捷键）、虚拟辅助控制键条（`Ctrl`、`Ctrl+C`、`Tab`、`Esc`、`Enter`），以及内置的 **Remote Surface 回环交互画布**，可将手势捏合/拖拽、鼠标点击与滚轮、键盘文本统一归一化为标准事件协议，便于后续直接经 WebSocket / WebRTC 转发给本机 PC 或 Agent 沙箱画面。
- **中英双语国际化（`zh-CN` / `en-US`）**：通过标准 Android 多语言资源（`res/values/strings.xml`、`res/values-zh/strings.xml`、`res/values-zh-rCN/strings.xml`）与共享本地化契约 [WorkbenchStrings.kt](app/src/main/java/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt)，默认在中文系统下使用简体中文，其他语言下使用英文。在主工作台点击 **中文** 或 **EN**，即可同步切换主窗、串流窗、3D 体积窗与沉浸舞台的界面标签和状态牌，无需重启。选择在当前进程内生效。启动器名称跟随 Android 设置，提示词、终端输出和输入协议事件保持原文。

## 运行与构建环境

- JDK 21（`JAVA_HOME`）
- Android SDK Platform 35 与 Build Tools（`ANDROID_HOME`）
- `pico-cli` 及 PICO Spatial SDK 6.3（`PICO_HOME`）

## 所需权限

首版仅使用标准空间应用启动能力，不申请额外敏感 Android 权限。

## 本地测试与打包

在 `apps/agent-workbench/` 目录运行：

```sh
./gradlew testDebugUnitTest assembleDebug
```

Windows 下使用：

```sh
.\gradlew.bat testDebugUnitTest assembleDebug
```

调试包产物路径：`app/build/outputs/apk/debug/app-debug.apk`。

在已连接的 Pico Space Pro 真机或 PICO 模拟器上安装启动：

```sh
pico-cli device list --format json
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device <DEVICE_ID>
pico-cli app launch com.spatialworkbench.agentworkbench --device <DEVICE_ID>
```

## 验证口径

- 宿主机 JVM 单测（`WorkspaceReducerTest`、`InputBridgeContractTest`、`SpatialSceneContractTest` 与 `WorkbenchStringsTest`）与 `assembleDebug` 验证容器共存不变量、归一化键鼠/手势输入路由、通用 3D 空间布局与状态同步、中英双语本地化及 PICO Spatial SDK 6.3.4 编译打包。
- 真机双目显示舒适度、眼手交互体感、虚拟键盘体验、Spatial Mesh 与 MR 透视效果须在 Pico Space Pro 真机上单独复核，模拟器结果单列。
