package com.example.ocr.yemimi.ocrtool.selector

import com.example.ocr.yemimi.ocrtool.model.FloatRect
import kotlin.math.min

object DisplayMappingCalculator {
    fun calculate(
        sourceWidth: Int,
        sourceHeight: Int,
        containerWidth: Int,
        containerHeight: Int,
    ): DisplayMapping {
        require(sourceWidth > 0) { "sourceWidth must be > 0." }
        require(sourceHeight > 0) { "sourceHeight must be > 0." }
        require(containerWidth > 0) { "containerWidth must be > 0." }
        require(containerHeight > 0) { "containerHeight must be > 0." }

        val scaleX = containerWidth.toFloat() / sourceWidth.toFloat()
        val scaleY = containerHeight.toFloat() / sourceHeight.toFloat()
        val scale = min(scaleX, scaleY)
        val displayWidth = sourceWidth * scale
        val displayHeight = sourceHeight * scale
        val offsetX = (containerWidth - displayWidth) / 2f
        val offsetY = (containerHeight - displayHeight) / 2f

        return DisplayMapping(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            displayRect = FloatRect(
                left = offsetX,
                top = offsetY,
                right = offsetX + displayWidth,
                bottom = offsetY + displayHeight,
            ),
            scale = scale,
        )
    }
}
