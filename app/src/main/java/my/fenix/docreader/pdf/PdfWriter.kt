package my.fenix.docreader.pdf

import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.Calendar

enum class FieldType { TEXT, CHECKBOX, RADIO, CHOICE, SIGNATURE, OTHER }

data class FormField(
    val name: String,
    val label: String,
    val type: FieldType,
    val value: String,
    val options: List<String>,
    val readOnly: Boolean,
    val multiline: Boolean,
)

data class SaveOptions(
    /** Keep the file encrypted with the same password. Otherwise an encrypted source is saved without a password. */
    val keepEncryption: Boolean,
)

data class SaveReport(val warnings: List<String>, val wasEncrypted: Boolean, val outputEncrypted: Boolean)

/**
 * Writes annotations, stamps and form values into a copy of the PDF with PdfBox. The source file is
 * never modified; the caller copies [out] where the user chose. The password lives only in memory.
 */
object PdfWriter {
    private fun memory(): MemoryUsageSetting = MemoryUsageSetting.setupMixed(48L * 1024 * 1024)

    fun load(source: File, password: String?): PDDocument =
        PDDocument.load(source, password ?: "", memory())

    fun save(
        source: File,
        password: String?,
        marks: List<PdfMark>,
        formValues: Map<String, String>,
        options: SaveOptions,
        out: File,
    ): SaveReport {
        load(source, password).use { doc ->
            val warnings = ArrayList<String>()
            val wasEncrypted = doc.isEncrypted
            for ((pageIndex, pageMarks) in marks.groupBy { it.page }) {
                if (pageIndex < 0 || pageIndex >= doc.numberOfPages) continue
                val page = doc.getPage(pageIndex)
                val box = pageBox(page)
                for (mark in pageMarks) {
                    try {
                        apply(doc, page, box, mark)
                    } catch (e: Exception) {
                        warnings.add("第 " + (pageIndex + 1) + " 页有一处标注没能写入：" + (e.message ?: e.javaClass.simpleName))
                    }
                }
            }
            if (formValues.isNotEmpty()) warnings += PdfForms.apply(doc, formValues)
            var outputEncrypted = false
            if (wasEncrypted) {
                if (options.keepEncryption && !password.isNullOrEmpty()) {
                    val policy = StandardProtectionPolicy(password, password, AccessPermission())
                    policy.encryptionKeyLength = 128
                    policy.isPreferAES = true
                    doc.protect(policy)
                    outputEncrypted = true
                } else {
                    doc.isAllSecurityToBeRemoved = true
                }
            }
            out.parentFile?.mkdirs()
            out.outputStream().buffered().use { doc.save(it) }
            return SaveReport(warnings, wasEncrypted, outputEncrypted)
        }
    }

    fun pageBox(page: PDPage): PageBox {
        val crop: PDRectangle = page.cropBox
        return PageBox(crop.lowerLeftX, crop.lowerLeftY, crop.upperRightX, crop.upperRightY, page.rotation)
    }

    private fun rgb(color: Int): PDColor = PDColor(
        floatArrayOf(((color shr 16) and 0xFF) / 255f, ((color shr 8) and 0xFF) / 255f, (color and 0xFF) / 255f),
        PDDeviceRGB.INSTANCE,
    )

