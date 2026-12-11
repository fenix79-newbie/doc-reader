package my.fenix.docreader.pdf

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class PdfWriterTest {
    private lateinit var dir: File

    @Before fun setUp() {
        PDFBoxResourceLoader.init(ApplicationProvider.getApplicationContext())
        dir = File(System.getProperty("java.io.tmpdir"), "pdfw-" + System.nanoTime()).apply { mkdirs() }
    }

    private fun source(password: String? = null, form: Boolean = true, rotate: Int = 0, needAppearances: Boolean = false): File {
        val f = File(dir, "src-" + System.nanoTime() + ".pdf")
        PDDocument().use { doc ->
            repeat(2) { doc.addPage(PDPage(PDRectangle.A4).also { it.rotation = rotate }) }
            if (form) {
                val acro = PDAcroForm(doc)
                doc.documentCatalog.acroForm = acro
                acro.needAppearances = needAppearances
                val res = PDResources()
                res.put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA)
                acro.defaultResources = res
                acro.defaultAppearance = "/Helv 10 Tf 0 g"
                val field = PDTextField(acro)
                field.partialName = "name"
                field.defaultAppearance = "/Helv 10 Tf 0 g"
                acro.fields.add(field)
                val widget = field.widgets[0]
                widget.rectangle = PDRectangle(50f, 700f, 200f, 20f)
                widget.page = doc.getPage(0)
                doc.getPage(0).annotations.add(widget)
            }
            if (password != null) {
                val p = StandardProtectionPolicy(password, password, AccessPermission())
                p.encryptionKeyLength = 128
                doc.protect(p)
            }
            doc.save(f)
        }
        return f
    }

    private fun png(): String {
        val bmp = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        bmp.setPixel(5, 5, Color.BLACK)
        val f = File(dir, "sig.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.absolutePath
    }

    private fun allMarks(): List<PdfMark> = listOf(
        PdfMark.Markup(1, 0, MarkupType.HIGHLIGHT, listOf(NRect(0.1f, 0.1f, 0.5f, 0.12f)), MarkColors.forType(MarkupType.HIGHLIGHT), "text"),
        PdfMark.Markup(2, 0, MarkupType.UNDERLINE, listOf(NRect(0.1f, 0.2f, 0.5f, 0.22f)), MarkColors.forType(MarkupType.UNDERLINE), ""),
        PdfMark.Markup(3, 1, MarkupType.STRIKE, listOf(NRect(0.1f, 0.3f, 0.5f, 0.32f)), MarkColors.forType(MarkupType.STRIKE), ""),
        PdfMark.Ink(4, 1, listOf(listOf(NPoint(0.1f, 0.5f), NPoint(0.3f, 0.55f), NPoint(0.5f, 0.5f))), 0xFF1A237E.toInt(), 0.004f),
        PdfMark.Note(5, 0, NPoint(0.8f, 0.1f), "备注内容"),
        PdfMark.Stamp(6, 1, NRect(0.5f, 0.8f, 0.9f, 0.9f), png(), StampKind.SIGNATURE, "签名"),
    )

    @Test fun saveRoundTrip() {
        val out = File(dir, "out.pdf")
        val report = PdfWriter.save(source(), null, allMarks(), mapOf("name" to "Fenix"), SaveOptions(keepEncryption = true), out)
        assertTrue(report.warnings.toString(), report.warnings.isEmpty())
        assertFalse(report.wasEncrypted)
        PDDocument.load(out).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val p0 = doc.getPage(0).annotations.map { it.subtype }
            assertTrue(p0.toString(), p0.containsAll(listOf("Highlight", "Underline", "Text", "Widget")))
            val p1 = doc.getPage(1).annotations
            assertTrue(p1.any { it.subtype == "StrikeOut" })
            assertTrue(p1.any { it.subtype == "Ink" })
            assertTrue(p1.all { it.appearance?.normalAppearance != null })
            assertTrue(doc.getPage(1).resources.xObjectNames.iterator().hasNext())
            val text = doc.documentCatalog.acroForm.getField("name") as PDTextField
            assertEquals("Fenix", text.value)
            val note = doc.getPage(0).annotations.first { it.subtype == "Text" }
            assertEquals("备注内容", note.contents)
        }
        val fields = PdfWriter.load(out, null).use { PdfForms.read(it) }
        assertEquals(FieldType.TEXT, fields.single().type)
        assertEquals("Fenix", fields.single().value)
    }

    @Test fun rotatedPage() {
        val out = File(dir, "rot.pdf")
        val r = PdfWriter.save(source(form = false, rotate = 90), null, allMarks(), emptyMap(), SaveOptions(true), out)
        assertTrue(r.warnings.isEmpty())
        PDDocument.load(out).use { assertEquals(90, it.getPage(0).rotation) }
    }

    @Test fun encryptedKeep() {
        val out = File(dir, "enc.pdf")
        val r = PdfWriter.save(source("secret"), "secret", allMarks(), emptyMap(), SaveOptions(keepEncryption = true), out)
        assertTrue(r.wasEncrypted)
        assertTrue(r.outputEncrypted)
        try {
            PDDocument.load(out).close()
            fail("should need the password")
        } catch (e: InvalidPasswordException) {
            // expected
        }
        PDDocument.load(out, "secret").use { assertTrue(it.isEncrypted); assertEquals(2, it.numberOfPages) }
    }

    @Test fun encryptedRemove() {
        val out = File(dir, "plain.pdf")
        val r = PdfWriter.save(source("secret"), "secret", allMarks(), emptyMap(), SaveOptions(keepEncryption = false), out)
        assertTrue(r.wasEncrypted)
        assertFalse(r.outputEncrypted)
        PDDocument.load(out).use { assertFalse(it.isEncrypted) }
    }

    @Test fun chineseFormWithoutCjkFontIsFlattenedToAPicture() {
        val out = File(dir, "zh.pdf")
        val saved = CjkFont.source
        CjkFont.source = null
        val r = try {
            PdfWriter.save(source(), null, emptyList(), mapOf("name" to "张三"), SaveOptions(true), out)
        } finally {
            CjkFont.source = saved
        }
        assertTrue(r.warnings.toString(), r.warnings.any { it.contains("固化") })
        PDDocument.load(out).use {
            assertEquals(null, it.documentCatalog.acroForm.getField("name"))
            assertTrue(it.getPage(0).annotations.none { a -> a.subtype == "Widget" })
            assertTrue(it.getPage(0).resources.xObjectNames.iterator().hasNext())
        }
    }

    private fun assertTextFieldsDrawn(out: File, expected: Map<String, String>) {
        PDDocument.load(out).use {
            val form = it.documentCatalog.acroForm
            for ((name, value) in expected) {
                val field = form.getField(name) as PDTextField
                assertEquals(value, field.value)
                val ap = field.widgets[0].appearance?.normalAppearance
                assertTrue("appearance stream missing for " + name, ap != null && ap.isStream)
                val content = ap!!.appearanceStream.cosObject.createInputStream().use { s -> String(s.readBytes(), Charsets.ISO_8859_1) }
                assertTrue(name + ": " + content, content.contains(value))
            }
        }
    }

    @Test fun filledFieldsGetAnAppearanceSoViewersDrawThemAtOnce() {
        for (need in listOf(false, true)) {
            val out = File(dir, "ap-" + need + ".pdf")
            val r = PdfWriter.save(source(needAppearances = need), null, emptyList(), mapOf("name" to "Fenix"), SaveOptions(true), out)
            assertTrue(r.warnings.toString(), r.warnings.isEmpty())
            assertTextFieldsDrawn(out, mapOf("name" to "Fenix"))
        }
    }

    @Test fun realWorldFormFromAReportlabFile() {
        // 04-表单.pdf as given to the owner for testing: made by reportlab, which sets NeedAppearances.
        val src = File(dir, "form.pdf")
        javaClass.classLoader!!.getResourceAsStream("pdf/form-reportlab.pdf")!!.use { i -> src.outputStream().use { o -> i.copyTo(o) } }
        val fields = PdfWriter.load(src, null).use { PdfForms.read(it) }.filter { it.type == FieldType.TEXT }
        assertTrue(fields.isNotEmpty())
        val values = fields.take(2).associate { it.name to "Fenix" + it.name.length }
        val out = File(dir, "form-out.pdf")
        val r = PdfWriter.save(src, null, emptyList(), values, SaveOptions(true), out)
        assertTrue(r.warnings.toString(), r.warnings.isEmpty())
        assertTextFieldsDrawn(out, values)
    }

    @Test fun noFormWarns() {
        val out = File(dir, "nf.pdf")
        val r = PdfWriter.save(source(form = false), null, emptyList(), mapOf("x" to "y"), SaveOptions(true), out)
        assertTrue(r.warnings.single().contains("没有表单"))
    }
}
