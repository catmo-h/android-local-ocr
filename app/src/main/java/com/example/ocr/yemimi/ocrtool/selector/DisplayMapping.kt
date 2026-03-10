package com.example.ocr.yemimi.ocrtool.selector

import com.example.ocr.yemimi.ocrtool.model.FloatRect

data class DisplayMapping(
    val sourceWidth: Int,
    val sourceHeight: Int,
    val displayRect: FloatRect,
    val scale: Float,
) {
    init {
        require(sourceWidth > 0) { "sourceWidth must be > 0." }
        require(sourceHeight > 0) { "sourceHeight must be > 0." }
        require(scale > 0f) { "scale must be > 0." }
    }
}
