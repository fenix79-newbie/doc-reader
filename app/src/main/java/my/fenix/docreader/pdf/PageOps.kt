package my.fenix.docreader.pdf

import android.graphics.Bitmap
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import java.io.File

/** One page of the result: which source page, and how much to turn it (multiples of 90, clockwise). */
data class PageEdit(val index: Int, val rotate: Int = 0)

/**
 * Page management with PdfBox: rearrange (delete, reorder, rotate, extract), merge and split. Inputs are
 * never modified; results go to new files. Passwords are only used in memory.
 */
object PageOps {
    private fun memory(): MemoryUsageSetting = MemoryUsageSetting.setupMixed(48L * 1024 * 1024)

    fun load(file: File, password: String?): PDDocument = PDDocument.load(file, password ?: "", memory())

    fun pageCount(file: File, password: String?): Int = load(file, password).use { it.numberOfPages }

    /**
     * Writes a copy with exactly [pages] in that order (indices into the source, 0-based), each turned
     * by its extra rotation. Form fields, links and bookmarks of kept pages stay. An encrypted source
     * stays encrypted with the same password unless [removePassword].
     */
    fun rearrange(source: File, password: String?, pages: List<PageEdit>, out: File, removePassword: Boolean = false) {
        require(pages.isNotEmpty()) { "至少要保留一页。" }
        load(source, password).use { doc ->
            val all = (0 until doc.numberOfPages).map { doc.getPage(it) }
            require(pages.all { it.index in all.indices }) { "页码超出范围。" }
            val seen = HashSet<Int>()
            val chosen = pages.map { e ->
                val p = all[e.index]
                // The same page twice would share one object; give the second a copy of the dictionary.
                val page = if (seen.add(e.index)) p else PDPage(com.tom_roush.pdfbox.cos.COSDictionary(p.cosObject))
                page.rotation = norm(page.rotation + e.rotate)
                page
            }
            val tree = doc.pages
            while (tree.count > 0) tree.remove(tree.count - 1)
            for (p in chosen) tree.add(p)
            finish(doc, password, removePassword)
            doc.save(out)
        }
    }

    /** Joins [sources] (file and its password, if any) in order into [out]. The result has no password. */
    fun merge(sources: List<Pair<File, String?>>, out: File) {
        require(sources.size >= 2) { "至少选择两个 PDF。" }
        val opened = ArrayList<PDDocument>()
        try {
            val dst = load(sources[0].first, sources[0].second)
            opened.add(dst)
            dst.isAllSecurityToBeRemoved = true
            val util = PDFMergerUtility()
            for ((f, pw) in sources.drop(1)) {
                val src = load(f, pw)
                opened.add(src)
                util.appendDocument(dst, src)
            }
            dst.save(out)
        } finally {
            opened.forEach { runCatching { it.close() } }
        }
    }

    /** Writes one file per range (0-based, inclusive) next to each other in [outDir]. Returns them in order. */
    fun split(source: File, password: String?, ranges: List<IntRange>, outDir: File, baseName: String, removePassword: Boolean = false): List<File> {
        val out = ArrayList<File>()
        for ((k, r) in ranges.withIndex()) {
            val f = File(outDir, baseName + "-" + (k + 1) + ".pdf")
            rearrange(source, password, r.map { PageEdit(it) }, f, removePassword)
            out.add(f)
        }
        return out
    }

    /**
     * Parses page ranges typed by a person: "1-3, 5, 8-" (1-based, inclusive, "8-" means to the end).
     * Returns 0-based ranges, or null when the text is not valid for [pageCount] pages.
     */
    fun parseRanges(text: String, pageCount: Int): List<IntRange>? {
        val parts = text.replace('，', ',').replace('、', ',').replace('－', '-').replace('—', '-').replace('~', '-')
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val out = ArrayList<IntRange>()
        for (p in parts) {
            val m = Regex("^(\\d+)?\\s*(-)?\\s*(\\d+)?$").matchEntire(p) ?: return null
            val a = m.groupValues[1].toIntOrNull()
            val dash = m.groupValues[2].isNotEmpty()
            val b = m.groupValues[3].toIntOrNull()
            val from = a ?: if (dash) 1 else return null
            val to = if (dash) b ?: pageCount else from
            if (from < 1 || to > pageCount || from > to) return null
            out.add((from - 1)..(to - 1))
        }
        return out
    }

