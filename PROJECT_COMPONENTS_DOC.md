# OCR 天空项目：组件深度技术说明书 (适配 Android 14/15/16)

## 1. 架构概览与核心链路
本项目采用 **MVVM + 插件化 OCR 引擎** 架构，UI 层完全使用 **Jetpack Compose** 构建。

### 核心业务流：
1.  **权限校验层**: 动态适配 API 32 (旧版存储) -> API 33 (媒体权限) -> API 34 (部分媒体授权)。
2.  **数据采集层**: 
    *   **相机**: 使用 `ActivityResultContracts.TakePicturePreview` 捕获实时照片。
    *   **相册**: 优先调用系统 `PickVisualMedia` 现代选择器，无需完整存储权限。
    *   **屏幕**: 通过 `MediaProjection` + `ImageReader` 实现像素级捕获。
3.  **预处理层**: `RegionSelectionActivity` 提供交互式裁剪，确保 OCR 识别区域精准。
4.  **识别层**: `OcrEngineFactory` 屏蔽底层差异（目前默认实现为 Google ML Kit）。

---

## 2. 核心组件细节解析

### A. `MediaProjectionForegroundService` (系统级关键组件)
这是适配 Android 14+ 的核心保障。
*   **实现细节**:
    *   **类型声明**: 必须在 `startForeground` 时传入 `ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`。
    *   **生命周期**: 它是瞬时存在的。应用通过它获取 `MediaProjection` 令牌后，在截图保存完成时会立即通过 `stopService` 销毁，符合 Android 15 的电量优化策略。
    *   **通知机制**: 即使运行时间极短，也必须展示一个 `IMPORTANCE_LOW` 的通知通道，否则在 Android 14+ 上会抛出 `ForegroundServiceDidNotStartInTimeException`。

### B. `ScreenshotSelectorActivity` (逻辑中转调度站)
*   **职责**: 处理复杂的系统弹窗授权结果。
*   **核心细节**:
    *   **状态保持**: 由于系统权限弹窗可能导致 Activity 重启，它利用 `registerForActivityResult` 机制保持授权上下文。
    *   **协同机制**: 它启动 `MediaProjectionForegroundService` 为截图行为“背书”，截图成功后立即保存为临时 `.png` 文件并传给区域选择页面。

### C. `ScreenCaptureHelper` (底层像素捕获工具)
*   **技术栈**: `VirtualDisplay` + `ImageReader`。
*   **细节要点**:
    *   **像素格式**: 使用 `PixelFormat.RGBA_8888` 确保 OCR 识别的色彩精度。
    *   **多帧处理**: 逻辑上只获取 `ImageReader` 的第一帧可用图像（`acquireLatestImage`），处理完后立即 `close()` 图像流，严防内存泄漏。

### D. `MainActivity` (Compose 架构中心)
*   **适配细节**:
    *   **Android 15 Edge-to-Edge**: 通过 `enableEdgeToEdge()` 配合 Compose 的 `WindowInsets` 处理。例如使用 `modifier.navigationBarsPadding()` 确保底部的版本标识不被系统手势导航栏遮挡。
    *   **异步 OCR**: 识别逻辑运行在 `Dispatchers.Default` 线程池，UI 层通过 `mutableStateOf(isProcessing)` 自动驱动识别中的半透明加载遮罩。

---

## 3. Android 版本适配细节矩阵

| 特性分类 | Android 14 (API 34) 实现 | Android 15 (API 35) 实现 | Android 16 (预览版) 准备 |
| :--- | :--- | :--- | :--- |
| **前台服务** | 强制声明 `mediaProjection` 类型并关联通知。 | 遵循 6 小时运行限制（本应用瞬时触发，安全）。 | 预备适配 Job 额度限制。 |
| **媒体访问** | 适配 `READ_MEDIA_VISUAL_USER_SELECTED`。 | 默认强制开启沉浸式（Edge-to-Edge）。 | 预测性返回动画 (Predictive Back) 全局适配。 |
| **屏幕录制** | **单次授权**: 每次录制需用户确认。 | 引入 `onCapturedContentResize` 监听。 | 增强型应用内窗口捕获 API 适配。 |
| **UI 交互** | 强制执行前台 Activity 启动限制。 | 所有的 View 容器默认填充整个屏幕。 | 适配更灵活的系统级反馈组件。 |

---

## 4. 关键文件与权限清单
在 `AndroidManifest.xml` 中定义了以下关键细节：
*   **`<queries>` 标签**: 声明了对 `TTS_SERVICE` 的查询，确保 `OcrResultActivity` 可以调用系统语音朗读文字。
*   **`PROCESS_TEXT` 过滤器**: 预留了系统级取词接口，支持在其他 App 中选中文字后直接跳转识别。
*   **快捷磁贴**: `tile.ScreenshotOcrTileService` 允许用户从系统下拉菜单一键触发截图识别。

---

## 5. 开发者注意事项 (细节提示)
1.  **临时文件管理**: 截图产生的文件存储在应用私有目录，在 OCR 流程结束（成功或失败）时，`clearCapturedScreenshot()` 都会强制执行 `file.delete()`。
2.  **内存管理**: 处理高分辨率截图时，`Bitmap` 始终被包装在 `runCatching` 块中，并在 `finally` 中显式调用 `recycle()` 释放系统内存。
3.  **引擎扩展**: `OcrEngine` 是一个接口，目前使用的是 ML Kit。如需更换为 PaddleOCR 或在线 API，只需在 `OcrEngineFactory` 中切换实现。
