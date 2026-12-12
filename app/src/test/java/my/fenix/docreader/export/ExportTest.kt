package my.fenix.docreader.export

import android.graphics.Bitmap
import android.graphics.Color
import my.fenix.docreader.markdown.MdModel
import my.fenix.docreader.office.Align
import my.fenix.docreader.office.DocBlock
import my.fenix.docreader.office.RunStyle
import my.fenix.docreader.office.TableCell
import my.fenix.docreader.office.TextRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportTest {
    @Test fun textBecomesChaptersWithPageBreaks() {
        val blocks = ExportModel.fromText("第一章 开始\n内容一\n第二章 继续\n内容二\n", "x.txt")
        assertEquals(listOf("第一章 开始", "内容一", "PB", "第二章 继续", "内容二"), blocks.map { if (it is ExBlock.Para) it.text else "PB" })
        assertEquals(2, (blocks[0] as ExBlock.Para).heading)
    }

    @Test fun markdownStructure() {
        val md = "# 标题\n\n正文 **粗** *斜* `code`\n\n- 甲\n  - 乙\n- [x] 完成\n\n> 引用\n\n| A | B |\n|---|---|\n| 1 | 二 |\n\n![图](img/a.png)\n\n---\n\n```\nval x = 1\n```\n"
        val ex = ExportModel.fromMarkdown(MdModel.parse(md))
        val h = ex[0] as ExBlock.Para
        assertEquals("标题", h.text); assertEquals(1, h.heading)
        val p = ex[1] as ExBlock.Para
        assertTrue(p.spans.any { it.bold && p.text.substring(it.start, it.end) == "粗" })
        assertTrue(p.spans.any { it.mono && p.text.substring(it.start, it.end) == "code" })
        val items = ex.filterIsInstance<ExBlock.Para>().filter { it.indent > 0 }
        assertTrue(items.any { it.text.endsWith("甲") })
        assertTrue(items.any { it.text.endsWith("乙") && it.indent > items.first { i -> i.text.endsWith("甲") }.indent })
        assertTrue(items.any { it.text.startsWith("☑") })
        assertTrue(ex.any { it is ExBlock.Para && it.quote && it.text == "引用" })
        val t = ex.filterIsInstance<ExBlock.Table>().single()
        assertEquals(listOf(listOf("A", "B"), listOf("1", "二")), t.rows)
        assertEquals("img/a.png", ex.filterIsInstance<ExBlock.Image>().single().key)
        assertTrue(ex.contains(ExBlock.Rule))
        assertTrue(ex.any { it is ExBlock.Para && it.code && it.text == "val x = 1" })
    }

    @Test fun docxStructure() {
        val blocks = listOf(
            DocBlock.Paragraph(listOf(TextRun("报告")), heading = 1, align = Align.CENTER),
            DocBlock.Paragraph(listOf(TextRun("普通"), TextRun("加粗", RunStyle(bold = true))), listLabel = "1."),
            DocBlock.Table(listOf(listOf(TableCell(listOf(DocBlock.Paragraph(listOf(TextRun("格")))))))),
            DocBlock.Image("word/media/image1.png", 100, 100),
            DocBlock.PageBreak,
        )
        val ex = ExportModel.fromDocx(blocks)
        val h = ex[0] as ExBlock.Para
        assertEquals(1, h.align); assertEquals(1, h.heading)
        val li = ex[1] as ExBlock.Para
        assertEquals("1. 普通加粗", li.text)
        assertTrue(li.spans.single().bold)
        assertEquals(listOf(listOf("格")), (ex[2] as ExBlock.Table).rows)
        assertEquals("word/media/image1.png", (ex[3] as ExBlock.Image).key)
        assertEquals(ExBlock.PageBreak, ex[4])
    }

    @Test fun pageFlow() {
        val bottoms = floatArrayOf(10f, 20f, 30f, 40f)
        assertEquals(2, PageFlow.linesThatFit(bottoms, 0, 0f, 25f, false))
        assertEquals(2, PageFlow.linesThatFit(bottoms, 2, 20f, 25f, false))
        assertEquals(0, PageFlow.linesThatFit(bottoms, 0, 0f, 5f, false))
        assertEquals(1, PageFlow.linesThatFit(bottoms, 0, 0f, 5f, true))
        assertEquals(0.5f, PageFlow.fit(1000f, 500f, 500f, 800f), 0.001f)
        assertEquals(1f, PageFlow.fit(100f, 100f, 500f, 800f), 0.001f)
    }

    @Test fun rendersAPdfWithChinese() {
        // Android's PdfDocument is native; Robolectric has no implementation of it, so this only runs on a device.
        val works = runCatching { android.graphics.pdf.PdfDocument().apply { startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(10, 10, 1).create()) } }.isSuccess
        org.junit.Assume.assumeTrue(works)
        val out = File("build/export-check.pdf")
        val blocks = ExportModel.fromText(("第一章 开始\n" + "这是一段中文内容，用来检查导出的排版与分页。".repeat(30) + "\n").repeat(3) + "第二章 结束\n完。\n", "t")
        val bmp = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        PdfExporter { bmp }.export(blocks + ExBlock.Image("x", "图") + ExBlock.Table(listOf(listOf("名", "值"), listOf("甲", "1")), true), out)
        assertTrue(out.length() > 1000)
        assertTrue(String(out.readBytes(), Charsets.ISO_8859_1).startsWith("%PDF"))
    }
}