    /** Ranges of [every] pages: 1-every, every+1-2*every, ... */
    fun chunks(pageCount: Int, every: Int): List<IntRange> {
        require(every >= 1)
        return (0 until pageCount step every).map { it..minOf(it + every - 1, pageCount - 1) }
    }

    fun norm(deg: Int): Int = ((deg % 360) + 360) % 360

    private fun finish(doc: PDDocument, password: String?, removePassword: Boolean) {
        if (!doc.isEncrypted) return
        if (removePassword || password.isNullOrEmpty()) {
            doc.isAllSecurityToBeRemoved = true
        } else {
            doc.isAllSecurityToBeRemoved = true
            PdfCrypto.protect(doc, password)
        }
    }
}

/** Adding and removing PDF open passwords. AES-256; passwords are never written anywhere but the PDF itself. */
object PdfCrypto {
    fun protect(doc: PDDocument, password: String) {
        require(password.isNotEmpty()) { "密码不能为空。" }
        val policy = StandardProtectionPolicy(password, password, AccessPermission())
        policy.encryptionKeyLength = 256
        doc.protect(policy)
    }

    /** Copy of [source] that needs [newPassword] to open (AES-256). [currentPassword] opens the source if it already has one. */
    fun addPassword(source: File, currentPassword: String?, newPassword: String, out: File) {
        PageOps.load(source, currentPassword).use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            protect(doc, newPassword)
            doc.save(out)
        }
    }

    /** Copy of an encrypted [source] without any password. Throws InvalidPasswordException for a wrong one. */
    fun removePassword(source: File, password: String, out: File) {
        PageOps.load(source, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(out)
        }
    }

    fun isEncrypted(file: File): Boolean = try {
        PDDocument.load(file, "", MemoryUsageSetting.setupTempFileOnly()).use { it.isEncrypted }
    } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
        true
    }
}

enum class PhotoPageSize(val label: String) { A4("A4（自动横竖）"), A4_PORTRAIT("A4 竖向"), FIT("按图片大小") }

/** Builds a PDF with one picture per page. */
object ImagesToPdf {
    const val A4_W = 595.28f
    const val A4_H = 841.89f

    /** Where the picture goes on the page: page size and the picture's rectangle (points, PDF origin bottom-left). */
    data class Placement(val pageW: Float, val pageH: Float, val x: Float, val y: Float, val w: Float, val h: Float)

    fun place(imgW: Int, imgH: Int, size: PhotoPageSize, marginPt: Float): Placement {
        val iw = imgW.coerceAtLeast(1).toFloat()
        val ih = imgH.coerceAtLeast(1).toFloat()
        if (size == PhotoPageSize.FIT) {
            // About 150 dpi, at most A4-ish long side, so a phone photo is not a 2-metre page.
            var w = iw * 72f / 150f
            var h = ih * 72f / 150f
            val k = minOf(1f, 1190f / maxOf(w, h))
            w *= k; h *= k
            return Placement(w + 2 * marginPt, h + 2 * marginPt, marginPt, marginPt, w, h)
        }
        val landscape = size == PhotoPageSize.A4 && iw > ih
        val pw = if (landscape) A4_H else A4_W
        val ph = if (landscape) A4_W else A4_H
        val aw = pw - 2 * marginPt
        val ah = ph - 2 * marginPt
        val k = minOf(aw / iw, ah / ih)
        val w = iw * k
        val h = ih * k
        return Placement(pw, ph, (pw - w) / 2f, (ph - h) / 2f, w, h)
    }

    /** [count] pictures, fetched one at a time by [bitmapAt] so only one is in memory. */
    fun build(count: Int, bitmapAt: (Int) -> Bitmap, size: PhotoPageSize, marginPt: Float, jpegQuality: Float, out: File) {
        require(count > 0) { "请至少选择一张图片。" }
        PDDocument(MemoryUsageSetting.setupMixed(48L * 1024 * 1024)).use { doc ->
            for (i in 0 until count) {
                val bmp = bitmapAt(i)
                val pl = place(bmp.width, bmp.height, size, marginPt)
                val page = PDPage(PDRectangle(pl.pageW, pl.pageH))
                doc.addPage(page)
                val image = if (bmp.hasAlpha()) LosslessFactory.createFromImage(doc, bmp) else JPEGFactory.createFromImage(doc, bmp, jpegQuality)
                PDPageContentStream(doc, page).use { cs -> cs.drawImage(image, pl.x, pl.y, pl.w, pl.h) }
                bmp.recycle()
            }
            doc.save(out)
        }
    }
}
