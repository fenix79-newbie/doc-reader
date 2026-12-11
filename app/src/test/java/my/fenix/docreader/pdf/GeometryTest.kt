package my.fenix.docreader.pdf

import my.fenix.docreader.markdown.MdBlock
import my.fenix.docreader.markdown.MdModel
import my.fenix.docreader.ui.text.TextChunks
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GeometryTest {
    private fun near(a: Float, b: Float) = assertTrue("$a != $b", abs(a - b) < 1e-3f)

    @Test fun roundTripAllRotations() {
        for (rot in listOf(0, 90, 180, 270, -90, 450)) {
            val box = PageBox(10f, 20f, 610f, 820f, rot)
            for (p in listOf(NPoint(0f, 0f), NPoint(0.25f, 0.75f), NPoint(1f, 0.5f))) {
                val back = PageGeometry.toDisplay(box, PageGeometry.toUser(box, p))
                near(p.x, back.x); near(p.y, back.y)
            }
        }
    }

    @Test fun unrotatedMapping() {
        val box = PageBox(0f, 0f, 600f, 800f, 0)
        assertEquals(UPoint(0f, 800f), PageGeometry.toUser(box, NPoint(0f, 0f)))
        assertEquals(UPoint(600f, 0f), PageGeometry.toUser(box, NPoint(1f, 1f)))
        assertArrayEquals(floatArrayOf(0f, 800f, 300f, 800f, 0f, 400f, 300f, 400f), PageGeometry.quad(box, NRect(0f, 0f, 0.5f, 0.5f)), 1e-3f)
        assertArrayEquals(floatArrayOf(0f, 400f, 300f, 800f), PageGeometry.userBounds(box, NRect(0f, 0f, 0.5f, 0.5f)), 1e-3f)
        assertArrayEquals(floatArrayOf(300f, 0f, 0f, 400f, 0f, 400f), PageGeometry.imageMatrix(box, NRect(0f, 0f, 0.5f, 0.5f)), 1e-3f)
    }

    @Test fun rotatedDisplaySize() {
        val box = PageBox(0f, 0f, 600f, 800f, 90)
        assertEquals(800f, box.displayWidth)
        assertEquals(600f, box.displayHeight)
        assertEquals(400f, PageGeometry.widthToPoints(box, 0.5f))
        assertEquals(UPoint(0f, 0f), PageGeometry.toUser(box, NPoint(0f, 0f)))
    }

    @Test fun markEditing() {
        val r = NRect(0.1f, 0.1f, 0.3f, 0.2f)
        assertEquals(0.8f, MarkEdit.move(r, 5f, 0f).left, 1e-4f)
        assertEquals(0f, MarkEdit.move(r, -1f, -1f).top, 1e-4f)
        val resized = MarkEdit.resize(r, NPoint(0.5f, 0.9f), imageAspect = 2f, pageAspect = 0.75f)
        assertEquals(0.4f, resized.width, 1e-4f)
        assertEquals(0.4f * 0.75f / 2f, resized.height, 1e-4f)
        val placed = MarkEdit.placeCentered(NPoint(0.5f, 0.5f), 0.4f, 2f, 0.75f)
        assertEquals(0.3f, placed.left, 1e-4f)
        val ink = PdfMark.Ink(1, 0, listOf(listOf(NPoint(0.1f, 0.5f), NPoint(0.9f, 0.5f))), 0, 0.004f)
        val stamp = PdfMark.Stamp(2, 0, r, "x.png", StampKind.SIGNATURE, "签名")
        assertEquals(1L, MarkEdit.hitTest(listOf(ink, stamp), 0, NPoint(0.5f, 0.505f), 0.75f)?.id)
        assertEquals(2L, MarkEdit.hitTest(listOf(ink, stamp), 0, NPoint(0.2f, 0.15f), 0.75f)?.id)
        assertNull(MarkEdit.hitTest(listOf(ink, stamp), 1, NPoint(0.2f, 0.15f), 0.75f))
    }

    @Test fun lineMerge() {
        val merged = LineRects.merge(
            listOf(NRect(0.1f, 0.1f, 0.12f, 0.12f), NRect(0.12f, 0.1f, 0.14f, 0.12f), NRect(0.1f, 0.2f, 0.12f, 0.22f), NRect(0f, 0f, 0f, 0f)),
        )
        assertEquals(2, merged.size)
        assertEquals(0.14f, merged[0].right, 1e-5f)
    }

    @Test fun textSearch() {
        assertEquals(listOf(0, 6), TextSearch.find("Hello hello", "HELLO"))
        assertTrue(TextSearch.find("abc", "").isEmpty())
        assertTrue(TextSearch.snippet("0123456789abcdefghij0123456789abcdefghij", 20, 3).contains("012"))
    }

    @Test fun markdownModel() {
        val fence = "\u0060\u0060\u0060"
        val md = "# 标题\n\n正文 **粗** [链接](https://a.b)\n\n- [x] 完成\n- 普通\n  - 子项\n\n| a | b |\n|---|:-:|\n| 1 | 2 |\n\n" +
            fence + "kotlin\nval x = 1\n" + fence + "\n\n![图](img/a.png)\n\n> 引用\n\n---\n"
        val blocks = MdModel.parse(md)
        assertEquals(1, (blocks[0] as MdBlock.Heading).level)
        val para = blocks[1] as MdBlock.Para
        assertTrue(para.spans.any { it.bold && it.text == "粗" })
        assertTrue(para.spans.any { it.link == "https://a.b" })
        val items = blocks.filterIsInstance<MdBlock.ListItem>()
        assertEquals(true, items[0].checked)
        assertTrue(items.any { it.depth == 1 } || items.any { li -> li.blocks.any { it is MdBlock.ListItem } })
        val table = blocks.filterIsInstance<MdBlock.Table>().single()
        assertEquals(2, table.header.size)
        assertEquals("kotlin", blocks.filterIsInstance<MdBlock.CodeBlock>().single().language)
        assertEquals("img/a.png", blocks.filterIsInstance<MdBlock.ImageBlock>().single().src)
        assertTrue(blocks.any { it is MdBlock.Quote })
        assertTrue(blocks.any { it === MdBlock.Rule })
    }

    @Test fun markdownPaths() {
        assertEquals(listOf("img", "a b.png"), MdModel.relativeSegments("./img/a%20b.png"))
        assertNull(MdModel.relativeSegments("../secret.png"))
        assertNull(MdModel.relativeSegments("/etc/passwd"))
        assertNull(MdModel.relativeSegments("https://x/y.png"))
        assertTrue(MdModel.isDataUri("data:image/png;base64,AAAA"))
    }

    @Test fun textChunks() {
        val text = (1..2000).joinToString("\n") { "第" + it + "行" }
        val c = TextChunks.split(text, 3000)
        assertTrue(c.parts.size > 1)
        // Chunks break at line ends; the newline between two chunks is implied by the list layout.
        assertEquals(text, c.parts.joinToString("\n"))
        val off = text.indexOf("第1500行")
        val i = c.chunkOf(off)
        assertTrue(off >= c.starts[i] && off < c.starts[i] + c.parts[i].length)
    }
}
