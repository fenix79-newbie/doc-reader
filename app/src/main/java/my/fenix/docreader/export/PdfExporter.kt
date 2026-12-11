package my.fenix.docreader.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import java.io.File

/**
 * Lays out [ExBlock]s on A4 pages with Android's own PDF writer. Text uses the system fonts, so
 * Chinese, Japanese and Korean come out right; the PDF embeds subsets of the fonts used.
 */
class PdfExporter(private val imageLoader: (String) -> Bitmap?) {
    private val pageW = 595
    private val pageH = 842
    private val margin = 54f
    private val contentW get() = pageW - 2 * margin
    private val bodySize = 11f

    private lateinit var pdf: PdfDocument
    private var page: PdfDocument.Page? = null
    private var y = 0f
    private var pageNo = 0

    fun export(blocks: List<ExBlock>, out: File, onProgress: (Int) -> Unit = {}) {
        pdf = PdfDocument()
        try {
            newPage()
            for ((i, b) in blocks.withIndex()) {
                when (b) {
                    is ExBlock.Para -> para(b)
                    is ExBlock.Image -> image(b)
                    is ExBlock.Table -> table(b)
                    ExBlock.Rule -> rule()
                    ExBlock.PageBreak -> if (y > margin + 1f) newPage()
                }
                if (i % 50 == 0) onProgress(i * 100 / blocks.size.coerceAtLeast(1))
            }
            finishPage()
            out.outputStream().use { pdf.writeTo(it) }
        } finally {
            pdf.close()
        }
    }

    private fun canvas(): Canvas = page!!.canvas

    private fun newPage() {
        finishPage()
        pageNo++
        page = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        y = margin
    }

