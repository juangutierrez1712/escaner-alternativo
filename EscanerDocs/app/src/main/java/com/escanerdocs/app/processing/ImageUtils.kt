package com.escanerdocs.app.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ImageUtils {

    /** Lado máximo con el que se guardan las fotos originales. */
    const val ORIGINAL_MAX_SIDE = 3200

    /**
     * Copia una imagen (de la galería o de la cámara), la endereza según su EXIF,
     * la reduce si es enorme y la guarda como JPEG en [dest].
     */
    fun normalizeInto(context: Context, uri: Uri, dest: File): Boolean {
        val orientation = context.contentResolver.openInputStream(uri)?.use { readExifOrientation(it) }
            ?: ExifInterface.ORIENTATION_NORMAL
        val bitmap = decodeSampled(maxSide = ORIGINAL_MAX_SIDE) { context.contentResolver.openInputStream(uri) }
            ?: return false
        val rotated = applyExifOrientation(bitmap, orientation)
        saveJpeg(rotated, dest, 95)
        if (rotated !== bitmap) bitmap.recycle()
        rotated.recycle()
        return true
    }

    fun normalizeInto(source: File, dest: File): Boolean {
        val orientation = source.inputStream().use { readExifOrientation(it) }
        val bitmap = decodeSampled(maxSide = ORIGINAL_MAX_SIDE) { source.inputStream() } ?: return false
        val rotated = applyExifOrientation(bitmap, orientation)
        saveJpeg(rotated, dest, 95)
        if (rotated !== bitmap) bitmap.recycle()
        rotated.recycle()
        return true
    }

    private fun readExifOrientation(stream: InputStream): Int = try {
        ExifInterface(stream).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    } catch (e: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** Decodifica una imagen limitando su lado mayor a [maxSide] píxeles (aprox.). */
    fun decodeSampled(maxSide: Int, open: () -> InputStream?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Con inJustDecodeBounds, decodeStream devuelve null a propósito: solo leemos medidas.
        val boundsStream = open() ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = open()?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        return scaleDownIfNeeded(decoded, maxSide)
    }

    fun decodeFile(file: File, maxSide: Int): Bitmap? =
        if (!file.exists()) null else decodeSampled(maxSide) { file.inputStream() }

    /** Reduce el bitmap para que su lado mayor no supere [maxSide]. Recicla el original si cambia. */
    fun scaleDownIfNeeded(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).roundToInt().coerceAtLeast(1),
            (bitmap.height * ratio).roundToInt().coerceAtLeast(1),
            true
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        val d = ((degrees % 360) + 360) % 360
        if (d == 0) return bitmap
        val m = Matrix().apply { postRotate(d.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    fun saveJpeg(bitmap: Bitmap, file: File, quality: Int) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
    }

    fun savePng(bitmap: Bitmap, file: File) {
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
