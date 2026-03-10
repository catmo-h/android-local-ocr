package com.example.ocr.receiver

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.ocr.notification.OcrResultNotificationHelper

class OcrNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OcrResultNotificationHelper.ACTION_COPY_RESULT) {
            return
        }

        val text = intent.getStringExtra(OcrResultNotificationHelper.EXTRA_NOTIFICATION_TEXT).orEmpty()
        if (text.isBlank()) {
            return
        }

        val clipboardManager =
            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.setPrimaryClip(ClipData.newPlainText("OCR Result", text))
        Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }
}