    private fun finishPage() {
        val p = page ?: return
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = Color.GRAY; textAlign = Paint.Align.CENTER }
        p.canvas.drawText(pageNo.toString(), pageW / 2f, pageH - margin / 2f, paint)
        pdf.finishPage(p)
        page = null
    }

    private fun space(): Float = pageH - margin - y

    private fun paint(size: Float, bold: Boolean = false, mono: Boolean = false, color: Int = Color.BLACK) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = when {
            mono -> Typeface.MONOSPACE
            bold -> Typeface.DEFAULT_BOLD
            else -> Typeface.DEFAULT
        }
    }

    private fun layout(text: CharSequence, p: TextPaint, width: Float, align: Int, spacing: Float = 1.25f): StaticLayout {
        val a = when (align) { 1 -> Layout.Alignment.ALIGN_CENTER; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt().coerceAtLeast(10))
            .setAlignment(a)
            .setLineSpacing(0f, spacing)
            .setIncludePad(false)
            .build()
    }

    private fun styled(b: ExBlock.Para): CharSequence {
        if (b.spans.isEmpty()) return b.text
        val s = SpannableString(b.text)
        for (sp in b.spans) {
            val a = sp.start.coerceIn(0, b.text.length)
            val e = sp.end.coerceIn(a, b.text.length)
            if (e <= a) continue
            val style = (if (sp.bold) Typeface.BOLD else 0) or (if (sp.italic) Typeface.ITALIC else 0)
            if (style != 0) s.setSpan(StyleSpan(style), a, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (sp.mono) s.setSpan(TypefaceSpan("monospace"), a, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (sp.strike) s.setSpan(StrikethroughSpan(), a, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (sp.underline) s.setSpan(UnderlineSpan(), a, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return s
    }

    private fun para(b: ExBlock.Para) {
        if (b.text.isEmpty()) { y += bodySize * 0.6f; return }
        val size = when (b.heading) { 1 -> 20f; 2 -> 17f; 3 -> 14.5f; 4 -> 13f; 5, 6 -> 12f; else -> if (b.code) 9.5f else bodySize }
        val p = paint(size, bold = b.heading > 0, mono = b.code, color = if (b.quote) Color.rgb(90, 90, 90) else Color.BLACK)
        val indent = b.indent.coerceAtMost(8) * bodySize * 1.5f + if (b.quote) 12f else 0f
        val width = contentW - indent - if (b.code) 8f else 0f
        val l = layout(styled(b), p, width, b.align, if (b.code) 1.1f else 1.3f)
        val before = if (b.heading > 0) size * 0.8f else 0f
        if (b.heading > 0 && space() < before + l.height.toFloat().coerceAtMost(size * 4)) newPage() else y += if (y > margin) before else 0f
        val bottoms = FloatArray(l.lineCount) { l.getLineBottom(it).toFloat() }
        var line = 0
        while (line < l.lineCount) {
            val top = l.getLineTop(line).toFloat()
            val n = PageFlow.linesThatFit(bottoms, line, top, space(), mustTakeOne = y <= margin + 0.5f)
            if (n == 0) { newPage(); continue }
            val bottom = l.getLineBottom(line + n - 1).toFloat()
            val c = canvas()
            val x = margin + indent + if (b.code) 4f else 0f
            if (b.code) {
                c.drawRect(RectF(x - 4f, y - 2f, x - 4f + width + 8f, y + bottom - top + 2f), Paint().apply { color = Color.rgb(242, 242, 242) })
            }
            if (b.quote) c.drawRect(RectF(margin + indent - 10f, y, margin + indent - 7f, y + bottom - top), Paint().apply { color = Color.rgb(200, 200, 200) })
            c.save()
            c.translate(x, y - top)
            c.clipRect(0f, top, width + 1f, bottom)
            l.draw(c)
            c.restore()
            y += bottom - top
            line += n
            if (line < l.lineCount) newPage()
        }
        y += if (b.heading > 0) size * 0.4f else size * 0.55f
    }

    private fun image(b: ExBlock.Image) {
        val bmp = runCatching { imageLoader(b.key) }.getOrNull()
        if (bmp == null) {
            para(ExBlock.Para("[图片" + (if (b.caption.isNotBlank()) "：" + b.caption else "") + "]", italicAll(b.caption.length + 4)))
            return
        }
        // Pictures at ~150 dpi at most, and never wider than the text column or taller than a page.
        val natural = 72f / 150f
        val k = PageFlow.fit(bmp.width.toFloat(), bmp.height.toFloat(), contentW, pageH - 2 * margin - 20f, natural.coerceAtLeast(0.2f))
        val w = bmp.width * k
        val h = bmp.height * k
        if (h > space()) newPage()
        val x = margin + (contentW - w) / 2f
        canvas().drawBitmap(bmp, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        y += h + 6f
        if (b.caption.isNotBlank()) para(ExBlock.Para(b.caption, align = 1))
        else y += 4f
    }

    private fun italicAll(n: Int) = listOf(ExSpan(0, n, italic = true))

    private fun rule() {
        if (space() < 12f) { newPage(); return }
        y += 4f
        canvas().drawLine(margin, y, pageW - margin, y, Paint().apply { color = Color.LTGRAY; strokeWidth = 0.8f })
        y += 8f
    }

    private fun table(b: ExBlock.Table) {
        val cols = b.rows.maxOfOrNull { it.size } ?: return
        if (cols == 0) return
        // Column widths: share by content length, each at least 8% of the width.
        val weights = FloatArray(cols) { c -> b.rows.maxOfOrNull { r -> r.getOrNull(c)?.length?.coerceAtMost(40) ?: 0 }?.toFloat()?.coerceAtLeast(3f) ?: 3f }
        val sum = weights.sum()
        val widths = FloatArray(cols) { (contentW * weights[it] / sum).coerceAtLeast(contentW * 0.08f) }
        val scale = contentW / widths.sum()
        for (i in widths.indices) widths[i] *= scale
        val pad = 3f
        val border = Paint().apply { color = Color.GRAY; style = Paint.Style.STROKE; strokeWidth = 0.5f }
        for ((ri, row) in b.rows.withIndex()) {
            val bold = b.header && ri == 0
            val layouts = (0 until cols).map { c -> layout(row.getOrNull(c).orEmpty(), paint(9.5f, bold = bold), widths[c] - 2 * pad, 0, 1.15f) }
            var h = (layouts.maxOf { it.height } + 2 * pad).toFloat()
            val maxH = pageH - 2 * margin
            if (h > space()) newPage()
            h = h.coerceAtMost(maxH)
            var x = margin
            val c = canvas()
            for (ci in 0 until cols) {
                if (bold) c.drawRect(RectF(x, y, x + widths[ci], y + h), Paint().apply { color = Color.rgb(238, 238, 238) })
                c.drawRect(RectF(x, y, x + widths[ci], y + h), border)
                c.save()
                c.clipRect(x, y, x + widths[ci], y + h)
                c.translate(x + pad, y + pad)
                layouts[ci].draw(c)
                c.restore()
                x += widths[ci]
            }
            y += h
        }
        y += 8f
    }
}
