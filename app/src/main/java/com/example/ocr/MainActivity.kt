package com.example.ocr

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.compose.foundation.BorderStroke
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ocr.ocr.OcrEngineFactory
import com.example.ocr.screenshot.ScreenshotSelectorActivity
import com.example.ocr.service.MediaProjectionForegroundService
import com.example.ocr.ui.theme.OcrTheme
import com.example.ocr.utils.CacheCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Android 15 (API 35) targets are edge-to-edge by default.
        // For earlier versions, we call this manually.
        enableEdgeToEdge()

        setContent {
            OcrTheme {
                // Use the Scaffold's padding to handle system bars correctly.
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = Color.Transparent // Allow background to show through
                ) { innerPadding ->
                    MainScreen(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // 启动时清理缓存
    LaunchedEffect(Unit) {
        scope.launch {
            CacheCleaner.cleanCacheIfNeeded(context.applicationContext)
        }
    }

    val preferences = remember(context) {
        context.getSharedPreferences(PERMISSION_PREFS_NAME, Context.MODE_PRIVATE)
    }
    val canRequestNotificationRuntimePermission =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !checkPermission(context, Manifest.permission.POST_NOTIFICATIONS)
    
    // State for permissions
    var hasCameraPermission by remember {
        mutableStateOf(checkPermission(context, Manifest.permission.CAMERA))
    }

    var hasStoragePermission by remember {
        mutableStateOf(hasMediaAccessPermission(context))
    }
    var hasNotificationPermission by remember {
        mutableStateOf(hasNotificationAccessPermission(context))
    }

    // Screen projection permission for screenshot
    var hasScreenCapturePermission by remember { mutableStateOf(false) }
    var hasSeenScreenCaptureGuide by remember {
        mutableStateOf(preferences.getBoolean(KEY_SCREEN_CAPTURE_GUIDE_SEEN, false))
    }
    
    var showPermissionRationale by remember { mutableStateOf(false) }
    var rationaleMessage by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<PendingAction?>(null) }
    var showPermissionGuide by rememberSaveable {
        mutableStateOf(!preferences.getBoolean(KEY_PERMISSION_GUIDE_SEEN, false))
    }

    fun markPermissionGuideSeen() {
        preferences.edit().putBoolean(KEY_PERMISSION_GUIDE_SEEN, true).apply()
        showPermissionGuide = false
    }

    fun markScreenCaptureGuideSeen() {
        hasSeenScreenCaptureGuide = true
        preferences.edit().putBoolean(KEY_SCREEN_CAPTURE_GUIDE_SEEN, true).apply()
    }

    fun processBitmap(bitmap: Bitmap, source: String) {
        scope.launch {
            isProcessing = true
            try {
                val imagePath = withContext(Dispatchers.IO) {
                    saveBitmapToCache(context, bitmap, source)
                }
                if (imagePath == null) {
                    Toast.makeText(context, "无法保存图片用于选区", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                context.startActivity(
                    ScreenshotSelectorActivity.newImagePathIntent(
                        context = context,
                        imagePath = imagePath,
                    )
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to prepare image for selection source=$source", e)
                Toast.makeText(context, "图片准备失败: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
                isProcessing = false
            }
        }
    }

    fun processImageUri(uri: Uri, source: String) {
        Log.d(TAG, "Launch selection for $source uri=$uri")
        context.startActivity(
            ScreenshotSelectorActivity.newImageUriIntent(
                context = context,
                imageUri = uri,
            )
        )
    }

    // 临时存储拍照文件的状态
    var currentPhotoFile by remember { mutableStateOf<File?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        if (success && currentPhotoFile != null) {
            // 使用 FileProvider 获取 content Uri
            val photoUri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                currentPhotoFile!!
            )
            // 送入统一选区页
            processImageUri(photoUri, source = "camera")
        } else {
            Toast.makeText(context, "拍照失败", Toast.LENGTH_SHORT).show()
            currentPhotoFile?.delete()
            currentPhotoFile = null
        }
    }

    // Camera permission launcher
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        hasCameraPermission = isGranted
        if (isGranted) {
            // 权限授予后，只更新状态，不直接处理 pendingAction
            // pendingAction 将在 LaunchedEffect 中处理
            return@rememberLauncherForActivityResult
        }
        pendingAction = null
        if (!isGranted) {
            rationaleMessage = "OCR识别需要相机权限才能拍照识别文字。"
            showPermissionRationale = true
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        hasNotificationPermission = isGranted || hasNotificationAccessPermission(context)
        if (hasNotificationPermission) {
            return@rememberLauncherForActivityResult
        }
        rationaleMessage = "通知权限用于将屏幕取词结果直接显示在通知栏。"
        showPermissionRationale = true
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        hasStoragePermission = hasMediaAccessPermission(context)
        if (hasStoragePermission) {
            // 权限授予后，只更新状态，不直接处理 pendingAction
            // pendingAction 将在 LaunchedEffect 中处理
            return@rememberLauncherForActivityResult
        }
        pendingAction = null
        rationaleMessage = "媒体访问权限用于直接读取系统图片资源；低版本系统会回退到存储读取权限。"
        showPermissionRationale = true
    }

    // Photo Picker launcher (Android 13+ / API 33+)
    val pickMedia = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            processImageUri(uri, source = "photo_picker")
        }
    }

    // Legacy Gallery launcher (API < 33)
    val legacyPickMedia = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            processImageUri(uri, source = "legacy_gallery")
        }
    }

    // Screen projection permission launcher
    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            hasScreenCapturePermission = true
            markScreenCaptureGuideSeen()
            context.startActivity(
                ScreenshotSelectorActivity.newIntent(
                    context = context,
                    resultCode = result.resultCode,
                    data = result.data!!
                )
            )
        } else {
            MediaProjectionForegroundService.stop(context)
            Toast.makeText(context, "屏幕截取权限被拒绝", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestCameraPermission() {
        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    fun requestStoragePermission() {
        val permissions = requiredMediaPermissions()
        if (permissions.isNotEmpty()) {
            storagePermissionLauncher.launch(permissions)
        }
    }

    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun launchScreenCaptureFlow(dismissGuide: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            Toast.makeText(context, "该设备不支持屏幕截图功能", Toast.LENGTH_SHORT).show()
            return
        }
        if (dismissGuide) {
            markPermissionGuideSeen()
        }
        markScreenCaptureGuideSeen()
        MediaProjectionForegroundService.start(context)
        val mediaProjectionManager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = mediaProjectionManager.createScreenCaptureIntent()
        screenCaptureLauncher.launch(intent)
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = checkPermission(context, Manifest.permission.CAMERA)
                hasStoragePermission = hasMediaAccessPermission(context)
                hasNotificationPermission = hasNotificationAccessPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(hasCameraPermission, hasStoragePermission, pendingAction) {
        when (pendingAction) {
            PendingAction.CAMERA -> {
                if (hasCameraPermission) {
                    pendingAction = null
                    // 创建临时拍照文件并启动相机
                    val photoDir = File(context.cacheDir, "camera")
                    if (!photoDir.exists()) {
                        photoDir.mkdirs()
                    }
                    val tempFile = File.createTempFile(
                        "camera_${System.currentTimeMillis()}",
                        ".jpg",
                        photoDir
                    )
                    currentPhotoFile = tempFile

                    // 使用 FileProvider 获取 Uri 并启动相机
                    val photoUri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        tempFile
                    )
                    takePictureLauncher.launch(photoUri)
                }
            }
            PendingAction.GALLERY -> {
                if (hasStoragePermission && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    pendingAction = null
                    legacyPickMedia.launch("image/*")
                }
            }
            null -> Unit
        }
    }

    // Root container with gradient background
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF4A90E2), Color(0xFF9013FE))
                )
            )
    ) {
        // Apply the scaffold padding to the content
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 上：标题区域
            Spacer(modifier = Modifier.weight(1f)) // 标题区域上方的弹性空间

            Text(
                text = "OCR 天空识别",
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            Text(
                text = "将图片文字转化为自由文字",
                fontSize = 16.sp,
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = 40.dp)
            )

            // 中：功能按钮组
            Button(
                onClick = {
                    if (hasCameraPermission) {
                        // 创建临时拍照文件
                        val photoDir = File(context.cacheDir, "camera")
                        if (!photoDir.exists()) {
                            photoDir.mkdirs()
                        }
                        val tempFile = File.createTempFile(
                            "camera_${System.currentTimeMillis()}",
                            ".jpg",
                            photoDir
                        )
                        currentPhotoFile = tempFile

                        // 使用 FileProvider 获取 Uri 并启动相机
                        val photoUri = androidx.core.content.FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            tempFile
                        )
                        takePictureLauncher.launch(photoUri)
                    } else {
                        pendingAction = PendingAction.CAMERA
                        requestCameraPermission()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                enabled = !isProcessing,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                shape = MaterialTheme.shapes.large
            ) {
                Text(
                    text = when {
                        isProcessing -> "识别中..."
                        hasCameraPermission -> "📸 拍照识别"
                        else -> "📸 授权相机后开始"
                    },
                    fontSize = 18.sp,
                    color = Color(0xFF4A90E2)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedButton(
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } else {
                        if (hasStoragePermission) {
                            legacyPickMedia.launch("image/*")
                        } else {
                            pendingAction = PendingAction.GALLERY
                            requestStoragePermission()
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                enabled = !isProcessing,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                border = BorderStroke(1.dp, Color.White),
                shape = MaterialTheme.shapes.large
            ) {
                Text(
                    text = when {
                        isProcessing -> "识别中..."
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> "🖼️ 从系统相册选择"
                        hasStoragePermission -> "🖼️ 从相册选择"
                        else -> "🖼️ 授权存储后选择"
                    },
                    fontSize = 18.sp
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    launchScreenCaptureFlow()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF6B6B)),
                shape = MaterialTheme.shapes.large
            ) {
                Text(
                    text = "📱 屏幕取词",
                    fontSize = 18.sp,
                    color = Color.White
                )
            }

            // 下：底部适配文字
            Spacer(modifier = Modifier.weight(1f)) // 按钮组下方的弹性空间

            Text(
                text = "✨ 适配 Android 14/15/16 ✨",
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.6f),
                textAlign = TextAlign.Center,
                modifier = Modifier.navigationBarsPadding()
            )
        }

        if (showPermissionRationale) {
            AlertDialog(
                onDismissRequest = { showPermissionRationale = false },
                title = { Text("权限说明") },
                text = { Text(rationaleMessage) },
                confirmButton = {
                    Button(onClick = { showPermissionRationale = false }) {
                        Text("知道了")
                    }
                }
            )
        }

        if (showPermissionGuide) {
            PermissionGuideOverlay(
                hasCameraPermission = hasCameraPermission,
                hasNotificationPermission = hasNotificationPermission,
                canRequestNotificationRuntimePermission = canRequestNotificationRuntimePermission,
                hasMediaPermission = hasStoragePermission,
                hasScreenCaptureGuide = hasSeenScreenCaptureGuide,
                mediaPermissionSummary = mediaPermissionSummary(),
                onRequestCameraPermission = ::requestCameraPermission,
                onRequestNotificationPermission = {
                    if (canRequestNotificationRuntimePermission) {
                        requestNotificationPermission()
                    } else {
                        openAppSettings(context)
                    }
                },
                onRequestMediaPermission = ::requestStoragePermission,
                onTryScreenCapture = { launchScreenCaptureFlow(dismissGuide = true) },
                onOpenSystemSettings = { openAppSettings(context) },
                onContinue = ::markPermissionGuideSeen,
            )
        }

        if (isProcessing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = Color.White.copy(alpha = 0.96f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Text(text = "正在识别图片中的文字")
                    }
                }
            }
        }
    }
}

