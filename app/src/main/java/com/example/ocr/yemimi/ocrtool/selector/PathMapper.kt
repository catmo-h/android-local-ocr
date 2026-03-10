package com.example.ocr.yemimi.ocrtool.selector

import com.example.ocr.yemimi.ocrtool.model.FloatPoint
import com.example.ocr.yemimi.ocrtool.model.PathShape

object PathMapper {
    fun screenPathToBitmapPath(screenPath: PathShape, mapping: DisplayMapping): PathShape {
        require(screenPath.points.isNotEmpty()) { "screenPath must not be empty." }
        val displayRect = mapping.displayRect
        return screenPath.map { point ->
            val clampedX = point.x.coerceIn(displayRect.left, displayRect.right)
            val clampedY = point.y.coerceIn(displayRect.top, displayRect.bottom)
            FloatPoint(
                x = ((clampedX - displayRect.left) / mapping.scale).coerceIn(0f, mapping.sourceWidth.toFloat()),
                y = ((clampedY - displayRect.top) / mapping.scale).coerceIn(0f, mapping.sourceHeight.toFloat()),
            )
        }
    }
}
