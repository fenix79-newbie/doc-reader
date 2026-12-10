package my.fenix.docreader.pdf

import kotlin.math.hypot

/** Pure helpers for picking and changing marks on a page. Coordinates are normalized display space. */
object MarkEdit {
    /**
     * The topmost mark at [p] on [page]. [aspect] is page width / height, used so distances are
     * measured evenly in both directions. [slop] is a fraction of the page width.
     */
    fun hitTest(marks: List<PdfMark>, page: Int, p: NPoint, aspect: Float, slop: Float = 0.02f): PdfMark? {
        val ySlop = slop * aspect
        for (m in marks.asReversed()) {
            if (m.page != page) continue
            val hit = when (m) {
                is PdfMark.Stamp -> m.rect.contains(p, slop / 2)
                is PdfMark.Note -> NRect(m.at.x, m.at.y, m.at.x + 0.05f, m.at.y + 0.05f * aspect).contains(p, slop)
                is PdfMark.Markup -> m.rects.any { NRect(it.left, it.top - ySlop / 2, it.right, it.bottom + ySlop / 2).contains(p) }
                is PdfMark.Ink -> m.strokes.any { s -> nearStroke(s, p, aspect, slop + m.width) }
            }
            if (hit) return m
        }
        return null
    }

    private fun nearStroke(points: List<NPoint>, p: NPoint, aspect: Float, slop: Float): Boolean {
        if (points.isEmpty()) return false
        if (points.size == 1) return dist(points[0], p, aspect) <= slop
        for (i in 0 until points.size - 1) {
            if (segmentDistance(points[i], points[i + 1], p, aspect) <= slop) return true
        }
        return false
    }

    private fun dist(a: NPoint, b: NPoint, aspect: Float): Float = hypot(a.x - b.x, (a.y - b.y) / aspect)

    private fun segmentDistance(a: NPoint, b: NPoint, p: NPoint, aspect: Float): Float {
        val ax = a.x; val ay = a.y / aspect
        val bx = b.x; val by = b.y / aspect
        val px = p.x; val py = p.y / aspect
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** Moves a rectangle by a delta, keeping it on the page. */
    fun move(r: NRect, dx: Float, dy: Float): NRect {
        val nx = (r.left + dx).coerceIn(0f, 1f - r.width)
        val ny = (r.top + dy).coerceIn(0f, 1f - r.height)
        return NRect(nx, ny, nx + r.width, ny + r.height)
    }

    /**
     * Resizes from the bottom-right corner to [corner], keeping the picture's shape.
     * [imageAspect] is the stamp picture's width / height; [pageAspect] is the page's.
     */
    fun resize(r: NRect, corner: NPoint, imageAspect: Float, pageAspect: Float, minWidth: Float = 0.04f): NRect {
        val maxW = 1f - r.left
        var w = (corner.x - r.left).coerceIn(minWidth, maxW)
        // Normalized height for the same picture shape: h = w * pageAspect / imageAspect.
        var h = w * pageAspect / imageAspect
        if (r.top + h > 1f) {
            h = 1f - r.top
            w = h * imageAspect / pageAspect
        }
        return NRect(r.left, r.top, r.left + w, r.top + h)
    }

    /** A centered rectangle for a new stamp of [widthFraction] of the page width. */
    fun placeCentered(center: NPoint, widthFraction: Float, imageAspect: Float, pageAspect: Float): NRect {
        val w = widthFraction.coerceIn(0.05f, 0.95f)
        val h = (w * pageAspect / imageAspect).coerceAtMost(0.9f)
        val left = (center.x - w / 2).coerceIn(0f, 1f - w)
        val top = (center.y - h / 2).coerceIn(0f, 1f - h)
        return NRect(left, top, left + w, top + h)
    }
}