@Composable
fun RowScope.PermissionChip(label: String, isGranted: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = if (isGranted) Color(0xFF2ECC71) else Color(0xFFFF6B6B),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .height(40.dp)
            .weight(1f)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize()
        ) {
            Text(
                text = if (isGranted) "$label ✓" else label,
                color = Color.White,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun PermissionGuideOverlay(
    hasCameraPermission: Boolean,
    hasNotificationPermission: Boolean,
    canRequestNotificationRuntimePermission: Boolean,
    hasMediaPermission: Boolean,
    hasScreenCaptureGuide: Boolean,
    mediaPermissionSummary: String,
    onRequestCameraPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestMediaPermission: () -> Unit,
    onTryScreenCapture: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onContinue: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = Color(0xFFF7FBFF),
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = "首次权限引导",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF16324F),
                )

                Text(
                    text = "通知和媒体权限可以在这里一次性准备好；屏幕取词属于系统级授权，首次使用和 Android 14+ 的后续使用都可能再次弹出系统确认。",
                    fontSize = 15.sp,
                    color = Color(0xFF4D6278),
                )

                PermissionGuideCard(
                    title = "相机权限",
                    status = if (hasCameraPermission) "已授权" else "待授权",
                    description = "用于拍照识别文字。这个权限只在你主动使用拍照识别时生效。",
                    actionLabel = if (hasCameraPermission) "已就绪" else "授权相机",
                    actionEnabled = !hasCameraPermission,
                    onAction = onRequestCameraPermission,
                )

                PermissionGuideCard(
                    title = "通知权限",
                    status = when {
                        hasNotificationPermission -> "已授权"
                        canRequestNotificationRuntimePermission -> "待授权"
                        else -> "请在系统设置中开启"
                    },
                    description = "用于把屏幕 OCR 结果直接显示在通知栏，并提供复制、查看详情快捷操作。",
                    actionLabel = when {
                        hasNotificationPermission -> "已就绪"
                        canRequestNotificationRuntimePermission -> "授权通知"
                        else -> "前往设置"
                    },
                    actionEnabled = !hasNotificationPermission,
                    onAction = onRequestNotificationPermission,
                )

                PermissionGuideCard(
                    title = "媒体访问",
                    status = if (hasMediaPermission) "已授权" else "按系统版本申请",
                    description = mediaPermissionSummary,
                    actionLabel = if (hasMediaPermission) "已就绪" else "授权媒体",
                    actionEnabled = !hasMediaPermission,
                    onAction = onRequestMediaPermission,
                )

                PermissionGuideCard(
                    title = "屏幕取词授权",
                    status = if (hasScreenCaptureGuide) "已引导" else "使用时系统确认",
                    description = "这不是普通运行时权限，无法像通知权限一样永久保存。点击下方按钮会直接进入系统截屏授权，再启动屏幕取词。",
                    actionLabel = "立即体验",
                    actionEnabled = true,
                    onAction = onTryScreenCapture,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenSystemSettings,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("系统设置")
                    }

                    Button(
                        onClick = onContinue,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("继续进入")
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionGuideCard(
    title: String,
    status: String,
    description: String,
    actionLabel: String,
    actionEnabled: Boolean,
    onAction: () -> Unit,
) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF16324F),
            )
            Text(
                text = status,
                color = if (status.contains("已")) Color(0xFF1F9D55) else Color(0xFFC66A1A),
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = description,
                color = Color(0xFF5C6F82),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            Button(
                onClick = onAction,
                enabled = actionEnabled,
            ) {
                Text(actionLabel)
            }
        }
    }
}

