package com.example.ocr.yemimi.ocrtool.model

import kotlin.math.max
import kotlin.math.min

data class FloatPoint(
    val x: Float,
    val y: Float,
)

data class FloatRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(right >= left) { "right must be >= left." }
        require(bottom >= top) { "bottom must be >= top." }
    }

    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top

    val isEmpty: Boolean
        get() = width <= 0f || height <= 0f

    fun clamp(bounds: FloatRect): FloatRect {
        val clampedLeft = left.coerceIn(bounds.left, bounds.right)
        val clampedTop = top.coerceIn(bounds.top, bounds.bottom)
        val clampedRight = right.coerceIn(bounds.left, bounds.right)
        val clampedBottom = bottom.coerceIn(bounds.top, bounds.bottom)
        return FloatRect(
            left = min(clampedLeft, clampedRight),
            top = min(clampedTop, clampedBottom),
            right = max(clampedLeft, clampedRight),
            bottom = max(clampedTop, clampedBottom),
        )
    }

    companion object {
        fun normalized(
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
        ): FloatRect {
            return FloatRect(
                left = min(startX, endX),
                top = min(startY, endY),
                right = max(startX, endX),
                bottom = max(startY, endY),
            )
        }
    }
}

data class IntRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    init {
        require(right >= left) { "right must be >= left." }
        require(bottom >= top) { "bottom must be >= top." }
    }

    val width: Int
        get() = right - left

    val height: Int
        get() = bottom - top

    val isEmpty: Boolean
        get() = width <= 0 || height <= 0
}

data class IntSize(
    val width: Int,
    val height: Int,
) {
    init {
        require(width > 0) { "width must be > 0." }
        require(height > 0) { "height must be > 0." }
    }
}

data class PathShape(
    val points: List<FloatPoint>,
) {
    fun boundingBox(): FloatRect {
        require(points.isNotEmpty()) { "PathShape must contain at least one point." }
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (point in points) {
            minX = min(minX, point.x)
            minY = min(minY, point.y)
            maxX = max(maxX, point.x)
            maxY = max(maxY, point.y)
        }
        return FloatRect(minX, minY, maxX, maxY)
    }

    fun map(transform: (FloatPoint) -> FloatPoint): PathShape {
        return PathShape(points.map(transform))
    }
}

