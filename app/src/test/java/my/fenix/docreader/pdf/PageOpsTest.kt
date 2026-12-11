package my.fenix.docreader.pdf

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageOpsTest {
    private lateinit var dir: File
    private val fontFile = File("src/main/assets/fonts/NotoSansSC-Subset.ttf")

    @Before fun setUp() {
        PDFBoxResourceLoader.init(ApplicationProvider.getApplicationContext())
        dir = File(System.getProperty("java.io.tmpdir"), "pageops-" + System.nanoTime()).apply { mkdirs() }
        CjkFont.source = CjkFontSource { fontFile.inputStream() }
    }

    /** A PDF whose page i shows the text "P<i+1>" (and a tag), so order can be checked by text. */
    private fun numbered(n: Int, tag: String = "", password: String? = null): File {
        val f = File(dir, "n" + n + tag + System.nanoTime() + ".pdf")
        PDDocument().use { doc ->
            repeat(n) { i ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText(); cs.setFont(PDType1Font.HELVETICA, 20f); cs.newLineAtOffset(50f, 700f)
                    cs.showText("P" + (i + 1) + tag); cs.endText()
                }
            }
            if (password != null) PdfCrypto.protect(doc, password)
            doc.save(f)
        }
        return f
    }

    private fun texts(f: File, password: String? = null): List<String> = PageOps.load(f, password).use { doc ->
        (1..doc.numberOfPages).map { p -> PDFTextStripper().apply { startPage = p; endPage = p }.getText(doc).replace(Regex("\\s"), "") }
    }

    @Test fun deleteReorderRotate() {
        val src = numbered(5)
        val out = File(dir, "r.pdf")
        PageOps.rearrange(src, null, listOf(PageEdit(4), PageEdit(0, 90), PageEdit(2, -90)), out)
        assertEquals(listOf("P5", "P1", "P3"), texts(out))
        PDDocument.load(out).use { assertEquals(listOf(0, 90, 270), (0 until 3).map { i -> it.getPage(i).rotation }) }
        assertEquals(5, PageOps.pageCount(src, null)) // source untouched
    }

    @Test fun extractKeepsFormFields() {
        val src = File(dir, "form.pdf")
        PDDocument().use { doc ->
            repeat(3) { doc.addPage(PDPage(PDRectangle.A4)) }
            val acro = PDAcroForm(doc); doc.documentCatalog.acroForm = acro
            acro.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            acro.defaultAppearance = "/Helv 10 Tf 0 g"
            val field = PDTextField(acro); field.partialName = "name"; acro.fields.add(field)
            val w = field.widgets[0]; w.rectangle = PDRectangle(50f, 700f, 200f, 20f); w.page = doc.getPage(1); doc.getPage(1).annotations.add(w)
            doc.save(src)
        }
        val out = File(dir, "x.pdf")
        PageOps.rearrange(src, null, listOf(PageEdit(1)), out)
        PDDocument.load(out).use {
            assertEquals(1, it.numberOfPages)
            assertTrue(it.documentCatalog.acroForm.getField("name") != null)
            assertTrue(it.getPage(0).annotations.any { a -> a.subtype == "Widget" })
        }
    }

    @Test fun mergeAndSplit() {
        val a = numbered(2, "a")
        val b = numbered(3, "b", password = "pw")
        val merged = File(dir, "m.pdf")
        PageOps.merge(listOf(a to null, b to "pw"), merged)
        assertEquals(listOf("P1a", "P2a", "P1b", "P2b", "P3b"), texts(merged))
        PDDocument.load(merged).use { assertFalse(it.isEncrypted) }
        val parts = PageOps.split(merged, null, PageOps.parseRanges("1-2, 3, 4-", 5)!!, dir, "part")
        assertEquals(listOf(listOf("P1a", "P2a"), listOf("P1b"), listOf("P2b", "P3b")), parts.map { texts(it) })
        assertEquals(listOf(0..1, 2..3, 4..4), PageOps.chunks(5, 2))
    }

    @Test fun rangeParsing() {
        assertEquals(listOf(0..2, 4..4, 7..9), PageOps.parseRanges("1-3，5、8-", 10))
        assertEquals(listOf(0..1), PageOps.parseRanges(" -2 ", 10))
        assertNull(PageOps.parseRanges("0-3", 10))
        assertNull(PageOps.parseRanges("3-1", 10))
        assertNull(PageOps.parseRanges("11", 10))
        assertNull(PageOps.parseRanges("a", 10))
        assertNull(PageOps.parseRanges("", 10))
    }

    @Test fun encryptionRoundTrip() {
        val plain = numbered(2)
        val locked = File(dir, "locked.pdf")
        PdfCrypto.addPassword(plain, null, "秘密123", locked)
        assertTrue(PdfCrypto.isEncrypted(locked))
        try { PDDocument.load(locked).close(); fail("needs password") } catch (e: InvalidPasswordException) { }
        PDDocument.load(locked, "秘密123").use {
            assertTrue(it.isEncrypted)
            assertEquals(256, it.encryption.length)
        }
        assertEquals(listOf("P1", "P2"), texts(locked, "秘密123"))
        val open = File(dir, "open.pdf")
        try { PdfCrypto.removePassword(locked, "wrong", open); fail() } catch (e: InvalidPasswordException) { }
        PdfCrypto.removePassword(locked, "秘密123", open)
        assertFalse(PdfCrypto.isEncrypted(open))
        assertEquals(listOf("P1", "P2"), texts(open))
        // Page edits keep the password.
        val edited = File(dir, "edited.pdf")
        PageOps.rearrange(locked, "秘密123", listOf(PageEdit(1)), edited)
        assertTrue(PdfCrypto.isEncrypted(edited))
        assertEquals(listOf("P2"), texts(edited, "秘密123"))
    }

    @Test fun chineseFormValuesStayEditable() {
        val src = File(dir, "cjk-src.pdf")
        PDDocument().use { doc ->
            doc.addPage(PDPage(PDRectangle.A4))
            val acro = PDAcroForm(doc); doc.documentCatalog.acroForm = acro
            acro.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            acro.defaultAppearance = "/Helv 0 Tf 0 g"
            acro.needAppearances = true
            for ((i, n) in listOf("name", "addr").withIndex()) {
                val field = PDTextField(acro); field.partialName = n; field.defaultAppearance = "/Helv 12 Tf 0 g"; acro.fields.add(field)
                val w = field.widgets[0]; w.rectangle = PDRectangle(50f, 700f - i * 40f, 250f, 24f); w.page = doc.getPage(0); doc.getPage(0).annotations.add(w)
            }
            doc.save(src)
        }
        val out = File(dir, "cjk-out.pdf")
        val r = PdfWriter.save(src, null, emptyList(), mapOf("name" to "张三丰", "addr" to "Kuala Lumpur 吉隆坡"), SaveOptions(true), out)
        assertTrue(r.warnings.toString(), r.warnings.isEmpty())
        PDDocument.load(out).use { doc ->
            val form = doc.documentCatalog.acroForm
            val f = form.getField("name") as PDTextField
            assertEquals("张三丰", f.value) // still a field, not flattened
            assertTrue(f.defaultAppearance.contains(CjkFont.NAME.name))
            val ap = f.widgets[0].appearance.normalAppearance.appearanceStream
            val font = ap.resources.getFont(CjkFont.NAME)
            assertTrue(font is PDType0Font)
            assertTrue((font as PDType0Font).isEmbedded)
            assertTrue(doc.getPage(0).annotations.count { it.subtype == "Widget" } == 2)
            assertFalse(form.needAppearances)
        }
        // A subset: the file stays small (the full font is ~2.6 MB).
        assertTrue("size " + out.length(), out.length() < 120_000)
        // Editing it again (new characters) works too.
        val again = File(dir, "cjk-again.pdf")
        val r2 = PdfWriter.save(out, null, emptyList(), mapOf("name" to "李四"), SaveOptions(true), again)
        assertTrue(r2.warnings.toString(), r2.warnings.isEmpty())
        PDDocument.load(again).use { assertEquals("李四", (it.documentCatalog.acroForm.getField("name") as PDTextField).value) }
        File("build/cjk-form-check.pdf").let { out.copyTo(it, overwrite = true) }
        File("build/cjk-form-check2.pdf").let { again.copyTo(it, overwrite = true) }
    }

    @Test fun cjkDefaultAppearance() {
        assertEquals("/DocReaderNotoSC 12 Tf 0 g", CjkFont.daWith("/Helv 12 Tf 0 g", CjkFont.NAME))
        assertEquals("/DocReaderNotoSC 0 Tf 0 g", CjkFont.daWith(null, CjkFont.NAME))
        assertEquals("0.2 0.3 0.4 rg /DocReaderNotoSC 9.5 Tf", CjkFont.daWith("0.2 0.3 0.4 rg /F1 9.5 Tf", CjkFont.NAME))
    }

    @Test fun photosToPdf() {
        val p = ImagesToPdf.place(4000, 3000, PhotoPageSize.A4, 20f)
        assertEquals(ImagesToPdf.A4_H, p.pageW, 0.01f) // landscape page for a landscape photo
        assertTrue(p.w <= p.pageW - 40f + 0.01f && p.h <= p.pageH - 40f + 0.01f)
        assertEquals(p.pageW / 2f, p.x + p.w / 2f, 0.01f)
        val portrait = ImagesToPdf.place(4000, 3000, PhotoPageSize.A4_PORTRAIT, 0f)
        assertEquals(ImagesToPdf.A4_W, portrait.pageW, 0.01f)
        assertEquals(ImagesToPdf.A4_W, portrait.w, 0.01f)
        val fit = ImagesToPdf.place(1500, 1000, PhotoPageSize.FIT, 0f)
        assertEquals(720f, fit.pageW, 0.5f)
        val out = File(dir, "photos.pdf")
        ImagesToPdf.build(3, { i -> Bitmap.createBitmap(300 + i * 100, 200, Bitmap.Config.RGB_565).apply { eraseColor(Color.rgb(i * 80, 100, 50)) } }, PhotoPageSize.A4, 20f, 0.85f, out)
        PDDocument.load(out).use {
            assertEquals(3, it.numberOfPages)
            assertTrue(it.getPage(0).resources.xObjectNames.iterator().hasNext())
        }
    }
}
