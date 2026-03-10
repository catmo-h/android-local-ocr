# Android OCR Tool

一个以自用场景为主的 Android OCR 工具，支持拍照识别、相册识别和屏幕取词（MediaProjection）。

## 项目简介

本项目用于在手机端快速提取文字，核心目标是本地识别、减少外部依赖、提升日常复制文本效率。

## 核心功能

- 拍照 OCR：对拍照图片进行文字识别
- 相册 OCR：选择本地图片并识别文字
- 屏幕取词：通过 `MediaProjection` 截屏后框选区域识别
- OCR 结果页：展示结果、编辑、复制到剪贴板
- 快捷入口：支持从快捷磁贴触发屏幕取词流程

## 技术栈

- Kotlin
- Android Jetpack (Activity / Lifecycle / ViewModel)
- Jetpack Compose + ViewBinding（混合 UI）
- Google ML Kit Text Recognition（本地 OCR）
- Kotlin Coroutines

## 构建方法

### 环境要求

- Android Studio（建议最新稳定版）
- JDK 11
- Android SDK（`compileSdk = 36`）

### 本地构建

```bash
./gradlew :app:assembleDebug
```

### 仅 arm64-v8a 构建（可选）

```bash
./gradlew :app:assembleArm64Only
```

## 安装方法

1. 构建 APK（如上）
2. 使用 ADB 安装

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

或安装 arm64-only 包：

```bash
adb install -r app/build/outputs/apk/arm64Only/app-arm64Only.apk
```

## 当前限制

- 屏幕取词依赖系统截图授权流程，首次使用步骤较多
- OCR 结果对复杂排版/低清晰度图片仍有误差
- 项目仍在持续整理中，工程结构和文档会继续改进

## APK 体积说明

当前 APK 体积偏大，主要原因：

- 使用 ML Kit bundled OCR（包含本地模型与原生库）
- 默认构建会包含多 ABI（`arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64`）

如仅面向真机分发，建议使用 arm64-only 构建以显著减小体积。

## TODO

- [ ] 完善模块化与目录结构
- [ ] 增加 OCR 历史记录和结果检索
- [ ] 增加更多 OCR 引擎可选项
- [ ] 增加自动化测试（单测/集成测试）
- [ ] 优化截图与区域选择交互体验
- [ ] 完善发布与版本变更记录（Release Notes）

## 开源协议

MIT License，见 [LICENSE](./LICENSE)。
