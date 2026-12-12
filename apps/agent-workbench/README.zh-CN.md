# Agent 工作台（PICO Spatial SDK 原生应用）

[English](README.md) · 简体中文

面向 Pico Space Pro（PICO OS 6）的原生 AI Agent 工作台应用，基于 PICO Spatial SDK（Kotlin + Jetpack Compose）。

## 架构与扩展设计

首版默认以 **Shared Space 的 `Planar`（平面空间窗口）** 起步，便于与其他系统窗口并排协作并保证文字、日志与审批信息清晰可读。容器状态机定义在 [WorkspaceSpaceContract.kt](app/src/main/java/com/spatialworkbench/agentworkbench/workspace/WorkspaceSpaceContract.kt)，按 PICO OS 6 实测规则建模多窗口共存与单 `Stage` 沉浸切换，后续可直接在 [Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) 的 `SpatialAppScope` 中增量注册副 `Planar` 窗、`Volumetric` 3D 体积窗与 `Stage`（`Mixed` / `Progressive` / `Full`），无需推翻重写。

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

- 宿主机 JVM 单测（`WorkspaceReducerTest`）与 `assembleDebug` 验证核心状态契约与 PICO Spatial SDK 6.3.4 编译打包。
- 真机双目显示舒适度、眼手交互体感、Spatial Mesh 与 MR 透视效果须在 Pico Space Pro 真机上单独复核，模拟器结果单列。
