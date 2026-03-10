package com.example.ocr.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.example.ocr.databinding.ActivityOcrResultBinding
import com.example.ocr.screenshot.ScreenshotSelectorActivity
import java.util.Locale

/**
 * OCR 识别结果展示页
 *
 * 功能：
 *  - 展示识别文字（可编辑）
 *  - 复制 / 分享 / 朗读 / 翻译跳转
 *  - 编辑模式切换
 *  - 字数统计
 *  - 重新识别（回到悬浮选框）
 *
 * 接收参数（来自 FloatingSelectionService）：
 *   intent.getStringExtra("ocr_text")         ← 识别文本
 *   intent.getStringExtra("engine_name")      ← 引擎名称（可选，用于 debug 展示）
 *   intent.getFloatExtra("confidence", -1f)   ← 置信度（可选）
 */
class OcrResultActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OCR_TEXT = "ocr_text"
        const val EXTRA_ENGINE_NAME = "engine_name"
        const val EXTRA_CONFIDENCE = "confidence"
        const val EXTRA_SOURCE_IMAGE_PATH = "extra_source_image_path"
        const val EXTRA_SOURCE_IMAGE_URI = "extra_source_image_uri"
        const val RESULT_CODE_RESELECT = 1001

        fun createIntent(
            context: Context,
            text: String,
            engineName: String,
            confidence: Float? = null,
            sourceImagePath: String? = null,
            sourceImageUri: Uri? = null,
        ): Intent {
            return Intent(context, OcrResultActivity::class.java).apply {
                putExtra(EXTRA_OCR_TEXT, text)
                putExtra(EXTRA_ENGINE_NAME, engineName)
                confidence?.let { putExtra(EXTRA_CONFIDENCE, it) }
                sourceImagePath?.let { putExtra(EXTRA_SOURCE_IMAGE_PATH, it) }
                sourceImageUri?.let { putExtra(EXTRA_SOURCE_IMAGE_URI, it.toString()) }
            }
        }
    }

    private lateinit var binding: ActivityOcrResultBinding
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isEditMode = false
    private var sourceImagePath: String? = null
    private var sourceImageUri: String? = null

    // ── 数据 ────────────────────────────────────────────────────────────────
    private var currentText: String = ""

    // ──────────────────────────────────────────────────────────────────────────
    // 生命周期
    // ──────────────────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // 让内容延伸到系统栏区域，由下面的 WindowInsets 逻辑接管内边距
        WindowCompat.setDecorFitsSystemWindows(window, false)
        
        binding = ActivityOcrResultBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 处理 WindowInsets 以免内容被状态栏或导航栏遮挡
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val systemBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        currentText = intent.getStringExtra(EXTRA_OCR_TEXT) ?: ""
        val engineName = intent.getStringExtra(EXTRA_ENGINE_NAME) ?: ""
        val confidence = intent.getFloatExtra(EXTRA_CONFIDENCE, -1f)
        sourceImagePath = intent.getStringExtra(EXTRA_SOURCE_IMAGE_PATH)
        sourceImageUri = intent.getStringExtra(EXTRA_SOURCE_IMAGE_URI)

        setupUi(engineName, confidence)
        setupListeners()
        initTts()
        animateEntrance()
    }

    // onNewIntent() 方法是死代码，因为没有配置 singleTop launchMode
    // override fun onNewIntent(intent: Intent) {
    //     super.onNewIntent(intent)
    //     // 新的识别结果到来时刷新（launchMode=singleTop）
    //     val newText = intent.getStringExtra(EXTRA_OCR_TEXT) ?: return
    //     currentText = newText
    //     sourceImagePath = intent.getStringExtra(EXTRA_SOURCE_IMAGE_PATH)
    //     sourceImageUri = intent.getStringExtra(EXTRA_SOURCE_IMAGE_URI)
    //     binding.editText.setText(currentText)
    //     updateWordCount()
    //     animateEntrance()
    // }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    // ──────────────────────────────────────────────────────────────────────────
    // UI 初始化
    // ──────────────────────────────────────────────────────────────────────────

    private fun setupUi(engineName: String, confidence: Float) {
        binding.editText.setText(currentText)
        binding.editText.isEnabled = false   // 默认只读

        // 引擎 / 置信度 badge
        if (engineName.isNotEmpty()) {
            binding.engineBadge.visibility = View.VISIBLE
            val confStr = if (confidence >= 0) "  ·  ${(confidence * 100).toInt()}%" else ""
            binding.engineBadge.text = "$engineName$confStr"
        }

        updateWordCount()
    }

    private fun setupListeners() {
        // ── 复制 ──────────────────────────────────────────────────────────
        binding.btnCopy.setOnClickListener {
            copyToClipboard()
            pulseView(binding.btnCopy)
        }

        // ── 分享 ──────────────────────────────────────────────────────────
        binding.btnShare.setOnClickListener {
            shareText()
            pulseView(binding.btnShare)
        }

        // ── 编辑模式切换 ──────────────────────────────────────────────────
        binding.btnEdit.setOnClickListener {
            toggleEditMode()
            pulseView(binding.btnEdit)
        }

        // ── 朗读 ──────────────────────────────────────────────────────────
        binding.btnSpeak.setOnClickListener {
            speakText()
            pulseView(binding.btnSpeak)
        }

        // ── 翻译（跳转系统翻译或 Google 翻译） ────────────────────────────
        binding.btnTranslate.setOnClickListener {
            openTranslation()
            pulseView(binding.btnTranslate)
        }

        // ── 重新识别 ──────────────────────────────────────────────────────
        binding.btnReselect.setOnClickListener {
            // 设置结果，告知上一页需要重选
            val resultIntent = Intent().apply {
                sourceImagePath?.let { putExtra(EXTRA_SOURCE_IMAGE_PATH, it) }
                sourceImageUri?.let { putExtra(EXTRA_SOURCE_IMAGE_URI, it) }
            }
            setResult(RESULT_CODE_RESELECT, resultIntent)
            finish() // 直接返回上一页，避免创建新实例
        }

        // ── 关闭 ──────────────────────────────────────────────────────────
        binding.btnClose.setOnClickListener { finish() }

        // ── 字数实时统计（编辑模式下） ────────────────────────────────────
        binding.editText.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                currentText = s?.toString() ?: ""
                updateWordCount()
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    // ──────────────────────────────────────────────────────────────────────────
    // 功能实现
    // ──────────────────────────────────────────────────────────────────────────

    private fun copyToClipboard() {
        val text = getCurrentText()
        if (text.isBlank()) { showToast("没有可复制的内容"); return }

        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("OCR Result", text)
        clipboard.setPrimaryClip(clip)

        showToast("已复制到剪贴板")
        // 按钮短暂变绿表示成功
        binding.btnCopy.setColorFilter(ContextCompat.getColor(this, android.R.color.holo_green_light))
        binding.btnCopy.postDelayed({
            binding.btnCopy.clearColorFilter()
        }, 1200)
    }

    private fun shareText() {
        val text = getCurrentText()
        if (text.isBlank()) { showToast("没有可分享的内容"); return }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "分享文字"))
    }

    private fun toggleEditMode() {
        isEditMode = !isEditMode
        binding.editText.isEnabled = isEditMode
        binding.editText.isFocusableInTouchMode = isEditMode

        if (isEditMode) {
            binding.editText.requestFocus()
            binding.editText.setSelection(currentText.length)
            binding.btnEdit.setImageResource(android.R.drawable.ic_menu_save)
            binding.editModeHint.visibility = View.VISIBLE
            showToast("编辑模式已开启")
        } else {
            binding.editText.clearFocus()
            binding.btnEdit.setImageResource(android.R.drawable.ic_menu_edit)
            binding.editModeHint.visibility = View.GONE
            // 隐藏键盘
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(binding.editText.windowToken, 0)
            showToast("已保存编辑")
        }
    }

    private fun speakText() {
        val text = getCurrentText()
        if (text.isBlank()) { showToast("没有可朗读的内容"); return }
        if (!isTtsReady) { showToast("语音引擎初始化中，请稍候"); return }

        if (tts?.isSpeaking == true) {
            tts?.stop()
            binding.btnSpeak.clearColorFilter()
        } else {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ocr_utterance")
            binding.btnSpeak.setColorFilter(
                ContextCompat.getColor(this, android.R.color.holo_orange_light)
            )
        }
    }

    private fun openTranslation() {
        val text = getCurrentText()
        if (text.isBlank()) { showToast("没有可翻译的内容"); return }

        // 方案1：调用系统翻译面板（Android 10+）
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_PROCESS_TEXT, text)
                putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            }
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
                return
            }
        }

        // 方案2：跳转 Google 翻译 App
        val googleTranslateIntent = packageManager.getLaunchIntentForPackage("com.google.android.apps.translate")
        if (googleTranslateIntent != null) {
            googleTranslateIntent.apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(googleTranslateIntent)
            return
        }

        // 方案3：浏览器打开
        val uri = android.net.Uri.parse(
            "https://translate.google.com/?text=${android.net.Uri.encode(text)}"
        )
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    }

    // ──────────────────────────────────────────────────────────────────────────
    // TTS 初始化
    // ──────────────────────────────────────────────────────────────────────────

    private fun initTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                // 优先用中文，不支持则回退系统语言
                val result = tts?.setLanguage(Locale.CHINESE)
                isTtsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED
                if (!isTtsReady) {
                    tts?.setLanguage(Locale.getDefault())
                    isTtsReady = true
                }
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // 辅助方法
    // ──────────────────────────────────────────────────────────────────────────

    private fun getCurrentText() = binding.editText.text?.toString()?.trim() ?: currentText.trim()

    private fun updateWordCount() {
        val len = currentText.length
        val wordCount = currentText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.size
        binding.wordCountText.text = "$len 字符  ·  $wordCount 词"
    }

    private fun showToast(msg: String) =
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** 按钮按压缩放反馈动画 */
    private fun pulseView(view: View) {
        view.animate()
            .scaleX(0.85f).scaleY(0.85f)
            .setDuration(80)
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
    }

    /** 界面进入动画：卡片从底部滑入 */
    private fun animateEntrance() {
        binding.cardContainer.translationY = 120f
        binding.cardContainer.alpha = 0f
        binding.cardContainer.animate()
            .translationY(0f).alpha(1f)
            .setDuration(380)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
            .start()
    }
}