    private fun apply(doc: PDDocument, page: PDPage, box: PageBox, mark: PdfMark) {
        when (mark) {
            is PdfMark.Markup -> {
                if (mark.rects.isEmpty()) return
                val subtype = when (mark.type) {
                    MarkupType.HIGHLIGHT -> PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT
                    MarkupType.UNDERLINE -> PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE
                    MarkupType.STRIKE -> PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT
                }
                val a = PDAnnotationTextMarkup(subtype)
                val quads = FloatArray(mark.rects.size * 8)
                var minX = Float.MAX_VALUE
                var minY = Float.MAX_VALUE
                var maxX = -Float.MAX_VALUE
                var maxY = -Float.MAX_VALUE
                mark.rects.forEachIndexed { i, r ->
                    val q = PageGeometry.quad(box, r)
                    System.arraycopy(q, 0, quads, i * 8, 8)
                    val b = PageGeometry.userBounds(box, r)
                    minX = minOf(minX, b[0]); minY = minOf(minY, b[1]); maxX = maxOf(maxX, b[2]); maxY = maxOf(maxY, b[3])
                }
                a.quadPoints = quads
                a.rectangle = PDRectangle(minX - 1, minY - 1, maxX - minX + 2, maxY - minY + 2)
                a.color = rgb(mark.color)
                a.constantOpacity = if (mark.type == MarkupType.HIGHLIGHT) 0.45f else 1f
                if (mark.text.isNotBlank()) a.contents = mark.text
                stamp(a)
                a.constructAppearances(doc)
                page.annotations.add(a)
            }
            is PdfMark.Ink -> {
                val strokes = mark.strokes.filter { it.size >= 2 }
                if (strokes.isEmpty()) return
                val a = PDAnnotationMarkup()
                a.cosObject.setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_INK)
                val paths = strokes.map { s ->
                    val arr = FloatArray(s.size * 2)
                    s.forEachIndexed { i, p ->
                        val u = PageGeometry.toUser(box, p)
                        arr[i * 2] = u.x
                        arr[i * 2 + 1] = u.y
                    }
                    arr
                }
                a.inkList = paths.toTypedArray()
                val widthPt = PageGeometry.widthToPoints(box, mark.width).coerceIn(0.3f, 30f)
                val border = PDBorderStyleDictionary()
                border.width = widthPt
                a.borderStyle = border
                val xs = paths.flatMap { p -> p.filterIndexed { i, _ -> i % 2 == 0 }.toList() }
                val ys = paths.flatMap { p -> p.filterIndexed { i, _ -> i % 2 == 1 }.toList() }
                val pad = widthPt + 2
                a.rectangle = PDRectangle(xs.min() - pad, ys.min() - pad, xs.max() - xs.min() + 2 * pad, ys.max() - ys.min() + 2 * pad)
                a.color = rgb(mark.color)
                stamp(a)
                a.constructAppearances(doc)
                page.annotations.add(a)
            }
            is PdfMark.Note -> {
                val a = PDAnnotationText()
                val p = PageGeometry.toUser(box, mark.at)
                a.rectangle = PDRectangle(p.x, p.y - 20f, 20f, 20f)
                a.contents = mark.text
                a.name = PDAnnotationText.NAME_COMMENT
                a.color = rgb(0xFFFFC107.toInt())
                stamp(a)
                a.constructAppearances(doc)
                page.annotations.add(a)
            }
            is PdfMark.Stamp -> {
                val bitmap = BitmapFactory.decodeFile(mark.png) ?: error("图片丢失")
                val image = LosslessFactory.createFromImage(doc, bitmap)
                val m = PageGeometry.imageMatrix(box, mark.rect)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.drawImage(image, Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
                }
            }
        }
    }

    private fun stamp(a: com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation) {
        a.isPrinted = true
        a.setModifiedDate(Calendar.getInstance())
        if (a is PDAnnotationMarkup) {
            a.titlePopup = "文档阅读器"
            a.creationDate = Calendar.getInstance()
        }
    }
}

/** AcroForm reading and filling. XFA-only forms are reported as having no fields. */
object PdfForms {
    fun read(doc: PDDocument): List<FormField> {
        val form = doc.documentCatalog.acroForm ?: return emptyList()
        val out = ArrayList<FormField>()
        for (field in form.fieldTree) {
            if (field !is com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField) continue
            val name = field.fullyQualifiedName ?: continue
            val label = field.alternateFieldName?.takeIf { it.isNotBlank() } ?: field.partialName ?: name
            out.add(
                when (field) {
                    is PDTextField -> FormField(name, label, FieldType.TEXT, field.value.orEmpty(), emptyList(), field.isReadOnly, field.isMultiline)
                    is PDCheckBox -> FormField(name, label, FieldType.CHECKBOX, if (field.isChecked) "true" else "false", emptyList(), field.isReadOnly, false)
                    is PDRadioButton -> FormField(name, label, FieldType.RADIO, field.value.orEmpty(), field.onValues.toList().sorted(), field.isReadOnly, false)
                    is PDChoice -> FormField(
                        name, label, FieldType.CHOICE, field.value.firstOrNull().orEmpty(),
                        field.optionsDisplayValues.ifEmpty { field.optionsExportValues }, field.isReadOnly, false,
                    )
                    is PDSignatureField -> FormField(name, label, FieldType.SIGNATURE, "", emptyList(), true, false)
                    else -> FormField(name, label, FieldType.OTHER, field.valueAsString.orEmpty(), emptyList(), true, false)
                },
            )
        }
        return out
    }

    /** Sets values. A value the field's font cannot show (often Chinese) falls back to letting readers draw it. */
    fun apply(doc: PDDocument, values: Map<String, String>): List<String> {
        val form = doc.documentCatalog.acroForm ?: return listOf("这个 PDF 没有表单，填写内容未保存。")
        val warnings = ArrayList<String>()
        var needAppearances = false
        for ((name, value) in values) {
            val field: PDField = form.getField(name) ?: continue
            if (field.isReadOnly) continue
            try {
                when (field) {
                    is PDCheckBox -> if (value == "true") field.check() else field.unCheck()
                    is PDRadioButton -> if (value.isNotEmpty()) field.setValue(value)
                    is PDChoice -> field.setValue(value)
                    is PDTextField -> try {
                        field.setValue(value)
                    } catch (e: Exception) {
                        // Usually: the form's font has no glyphs for these characters.
                        field.cosObject.setString(COSName.V, value)
                        needAppearances = true
                    }
                    else -> Unit
                }
            } catch (e: Exception) {
                warnings.add("字段「" + name + "」没能填写：" + (e.message ?: e.javaClass.simpleName))
            }
        }
        if (needAppearances) {
            form.needAppearances = true
            warnings.add("部分字段含有表单字体不支持的字符（例如中文），已保存内容，但需要由打开文件的阅读器自行显示；本应用里可能看不到这些字。")
        }
        return warnings
    }
}
