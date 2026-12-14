package com.peaks.tracker.data.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Strips EXIF (GPS location, device, timestamps) from a photo on the client
 * before upload, by decoding and re-encoding the pixels. The server also
 * re-encodes, but the original metadata should never leave the device.
 *
 * EXIF orientation is applied to the pixels first so the uploaded photo is
 * not sideways. Returns null when the bytes cannot be decoded as an image;
 * callers must refuse the upload instead of sending the original.
 */
object PhotoSanitizer {

    private const val MAX_DIMENSION = 2560
    private const val JPEG_QUALITY = 90

    data class Sanitized(val bytes: ByteArray, val filename: String, val mime: String)

    fun sanitize(imageBytes: ByteArray, filename: String): Sanitized? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_DIMENSION) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, opts)
            ?: return null

        val oriented = applyExifOrientation(decoded, imageBytes)
        val isPng = filename.endsWith(".png", ignoreCase = true)
        val out = ByteArrayOutputStream()
        val ok = if (isPng) {
            oriented.compress(Bitmap.CompressFormat.PNG, 100, out)
        } else {
            oriented.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }
        if (oriented !== decoded) oriented.recycle()
        decoded.recycle()
        if (!ok || out.size() == 0) return null

        val base = filename.substringBeforeLast('.', filename).ifBlank { "photo" }
        return if (isPng) {
            Sanitized(out.toByteArray(), "$base.png", "image/png")
        } else {
            Sanitized(out.toByteArray(), "$base.jpg", "image/jpeg")
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, original: ByteArray): Bitmap {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(original))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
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
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }
}