private fun checkPermission(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        permission
    ) == PackageManager.PERMISSION_GRANTED
}

private fun hasNotificationAccessPermission(context: Context): Boolean {
    val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        checkPermission(context, Manifest.permission.POST_NOTIFICATIONS)
    } else {
        true
    }
    return runtimeGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
}

private fun hasMediaAccessPermission(context: Context): Boolean {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            checkPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ||
                checkPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            checkPermission(context, Manifest.permission.READ_MEDIA_IMAGES)
        }
        else -> {
            checkPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
}

private fun requiredMediaPermissions(): Array<String> {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

private fun mediaPermissionSummary(): String {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
            "Android 14+ 按 READ_MEDIA_IMAGES / READ_MEDIA_VISUAL_USER_SELECTED 做兼容申请，避免低版本和新版本权限模型冲突。"
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            "Android 13 使用 READ_MEDIA_IMAGES；即使不授权，系统 Photo Picker 仍可作为安全回退。"
        else ->
            "Android 12 及以下回退到 READ_EXTERNAL_STORAGE，避免在低版本系统触发新权限异常。"
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

private suspend fun recognizeBitmap(bitmap: Bitmap): OcrUiResult? {
    return withContext(Dispatchers.Default) {
        val ocrEngine = OcrEngineFactory.createOcrEngine()
        try {
            if (!ocrEngine.isSupported() || !ocrEngine.initialize()) {
                return@withContext null
            }
            val result = ocrEngine.recognizeBitmap(bitmap)
            OcrUiResult(
                text = result.fullText.trim(),
                engineName = ocrEngine.engineName
            )
        } finally {
            ocrEngine.release()
        }
    }
}

private fun decodeBitmapFromUri(context: Context, uri: Uri): Bitmap? {
    return context.contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
}

private fun saveBitmapToCache(context: Context, bitmap: Bitmap, source: String): String? {
    return try {
        val file = File(context.cacheDir, "${source}_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
        file.absolutePath
    } catch (e: Exception) {
        null
    }
}

private data class OcrUiResult(
    val text: String,
    val engineName: String,
)

private enum class PendingAction {
    CAMERA,
    GALLERY,
}

private const val PERMISSION_PREFS_NAME = "ocr_permission_prefs"
private const val KEY_PERMISSION_GUIDE_SEEN = "permission_guide_seen"
private const val KEY_SCREEN_CAPTURE_GUIDE_SEEN = "screen_capture_guide_seen"
private const val TAG = "MainActivity"

@Preview(showBackground = true)
@Composable
fun MainScreenPreview() {
    OcrTheme {
        MainScreen()
    }
}
