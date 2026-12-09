package com.daybook.journal.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.daybook.journal.domain.model.JournalImage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 图片落地：压缩、写私有目录、读回、删除。
 *
 * 策略（隐私 + 体积）：
 *   · 长边压到 2048，JPEG 质量 85 —— 手机屏幕上肉眼无损，体积只有原图零头
 *   · 另存一张 256px 缩略图，供列表与桌面组件使用，避免滚动时解码大图
 *   · **不保留原图**：日记不需要印刷级素材，省下一半以上空间
 *   · 全部写在 `filesDir/images`，任何其他 App 读不到
 */
@Singleton
class ImageStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    private val imagesDir: File
        get() = File(context.filesDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    fun fileOf(image: JournalImage): File = File(imagesDir, image.fileName)

    fun thumbFileOf(image: JournalImage): File = File(imagesDir, image.thumbName)

    /**
     * 把外部 Uri 导入成私有目录里的压缩图 + 缩略图。
     * 任何一步失败都返回 null（调用方显示「图片导入失败」占位，而不是崩溃）。
     */
    suspend fun importFrom(
        uri: Uri,
        maxDimension: Int = MAX_DIMENSION,
        quality: Int = JPEG_QUALITY,
    ): JournalImage? = withContext(Dispatchers.IO) {
        runCatching {
            // 一次性读进内存：Uri 流往往只能打开一次，后面还要用它读 EXIF
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()?.let { importFromBytes(it, maxDimension, quality) }
    }

    /**
     * 从内存字节导入。导入 ZIP 时用这条 —— 解出来的图片是字节流，没有 Uri。
     *
     * 和 [importFrom] 走完全相同的压缩与缩略图流程，所以导入进来的图片
     * 与相册选的图片在磁盘上长得一模一样。
     */
    suspend fun importFromBytes(
        bytes: ByteArray,
        maxDimension: Int = MAX_DIMENSION,
        quality: Int = JPEG_QUALITY,
    ): JournalImage? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            val options = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: return@runCatching null

            val oriented = applyExifRotation(bytes, decoded)
            val scaled = scaleDown(oriented, maxDimension)

            val id = UUID.randomUUID().toString()
            val fileName = "$id.jpg"
            val thumbName = "${id}_thumb.jpg"

            writeJpeg(scaled, File(imagesDir, fileName), quality)
            writeJpeg(scaleDown(scaled, THUMB_DIMENSION), File(imagesDir, thumbName), THUMB_QUALITY)

            val totalBytes = File(imagesDir, fileName).length() + File(imagesDir, thumbName).length()
            JournalImage(
                id = id,
                fileName = fileName,
                thumbName = thumbName,
                width = scaled.width,
                height = scaled.height,
                sizeBytes = totalBytes,
                createdAt = System.currentTimeMillis(),
            )
        }.getOrNull()
    }

    /** 删除图片本体与缩略图。文件不存在也算成功。 */
    suspend fun delete(image: JournalImage) = withContext(Dispatchers.IO) {
        fileOf(image).delete()
        thumbFileOf(image).delete()
    }

    /** 当前图片目录占用（含缩略图）。 */
    fun totalBytes(): Long =
        imagesDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    // ---------- 内部工具 ----------

    private fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        var longest = max(width, height)
        while (longest / 2 >= maxDimension) {
            longest /= 2
            sample *= 2
        }
        return sample
    }

    private fun scaleDown(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / longest
        val target = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).roundToInt().coerceAtLeast(1),
            (bitmap.height * ratio).roundToInt().coerceAtLeast(1),
            true,
        )
        if (target != bitmap) bitmap.recycle()
        return target
    }

    /** 手机竖拍的照片常带 EXIF 旋转标记，BitmapFactory 不会自动应用。 */
    private fun applyExifRotation(bytes: ByteArray, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }

    private fun writeJpeg(bitmap: Bitmap, target: File, quality: Int) {
        FileOutputStream(target).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
    }

    companion object {
        private const val DIR_NAME = "images"
        const val MAX_DIMENSION = 2048
        const val THUMB_DIMENSION = 256
        private const val JPEG_QUALITY = 85
        private const val THUMB_QUALITY = 80
    }
}
