package my.fenix.docreader.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri

/** Decodes photos (honouring EXIF orientation) and applies a [PhotoEdit]. */
object PhotoBitmaps {
    fun exifRotation(context: Context, uri: Uri): Int = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    }.getOrDefault(0)

    fun exifRotation(file: java.io.File): Int = runCatching {
        when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)

    /** Stored (not yet upright) pixel size of a picture file, or null. */
    fun bounds(file: java.io.File): IntArray? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        return if (o.outWidth > 0 && o.outHeight > 0) intArrayOf(o.outWidth, o.outHeight) else null
    }

    /** A small upright preview with its longer side at least [maxSide]/2 and at most about [maxSide]. */
    fun preview(file: java.io.File, exif: Int, maxSide: Int): Bitmap? {
        val b = bounds(file) ?: return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = PhotoMath.sampleSize(b[0], b[1], maxSide)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        return if (exif == 0) raw else rotate(raw, exif)
    }

    /** Full-quality decode for the PDF, capped at A4 resolution (see [PhotoMath.exportPlan]); edits applied. */
    fun forExport(file: java.io.File, exif: Int, edit: PhotoEdit): Bitmap? {
        val b = bounds(file) ?: return null
        val upW = if (exif % 180 != 0) b[1] else b[0]
        val upH = if (exif % 180 != 0) b[0] else b[1]
        val plan = PhotoMath.exportPlan(upW, upH, edit)
        val opts = BitmapFactory.Options().apply { inSampleSize = plan.sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        if (plan.scale < 0.98f) {
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * plan.scale).toInt().coerceAtLeast(1), (bmp.height * plan.scale).toInt().coerceAtLeast(1), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        bmp = rotate(bmp, (exif + edit.rotation) % 360)
        return flatten(apply(bmp, edit.copy(rotation = 0)))
    }

    /** Photos are opaque: put transparent pixels on white so the PDF stores a small JPEG, not a lossless image. */
    fun flatten(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(src, 0f, 0f, null) }
        out.setHasAlpha(false)
        src.recycle()
        return out
    }

    /** Decodes [uri] with its longer side near [maxSide], already turned upright by EXIF. */
    fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = PhotoMath.sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val exif = exifRotation(context, uri)
        return if (exif == 0) raw else rotate(raw, exif)
    }

    fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return src
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (out !== src) src.recycle()
        return out
    }

    /** Rotation, crop, then colour. Recycles [src] when a new bitmap is made. */
    fun apply(src: Bitmap, e: PhotoEdit): Bitmap {
        var bmp = rotate(src, e.rotation)
        if (e.hasCrop) {
            val r = PhotoMath.cropRect(bmp.width, bmp.height, e)
            val cropped = Bitmap.createBitmap(bmp, r[0], r[1], r[2] - r[0], r[3] - r[1])
            if (cropped !== bmp) bmp.recycle()
            bmp = cropped
        }
        val out = if (e.hasColor) colored(bmp, e) else bmp
        // Photos are opaque; without this an ARGB copy would be stored losslessly (much larger).
        if (out.isMutable) out.setHasAlpha(false)
        return out
    }

    fun colored(src: Bitmap, e: PhotoEdit, recycle: Boolean = true): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(PhotoMath.colorMatrix(e))) }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        if (recycle) src.recycle()
        return out
    }
}
