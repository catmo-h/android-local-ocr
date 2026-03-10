package com.example.ocr.utils

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 缓存自动清理工具类
 * 目标：当缓存超过 30MB 时，自动清理最旧的文件
 */
object CacheCleaner {

    private const val TAG = "CacheCleaner"
    private const val MAX_CACHE_SIZE_BYTES = 30 * 1024 * 1024L // 30MB
    private const val RECENT_FILE_THRESHOLD_MS = 5 * 60 * 1000L // 5分钟内的文件不删除（安全机制）

    /**
     * 清理缓存（在 IO 线程执行）
     */
    suspend fun cleanCacheIfNeeded(context: Context) {
        withContext(Dispatchers.IO) {
            try {
                val cacheDir = context.cacheDir
                if (!cacheDir.exists()) return@withContext

                val allFiles = collectAllCacheFiles(cacheDir)
                if (allFiles.isEmpty()) return@withContext

                val totalSize = calculateTotalSize(allFiles)
                if (totalSize <= MAX_CACHE_SIZE_BYTES) return@withContext

                val needToDeleteSize = totalSize - MAX_CACHE_SIZE_BYTES
                deleteOldestFiles(allFiles, needToDeleteSize)
            } catch (e: Exception) {
                // 安全失败，不影响主流程
                android.util.Log.e(TAG, "Cache cleanup failed", e)
            }
        }
    }

    /**
     * 收集缓存目录下的所有文件（不包含目录本身）
     */
    private fun collectAllCacheFiles(directory: File): List<File> {
        val files = mutableListOf<File>()
        directory.listFiles()?.forEach { file ->
            if (file.isFile) {
                files.add(file)
            } else if (file.isDirectory) {
                files.addAll(collectAllCacheFiles(file))
            }
        }
        return files
    }

    /**
     * 计算文件总大小
     */
    private fun calculateTotalSize(files: List<File>): Long {
        return files.sumOf { it.length() }
    }

    /**
     * 删除最旧的文件，直到达到目标大小
     */
    private fun deleteOldestFiles(files: List<File>, needToDeleteSize: Long) {
        val currentTime = System.currentTimeMillis()

        // 按最后修改时间排序（最旧的在前）
        val sortedFiles = files.sortedBy { it.lastModified() }

        var deletedSize = 0L
        for (file in sortedFiles) {
            if (deletedSize >= needToDeleteSize) break

            // 跳过最近 5 分钟内创建的文件（防止删除正在使用的文件）
            val fileAge = currentTime - file.lastModified()
            if (fileAge < RECENT_FILE_THRESHOLD_MS) continue

            try {
                val fileSize = file.length()
                if (file.delete()) {
                    deletedSize += fileSize
                    android.util.Log.d(TAG, "Deleted old cache file: ${file.name}, size: $fileSize")
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "Failed to delete file: ${file.name}", e)
                // 安全跳过，继续尝试删除其他文件
            }
        }

        android.util.Log.d(TAG, "Cache cleanup completed. Deleted: $deletedSize bytes")
    }
}
