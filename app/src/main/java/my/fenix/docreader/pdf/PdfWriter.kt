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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDNonTerminalField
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

    /**
     * Sets values and makes sure every filled field has an up-to-date appearance stream, so PDFium (and
     * any other viewer) draws the value straight away. A value the field's font cannot draw (often
     * Chinese) is flattened: drawn as a picture where the field was, and the field removed.
     */
    fun apply(doc: PDDocument, values: Map<String, String>, cjk: CjkFontSource? = CjkFont.source): List<String> {
        val form = doc.documentCatalog.acroForm ?: return listOf("这个 PDF 没有表单，填写内容未保存。")
        val warnings = ArrayList<String>()
        val flattened = ArrayList<String>()
        var cjkName: COSName? = null
        var cjkUsed = false
        fun cjkFont(): COSName? {
            if (cjkName == null && cjk != null) {
                val chars = HashSet<Int>()
                values.values.forEach { v -> v.codePoints().forEach { chars.add(it) } }
                cjkName = runCatching { CjkFont.install(doc, form, cjk, chars) }.getOrNull()
            }
            return cjkName
        }
        // PdfBox only builds a field's appearance stream in setValue when NeedAppearances is off, so switch
        // it off while filling and put the form's own setting back afterwards.
        val needAppearances = form.needAppearances
        form.needAppearances = false
        for ((name, value) in values) {
            val field: PDField = form.getField(name) ?: continue
            if (field.isReadOnly) continue
            try {
                when (field) {
                    is PDCheckBox -> if (value == "true") field.check() else field.unCheck()
                    is PDRadioButton -> if (value.isNotEmpty()) field.setValue(value)
                    is PDChoice -> try {
                        field.setValue(value)
                    } catch (e: Exception) {
                        if (flattenToPicture(doc, form, field, value, false)) flattened.add(name)
                    }
                    is PDTextField -> {
                        var drawn = false
                        try {
                            field.setValue(value)
                            drawn = true
                        } catch (e: Exception) {
                            // Usually: the form's font has no glyphs for these characters (Chinese).
                            // Switch the field to the bundled Chinese font, which stays editable.
                            val fontName = cjkFont()
                            if (fontName != null) {
                                try {
                                    field.defaultAppearance = CjkFont.daWith(field.defaultAppearance, fontName)
                                    for (w in field.widgets) {
                                        val wda = w.cosObject.getString(COSName.DA)
                                        if (wda != null) w.cosObject.setString(COSName.DA, CjkFont.daWith(wda, fontName))
                                    }
                                    field.setValue(value)
                                    drawn = true
                                    cjkUsed = true
                                } catch (e2: Exception) {
                                    // fall through to flattening
                                }
                            }
                        }
                        if (!drawn) {
                            if (flattenToPicture(doc, form, field, value, field.isMultiline)) flattened.add(name)
                            else warnings.add("字段「" + name + "」没能显示：表单字体不支持这些字符。")
                        }
                    }
                    else -> Unit
                }
            } catch (e: Exception) {
                warnings.add("字段「" + name + "」没能填写：" + (e.message ?: e.javaClass.simpleName))
            }
        }
        // Viewers that rebuild appearances themselves (NeedAppearances) may not handle the embedded CID font
        // well; the appearances written here are complete, so ask them not to.
        form.needAppearances = if (cjkUsed) false else needAppearances
        if (flattened.isNotEmpty()) {
            warnings.add("含中文等表单字体不支持的字符的字段（" + flattened.joinToString("、") + "）已固化成图片显示，之后不能再编辑这些字段。")
        }
        return warnings
    }

    private fun pageOf(doc: PDDocument, widget: com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget): PDPage? {
        widget.page?.let { return it }
        for (p in doc.pages) if (p.annotations.any { it.cosObject === widget.cosObject }) return p
        return null
    }

    private fun fontSizeOf(field: PDField, heightPt: Float): Float {
        val da = (field as? com.tom_roush.pdfbox.pdmodel.interactive.form.PDVariableText)?.defaultAppearance.orEmpty()
        val size = Regex("""([0-9.]+)\s+Tf""").find(da)?.groupValues?.get(1)?.toFloatOrNull()
        return (size?.takeIf { it > 0f } ?: (heightPt * 0.6f)).coerceIn(5f, 24f)
    }

    /** Draws [text] where the field's widgets are and removes the field. Returns false when nothing could be drawn. */
    private fun flattenToPicture(doc: PDDocument, form: PDAcroForm, field: PDField, text: String, multiline: Boolean): Boolean {
        var drawn = false
        for (w in field.widgets) {
            val page = pageOf(doc, w) ?: continue
            val rect = w.rectangle ?: continue
            if (rect.width < 2f || rect.height < 2f) continue
            val box = PdfWriter.pageBox(page)
            val bmp = FieldText.render(text, rect.width, rect.height, fontSizeOf(field, rect.height), multiline)
            val a = PageGeometry.toDisplay(box, UPoint(rect.lowerLeftX, rect.upperRightY))
            val b = PageGeometry.toDisplay(box, UPoint(rect.upperRightX, rect.lowerLeftY))
            val nr = NRect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
            val m = PageGeometry.imageMatrix(box, nr)
            val image = LosslessFactory.createFromImage(doc, bmp)
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.drawImage(image, Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
            }
            val annots = page.annotations
            val i = annots.indexOfFirst { it.cosObject === w.cosObject }
            if (i >= 0) {
                annots.removeAt(i)
                page.annotations = annots
            }
            drawn = true
        }
        if (drawn) removeField(form, field)
        return drawn
    }

    private fun removeField(form: PDAcroForm, field: PDField) {
        val parent = field.parent
        if (parent == null) {
            form.fields = form.fields.filter { it.cosObject !== field.cosObject }
        } else if (parent is PDNonTerminalField) {
            parent.children = parent.children.filter { it.cosObject !== field.cosObject }
        }
    }
}

