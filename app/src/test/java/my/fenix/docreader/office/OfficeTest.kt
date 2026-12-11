package my.fenix.docreader.office

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeTest {
    private val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private val W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""

    private fun zip(parts: Map<String, String>): File {
        val f = File.createTempFile("ooxml", ".zip")
        f.deleteOnExit()
        ZipOutputStream(f.outputStream()).use { z ->
            for ((name, body) in parts) {
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return f
    }

    private fun rels(vararg r: Triple<String, String, String>) =
        "<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            r.joinToString("") { "<Relationship Id=\"" + it.first + "\" Type=\"" + R + "/" + it.second + "\" Target=\"" + it.third + "\"/>" } +
            "</Relationships>"

    @Test fun docx() {
        val doc = "<w:document $W><w:body>" +
            "<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>标题</w:t></w:r></w:p>" +
            "<w:p><w:r><w:rPr><w:b/></w:rPr><w:t>粗体</w:t></w:r><w:r><w:t xml:space=\"preserve\"> 普通</w:t></w:r></w:p>" +
            "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr><w:r><w:t>第一项</w:t></w:r></w:p>" +
            "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr><w:r><w:t>第二项</w:t></w:r></w:p>" +
            "<w:tbl><w:tr><w:tc><w:tcPr><w:gridSpan w:val=\"2\"/></w:tcPr><w:p><w:r><w:t>合并</w:t></w:r></w:p></w:tc></w:tr>" +
            "<w:tr><w:tc><w:p><w:r><w:t>A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>" +
            "</w:body></w:document>"
        val styles = "<w:styles $W><w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/></w:style></w:styles>"
        val numbering = "<w:numbering $W><w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"decimal\"/><w:lvlText w:val=\"%1.\"/></w:lvl></w:abstractNum>" +
            "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num></w:numbering>"
        val f = zip(
            mapOf(
                "_rels/.rels" to rels(Triple("rId1", "officeDocument", "word/document.xml")),
                "word/_rels/document.xml.rels" to rels(Triple("rId1", "styles", "styles.xml"), Triple("rId2", "numbering", "numbering.xml")),
                "word/document.xml" to doc,
                "word/styles.xml" to styles,
                "word/numbering.xml" to numbering,
            ),
        )
        val d = DocxParser.parse(f)
        val paras = d.blocks.filterIsInstance<DocBlock.Paragraph>()
        assertEquals(1, paras[0].heading)
        assertEquals("标题", paras[0].text)
        assertEquals("粗体 普通", paras[1].text)
        assertTrue(paras[1].runs[0].style.bold)
        assertEquals("1.", paras[2].listLabel)
        assertEquals("2.", paras[3].listLabel)
        val table = d.blocks.filterIsInstance<DocBlock.Table>().single()
        assertEquals(2, table.rows[0][0].colSpan)
        assertEquals("B", table.rows[1][1].text)
        assertFalse(d.truncated)
    }

    @Test fun docxNumberFormats() {
        assertEquals("c", DocxParser.formatNumber(3, "lowerLetter"))
        assertEquals("IV", DocxParser.formatNumber(4, "upperRoman"))
    }

    @Test fun notOoxml() {
        val f = zip(mapOf("hello.txt" to "x"))
        try {
            DocxParser.parse(f)
            fail()
        } catch (e: OfficeFormatException) {
            assertTrue(e.message!!.contains("Word"))
        }
    }

    @Test fun xlsx() {
        val S = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
        val f = zip(
            mapOf(
                "_rels/.rels" to rels(Triple("rId1", "officeDocument", "xl/workbook.xml")),
                "xl/workbook.xml" to "<workbook $S><sheets><sheet name=\"数据\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"隐藏\" sheetId=\"2\" state=\"hidden\" r:id=\"rId2\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels" to rels(
                    Triple("rId1", "worksheet", "worksheets/sheet1.xml"),
                    Triple("rId2", "worksheet", "worksheets/sheet2.xml"),
                    Triple("rId3", "sharedStrings", "sharedStrings.xml"),
                    Triple("rId4", "styles", "styles.xml"),
                ),
                "xl/sharedStrings.xml" to "<sst $S><si><t>名称</t></si><si><r><t>富</t></r><r><t>文本</t></r></si></sst>",
                "xl/styles.xml" to "<styleSheet $S><numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"yyyy/mm/dd\"/></numFmts>" +
                    "<cellXfs count=\"4\"><xf numFmtId=\"0\"/><xf numFmtId=\"164\"/><xf numFmtId=\"10\"/><xf numFmtId=\"2\"/></cellXfs></styleSheet>",
                "xl/worksheets/sheet1.xml" to "<worksheet $S><sheetData>" +
                    "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\" t=\"s\"><v>1</v></c></row>" +
                    "<row r=\"3\"><c r=\"A3\" s=\"1\"><v>45000</v></c><c r=\"B3\" s=\"2\"><v>0.1234</v></c><c r=\"C3\" s=\"3\"><v>3.14159</v></c>" +
                    "<c r=\"D3\" t=\"inlineStr\"><is><t>内联</t></is></c><c r=\"E3\" t=\"b\"><v>1</v></c><c r=\"F3\"><v>0.1</v></c></row>" +
                    "</sheetData><mergeCells count=\"1\"><mergeCell ref=\"A1:B2\"/></mergeCells></worksheet>",
                "xl/worksheets/sheet2.xml" to "<worksheet $S><sheetData/></worksheet>",
            ),
        )
        val (pkg, wb) = XlsxParser.open(f)
        pkg.use {
            assertEquals(listOf("数据", "隐藏"), wb.sheets.map { it.name })
            assertTrue(wb.sheets[1].hidden)
            val s = XlsxParser.readSheet(pkg, wb, wb.sheets[0])
            assertEquals("名称", s.row(0)!!.valueAt(0))
            assertEquals("富文本", s.row(0)!!.valueAt(2))
            val r3 = s.row(2)!!
            assertEquals("2023-03-15", r3.valueAt(0))
            assertEquals("12.34%", r3.valueAt(1))
            assertEquals("3.14", r3.valueAt(2))
            assertEquals("内联", r3.valueAt(3))
            assertEquals("0.1", r3.valueAt(5))
            assertEquals(Merge(0, 0, 1, 1), s.merges.single())
            assertEquals(5, s.maxCol)
            assertEquals(null, s.row(1))
        }
    }

    @Test fun cellRefsAndFormats() {
        assertEquals(0 to 0, CellRef.parse("A1"))
        assertEquals(9 to 27, CellRef.parse("AB10"))
        assertEquals("AB", CellRef.columnName(27))
        assertEquals("XFD", CellRef.columnName(16383))
        assertEquals(Merge(1, 1, 3, 2), CellRef.parseRange("B2:C4"))
        assertEquals(NumKind.DATE, XlsxParser.classify(164, "yyyy\"年\"m\"月\"d\"日\"").kind)
        assertEquals(NumKind.TIME, XlsxParser.classify(165, "h:mm").kind)
        assertEquals(NumKind.GENERAL, XlsxParser.classify(166, "#,##0.00").kind)
        assertEquals(NumKind.PERCENT, XlsxParser.classify(9, null).kind)
        assertEquals("1904-01-02", XlsxParser.serialToText(1.0, NumKind.DATE, true))
        assertEquals("0.33333333333", XlsxParser.general(1.0 / 3, -1))
        assertEquals("12:00:00", XlsxParser.serialToText(0.5, NumKind.TIME, false))
    }

    @Test fun pptx() {
        val P = "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
        fun sp(title: Boolean, y: Int, text: String) =
            "<p:sp><p:nvSpPr><p:cNvPr id=\"1\" name=\"s\"/><p:cNvSpPr/><p:nvPr>" + (if (title) "<p:ph type=\"title\"/>" else "") + "</p:nvPr></p:nvSpPr>" +
                "<p:spPr><a:xfrm><a:off x=\"0\" y=\"" + y + "\"/><a:ext cx=\"10\" cy=\"10\"/></a:xfrm></p:spPr>" +
                "<p:txBody><a:p><a:r><a:t>" + text + "</a:t></a:r></a:p></p:txBody></p:sp>"
        fun slide(vararg shapes: String) = "<p:sld $P><p:cSld><p:spTree>" + shapes.joinToString("") + "</p:spTree></p:cSld></p:sld>"
        val f = zip(
            mapOf(
                "_rels/.rels" to rels(Triple("rId1", "officeDocument", "ppt/presentation.xml")),
                "ppt/presentation.xml" to "<p:presentation $P><p:sldIdLst><p:sldId id=\"257\" r:id=\"rId3\"/><p:sldId id=\"256\" r:id=\"rId2\"/></p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\"/></p:presentation>",
                "ppt/_rels/presentation.xml.rels" to rels(Triple("rId2", "slide", "slides/slide1.xml"), Triple("rId3", "slide", "slides/slide2.xml")),
                "ppt/slides/slide1.xml" to slide(sp(false, 100, "正文一")),
                "ppt/slides/slide2.xml" to slide(sp(false, 500, "下面"), sp(true, 900, "第一页标题")),
                "ppt/slides/_rels/slide2.xml.rels" to rels(Triple("rId9", "notesSlide", "../notesSlides/notesSlide1.xml")),
                "ppt/notesSlides/notesSlide1.xml" to "<p:notes $P><p:cSld><p:spTree>" + sp(false, 0, "演讲者备注") + "</p:spTree></p:cSld></p:notes>",
            ),
        )
        val pres = OoxmlPackage(f).use { PptxParser.parse(it) }
        assertEquals(2, pres.slides.size)
        assertEquals(12192000L, pres.widthEmu)
        val first = pres.slides[0]
        val boxes = first.items.filterIsInstance<SlideItem.TextBox>()
        assertTrue(boxes[0].isTitle)
        assertEquals("第一页标题", boxes[0].paragraphs[0].runs.joinToString("") { it.text })
        assertTrue(first.notes.any { it.contains("演讲者备注") })
        assertNotNull(pres.slides[1].items.firstOrNull())
    }

    @Test fun resolvePaths() {
        assertEquals("ppt/notesSlides/n.xml", OoxmlPackage.resolve("ppt/slides", "../notesSlides/n.xml"))
        assertEquals("xl/worksheets/sheet1.xml", OoxmlPackage.resolve("xl", "worksheets/sheet1.xml"))
        assertEquals("xl/a.xml", OoxmlPackage.resolve("xl/worksheets", "/xl/a.xml"))
    }
}
