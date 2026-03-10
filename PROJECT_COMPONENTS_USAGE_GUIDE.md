# OCR 项目组件全景与 Android 14+ 深度技术使用说明

本文档基于对项目源码的全面扫描与 Android 14/15/16 官方文档的技术规范，详细阐述了本项目各组件的设计职责、调用链路及底层核心技术细节，且未修改任何原始代码。

---

## 核心架构概览

项目采用 **MVVM + 插件化解耦 + 混合声明式 UI** 架构。
*   **UI 层**: 基于 Jetpack Compose 构建核心界面 (`MainActivity`, `RegionSelectionActivity`)，结合传统的 View 体系展示结果 (`OcrResultActivity`)。
*   **状态层**: `OcrViewModel` 基于 `LiveData` 和 `viewModelScope` 管理异步状态，隔离了生命周期。
*   **服务层**: 包含处理生命周期极其短暂的**前台投影服务**以及提供跨组件支持的**后台绑定服务**。
*   **引擎层**: `MlKitOcrEngine` 实现了可插拔的 `OcrEngine` 接口。

---

## 详尽组件解析

### 1. Activity 层组件

#### `MainActivity.kt` (系统枢纽)
*   **职责**: 作为 App 入口，主要负责极其复杂的权限动态降级/升级策略与核心业务入口分发。
*   **Android 14/15 适配细节**:
    *   **Edge-to-Edge 沉浸**: 强制响应 Android 15 默认全屏特性，通过 `enableEdgeToEdge()` 和 Compose `Scaffold` 内边距填充 (`innerPadding`) 避免系统导航栏遮挡。
    *   **现代媒体权限**: 使用了 `ActivityResultContracts.PickVisualMedia`。这是 Android 14 推荐的做法，**完全避免了申请 `READ_EXTERNAL_STORAGE`**，且支持 Android 14 的“赋予部分图片权限 (`READ_MEDIA_VISUAL_USER_SELECTED`)”。

#### `ScreenshotSelectorActivity.kt` (无 UI 的调度中心)
*   **职责**: 接收从快捷磁贴 (`TileService`) 或主页传来的截屏指令，它在后台静默发起屏幕捕获。
*   **Android 14 限制应对**: Android 14 严格限制了“单次授权”。该类通过 `registerForActivityResult` 持有 `MediaProjection` 返回的授权 Intent，**保证每次截图都由用户显式同意**，符合最新的隐私沙盒规范。
*   **内存清理**: 截取后的 `Bitmap` 被立即压缩存入 `cacheDir`，并在流程结束（无论成功失败）时调用 `clearCapturedScreenshot()` 强制执行 `File.delete()`。

#### `RegionSelectionActivity.kt` (自定义手势引擎)
*   **职责**: 处理全屏截图的裁剪。
*   **深度技术细节**:
    *   **矩阵与坐标映射**: 并非简单展示，系统实现了复杂的 `DisplayMappingCalculator` 和 `CoordinateMapper`。它能够动态计算 Compose `Canvas` 的缩放比例 (`Scale`)，将用户的屏幕触摸手势（Screen Space）无损反向映射为原始图片像素坐标（Bitmap Space）。
    *   **Android 16 前瞻**: 该映射机制在 `onSizeChanged` 中动态响应。这意味着在 Android 16 可能引入的更自由的桌面级分屏或窗口调整时，选框坐标不会发生漂移。

#### `OcrResultActivity.kt` (传统 View 呈现)
*   **职责**: 提供复制、翻译、TTS 朗读支持。
*   **细节**: 使用 `WindowCompat.setDecorFitsSystemWindows(window, false)` 搭配 `ViewCompat.setOnApplyWindowInsetsListener` 实现边到边显示，内部针对 TTS 进行了鲁棒性降级处理（首选中文失败则回退默认语言）。

---

### 2. Service 层组件 (深度机制)

#### `MediaProjectionForegroundService.kt` (投影前台服务)
*   **职责**: 仅仅是为了“背书”屏幕录制权限，防止系统在后台杀掉应用。
*   **Android 14/15 适配边界**:
    *   **强类型声明**: 必须在 `startForeground` 时使用 `ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`。
    *   **瞬时存活策略**: 遵循 Android 15 对于前台服务资源占用的严格限制，该服务在启动后，一旦底层 `ScreenCaptureHelper` 拿到图像，便立即调用 `stopService` 自毁。这种“用完即弃”的策略完美避开了 Android 15 新增的 6 小时前台服务超时惩罚。

#### `OcrProcessingService.kt` (后台计算服务)
*   **职责**: 这是一个典型的基于 `Binder` 的混合服务。
*   **细节**: 它的存在为了应对“即使用户退出了主页面，仍在后台执行耗时 OCR 识别”的需求。内部维护了独立的 `CoroutineScope(Dispatchers.IO)`，不受 Activity 生命周期的影响。

#### `ScreenshotOcrTileService.kt` (下拉磁贴)
*   **职责**: 系统下拉快捷设置面板入口。
*   **绕过 Android 14 后台启动限制**: 默认情况下，Android 14 禁止后台服务直接启动 Activity。但通过 `TileService` 并附加 `Intent.FLAG_ACTIVITY_NEW_TASK`，应用能够借助系统级特权穿透限制，实现下拉状态栏后的“秒开”体验。

---

### 3. 底层控制与引擎组件

#### `ScreenCaptureHelper.kt` (硬件像素提取)
*   **职责**: 对接 `VirtualDisplay` 与 `ImageReader`。
*   **深层优化 (Android 14/15)**:
    *   使用 `suspendCancellableCoroutine` 将回调转化为协程，保证协程取消时必定触发 `release()` 释放 GPU。
    *   **RowStride 内存对齐**: 在 `Image.toBitmap()` 方法中，专门处理了 `rowPadding = rowStride - pixelStride * width`。这是因为 Android 硬件缓冲区的内存行长（Stride）往往大于图像的真实宽度，如果不做补偿，会导致截取出的图片发生严重的色彩错位和斜切变形。

#### `MlKitOcrEngine.kt` & `OcrViewModel.kt` (识别与状态)
*   **引擎容错**: 如果原始图片太小导致识别率低，引擎会自动生成 `width * 2, height * 2` 的缩放副本作为备选方案二次重试。
*   **GMS 任务转化**: 使用了 `Tasks.await(..., 30, TimeUnit.SECONDS)` 在 `Dispatchers.IO` 下把 Google Play Services 的回调转换为了同步阻塞式调用，保证了逻辑链条的连贯。
*   **ViewModel 解耦**: `OcrViewModel` 处理了 Bitmap 的二次裁剪。它根据 UI 传入的 `FloatRect` 与原图的长宽比进行映射计算后，执行 `Bitmap.createBitmap`。

---

## 开发者总结与 Android 16 (Baklava) 展望

1.  **安全无泄漏**: 所有的图片读取 (`decodeBitmapFromUri`) 和截图捕获均实现了严密的 `try-finally` 块用于回收 `bitmap.recycle()`，有效防御了 OOM (内存溢出) 崩溃。
2.  **API 级别策略**: 权限申请极其严谨。API 32 及以下请求 `READ_EXTERNAL_STORAGE`；API 33 以上放弃存储权限，彻底拥抱 `PickVisualMedia`。
3.  **Android 16 适配建议**: 目前后台耗时任务依赖 `CoroutineScope` 和 `OcrProcessingService`。如果未来该 OCR 引入大量批量处理功能，根据 Android 16 的“前台任务额度限制”草案，可能需要向系统级的 `WorkManager` 演进。目前由于是单张高频次处理，现有架构表现优秀且合规。