/** Opens the bundled Chinese TrueType font (a fresh stream each time). */
fun interface CjkFontSource {
    fun open(): java.io.InputStream
}

/**
 * The bundled Noto Sans SC subset (SIL OFL 1.1), used for form fields whose own font has no Chinese
 * glyphs. It is embedded as a subset: only the characters actually written end up in the PDF.
 */
object CjkFont {
    val NAME: COSName = COSName.getPDFName("DocReaderNotoSC")

    /** Set by the app at start-up (assets); tests set it from the source tree. */
    @Volatile var source: CjkFontSource? = null

    /** Characters always included so a field can be corrected later with Latin letters, digits and common punctuation. */
    private val BASIC: Set<Int> = ((0x20..0x7E) + "，。、；：？！“”‘’（）《》【】—…·￥".codePoints().toArray().toList()).toSet()

    /**
     * Adds a small font made of just [chars] (plus ASCII and common punctuation) to the form's default
     * resources and returns its resource name. The font is cut down here, before embedding, because
     * PdfBox only re-reads fonts from the form resources and those must already contain the glyphs.
     */
    fun install(doc: PDDocument, form: PDAcroForm, src: CjkFontSource, chars: Set<Int>): COSName {
        val bytes = src.open().use { input ->
            val ttf = com.tom_roush.fontbox.ttf.TTFParser().parse(input)
            try {
                val sub = com.tom_roush.fontbox.ttf.TTFSubsetter(ttf)
                sub.addAll(chars + BASIC)
                java.io.ByteArrayOutputStream().also { sub.writeToStream(it) }.toByteArray()
            } finally {
                ttf.close()
            }
        }
        val font = com.tom_roush.pdfbox.pdmodel.font.PDType0Font.load(doc, java.io.ByteArrayInputStream(bytes), false)
        val dr = form.defaultResources ?: com.tom_roush.pdfbox.pdmodel.PDResources().also { form.defaultResources = it }
        dr.put(NAME, font)
        return NAME
    }

    /** The field's default appearance with its font replaced by [font] (size and colour kept). */
    fun daWith(da: String?, font: COSName): String {
        val base = da?.takeIf { it.isNotBlank() } ?: "/Helv 0 Tf 0 g"
        val re = Regex("""/[^\s/]+\s+([0-9.]+)\s+Tf""")
        return if (re.containsMatchIn(base)) base.replace(re) { "/" + font.name + " " + it.groupValues[1] + " Tf" }
        else "/" + font.name + " 0 Tf " + base
    }
}

/** Text as a transparent picture, for flattening a form value the form's own font cannot draw. */
object FieldText {
    private const val SCALE = 4f

    fun render(text: String, widthPt: Float, heightPt: Float, sizePt: Float, multiline: Boolean): Bitmap {
        val w = (widthPt * SCALE).toInt().coerceIn(8, 4000)
        val h = (heightPt * SCALE).toInt().coerceIn(8, 4000)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.BLACK
        val pad = 2f * SCALE
        var size = sizePt * SCALE
        paint.textSize = size
        if (!multiline) {
            val line = text.replace('\n', ' ')
            val avail = w - 2 * pad
            val need = paint.measureText(line)
            if (need > avail && need > 0f) {
                size = (size * avail / need).coerceAtLeast(4f * SCALE)
                paint.textSize = size
            }
            val fm = paint.fontMetrics
            val baseline = (h - (fm.ascent + fm.descent)) / 2f
            canvas.drawText(line, pad, baseline, paint)
        } else {
            val fm = paint.fontMetrics
            val lineH = (fm.descent - fm.ascent) * 1.1f
            var y = pad - fm.ascent
            for (paragraph in text.split('\n')) {
                var cur = ""
                for (ch in paragraph) {
                    if (paint.measureText(cur + ch) > w - 2 * pad && cur.isNotEmpty()) {
                        canvas.drawText(cur, pad, y, paint)
                        y += lineH
                        cur = ch.toString()
                    } else {
                        cur += ch
                    }
                }
                canvas.drawText(cur, pad, y, paint)
                y += lineH
                if (y > h) break
            }
        }
        return bmp
    }
}
