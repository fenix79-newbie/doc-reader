package my.fenix.docreader.photo

import kotlin.math.max
import kotlin.math.min

/** A simple filter for photographed documents. */
enum class PhotoFilter(val label: String) {
    NONE("原图"),
    ENHANCE("文档增强"),
    GRAY("灰度"),
    BW("黑白"),
}

/**
 * Edits applied to one photo before it becomes a PDF page. Crop is normalised (0..1) and
 * measured on the image after [rotation]. Brightness is -1..1, contrast 0.5..2.
 */
data class PhotoEdit(
    val rotation: Int = 0,
    val cropL: Float = 0f,
    val cropT: Float = 0f,
    val cropR: Float = 1f,
    val cropB: Float = 1f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val filter: PhotoFilter = PhotoFilter.NONE,
) {
    val hasCrop: Boolean get() = cropL > 0.001f || cropT > 0.001f || cropR < 0.999f || cropB < 0.999f
    val hasColor: Boolean get() = filter != PhotoFilter.NONE || brightness != 0f || contrast != 1f

    fun rotated(delta: Int): PhotoEdit {
        val r = ((rotation + delta) % 360 + 360) % 360
        // Keep the crop on the same part of the picture.
        val (l, t, rr, b) = if ((delta % 360 + 360) % 360 == 90) {
            listOf(1 - cropB, cropL, 1 - cropT, cropR)
        } else if ((delta % 360 + 360) % 360 == 270) {
            listOf(cropT, 1 - cropR, cropB, 1 - cropL)
        } else if ((delta % 360 + 360) % 360 == 180) {
            listOf(1 - cropR, 1 - cropB, 1 - cropL, 1 - cropT)
        } else listOf(cropL, cropT, cropR, cropB)
        return copy(rotation = r, cropL = l, cropT = t, cropR = rr, cropB = b)
    }
}

/** How to decode a photo for the PDF: file sample size, then a scale to reach the target size. */
data class ExportPlan(val sample: Int, val scale: Float, val outLong: Int)

object PhotoMath {
    /** Long side, in pixels, of a photo page in the PDF: A4 at about 210 dpi. */
    const val EXPORT_LONG_SIDE = 2480
    /** Never decode more than this many pixels on the long side, even for a tight crop of a 50 MP photo. */
    const val MAX_DECODE_LONG = 4096

    /**
     * Plans the export decode of an upright [w]×[h] photo: the part left after [e]'s rotation and crop should
     * have at most [cap] pixels on its long side, and the decoded full image at most [MAX_DECODE_LONG].
     */
    fun exportPlan(w: Int, h: Int, e: PhotoEdit, cap: Int = EXPORT_LONG_SIDE): ExportPlan {
        val turned = e.rotation % 180 != 0
        val rw = (if (turned) h else w).toFloat()
        val rh = (if (turned) w else h).toFloat()
        val cropLong = maxOf((kotlin.math.abs(e.cropR - e.cropL)) * rw, (kotlin.math.abs(e.cropB - e.cropT)) * rh).coerceAtLeast(1f)
        var s = minOf(1f, cap / cropLong)
        s = minOf(s, MAX_DECODE_LONG / maxOf(rw, rh))
        var sample = 1
        while (1f / (sample * 2) >= s) sample *= 2
        while (maxOf(rw, rh) / sample > MAX_DECODE_LONG) sample *= 2
        val scale = (s * sample).coerceAtMost(1f)
        return ExportPlan(sample, scale, (cropLong * s).toInt())
    }

    const val MIN_CROP = 0.05f

    /** Crop rectangle in pixels (left, top, right, bottom) on a w×h image that is already rotated. */
    fun cropRect(w: Int, h: Int, e: PhotoEdit): IntArray {
        val l = (min(e.cropL, e.cropR).coerceIn(0f, 1f) * w).toInt()
        val t = (min(e.cropT, e.cropB).coerceIn(0f, 1f) * h).toInt()
        var r = (max(e.cropL, e.cropR).coerceIn(0f, 1f) * w).toInt()
        var b = (max(e.cropT, e.cropB).coerceIn(0f, 1f) * h).toInt()
        if (r - l < 1) r = min(w, l + 1)
        if (b - t < 1) b = min(h, t + 1)
        return intArrayOf(l, t, r, b)
    }

    /** Clamps a normalised crop so it stays inside the image and at least [MIN_CROP] wide/high. */
    fun clampCrop(l: Float, t: Float, r: Float, b: Float): FloatArray {
        var nl = l.coerceIn(0f, 1f - MIN_CROP)
        var nt = t.coerceIn(0f, 1f - MIN_CROP)
        var nr = r.coerceIn(MIN_CROP, 1f)
        var nb = b.coerceIn(MIN_CROP, 1f)
        if (nr - nl < MIN_CROP) { if (nl + MIN_CROP <= 1f) nr = nl + MIN_CROP else nl = nr - MIN_CROP }
        if (nb - nt < MIN_CROP) { if (nt + MIN_CROP <= 1f) nb = nt + MIN_CROP else nt = nb - MIN_CROP }
        return floatArrayOf(nl, nt, nr, nb)
    }

    /** A 4×5 android ColorMatrix array for the edit's filter, brightness and contrast. */
    fun colorMatrix(e: PhotoEdit): FloatArray {
        val sat = when (e.filter) {
            PhotoFilter.GRAY, PhotoFilter.BW -> 0f
            PhotoFilter.ENHANCE -> 0.9f
            PhotoFilter.NONE -> 1f
        }
        val c = e.contrast.coerceIn(0.3f, 3f) * when (e.filter) {
            PhotoFilter.ENHANCE -> 1.35f
            PhotoFilter.BW -> 2.6f
            else -> 1f
        }
        val extra = when (e.filter) {
            PhotoFilter.ENHANCE -> 18f
            PhotoFilter.BW -> 28f
            else -> 0f
        }
        val t = 128f * (1f - c) + e.brightness.coerceIn(-1f, 1f) * 128f + extra
        // Saturation matrix (luma weights from android.graphics.ColorMatrix.setSaturation).
        val inv = 1f - sat
        val rw = 0.213f * inv
        val gw = 0.715f * inv
        val bw = 0.072f * inv
        val s = arrayOf(
            floatArrayOf(rw + sat, gw, bw),
            floatArrayOf(rw, gw + sat, bw),
            floatArrayOf(rw, gw, bw + sat),
        )
        val m = FloatArray(20)
        for (row in 0..2) {
            m[row * 5] = c * s[row][0]
            m[row * 5 + 1] = c * s[row][1]
            m[row * 5 + 2] = c * s[row][2]
            m[row * 5 + 3] = 0f
            m[row * 5 + 4] = t
        }
        m[18] = 1f
        return m
    }

    /** Applies a 4×5 matrix to one RGB colour (for tests). */
    fun applyTo(m: FloatArray, r: Int, g: Int, b: Int): IntArray = IntArray(3) { row ->
        (m[row * 5] * r + m[row * 5 + 1] * g + m[row * 5 + 2] * b + m[row * 5 + 4]).toInt().coerceIn(0, 255)
    }

    /** Sample size so the decoded image's longer side is at most [maxSide]. */
    fun sampleSize(w: Int, h: Int, maxSide: Int): Int {
        var s = 1
        while (max(w, h) / (s * 2) >= maxSide) s *= 2
        return s
    }
}
