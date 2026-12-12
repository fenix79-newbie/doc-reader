package my.fenix.docreader.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubTest {
    private fun epub(files: Map<String, String>, binary: Map<String, ByteArray> = emptyMap()): File {
        val f = File.createTempFile("tmp-t", ".epub")
        ZipOutputStream(f.outputStream()).use { z ->
            val mt = "application/epub+zip".toByteArray()
            val e = ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mt.size.toLong(); crc = CRC32().apply { update(mt) }.value }
            z.putNextEntry(e); z.write(mt); z.closeEntry()
            for ((k, v) in files) { z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() }
            for ((k, v) in binary) { z.putNextEntry(ZipEntry(k)); z.write(v); z.closeEntry() }
        }
        return f
    }

    private val container = """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>"""

    private fun opf3() = """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>测试之书</dc:title><dc:creator>佚名</dc:creator></metadata>
<manifest>
 <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
 <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
 <item id="c2" href="text/ch%202.xhtml" media-type="application/xhtml+xml"/>
 <item id="css" href="style.css" media-type="text/css"/>
 <item id="img" href="images/pic.png" media-type="image/png"/>
</manifest>
<spine><itemref idref="c1"/><itemref idref="c2"/></spine>
</package>"""

    private val nav = """<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>
<nav epub:type="toc"><ol><li><a href="text/ch1.xhtml">第一章 开始</a><ol><li><a href="text/ch1.xhtml#s2">第二节</a></li></ol></li>
<li><a href="text/ch%202.xhtml">第二章 结束</a></li></ol></nav></body></html>"""

    private val ch1 = """<?xml version="1.0" encoding="utf-8"?><!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title><link rel="stylesheet" href="../style.css"/><style>.c{text-align:center}</style></head>
<body><h1 class="c">第一章 开始</h1><p>这是<b>粗体</b>和<em>斜体</em>&amp;实体&nbsp;文字。</p>
<p class="hide">不应显示</p><div><img src="../images/pic.png" alt="插图"/></div>
<p id="s2" class="bold">第二节正文</p><ul><li>甲</li><li>乙</li></ul><p>行一<br/>行二</p></body></html>"""

    private val ch2 = """<html><body><h2>第二章 结束</h2><p>完。<p>未闭合段落</body></html>"""
    private val css = ".hide { display: none } p.bold { font-weight: bold }"

    @Test fun readsAnEpub3Book() {
        val f = epub(mapOf("META-INF/container.xml" to container, "OEBPS/content.opf" to opf3(), "OEBPS/nav.xhtml" to nav,
            "OEBPS/text/ch1.xhtml" to ch1, "OEBPS/text/ch 2.xhtml" to ch2, "OEBPS/style.css" to css), mapOf("OEBPS/images/pic.png" to byteArrayOf(1, 2, 3)))
        EpubParser.open(f).use { e ->
            val b = e.book
            assertEquals("测试之书", b.title)
            assertEquals("佚名", b.author)
            assertEquals(2, b.chapters.size)
            assertEquals("第一章 开始", b.chapters[0].title)
            assertEquals(listOf("第一章 开始", "第二节", "第二章 结束"), b.toc.map { it.title })
            assertEquals(listOf(0, 1, 0), b.toc.map { it.depth })
            val blocks = b.chapters[0].blocks
            val texts = blocks.filterIsInstance<BookBlock.Text>().map { it.text }
            assertEquals("第一章 开始", texts[0])
            assertEquals(1, (blocks[0] as BookBlock.Text).heading)
            assertEquals(1, (blocks[0] as BookBlock.Text).align)
            assertEquals("这是粗体和斜体&实体\u00A0文字。", texts[1])
            val p = blocks[1] as BookBlock.Text
            assertTrue(p.spans.any { it.bold && p.text.substring(it.start, it.end) == "粗体" })
            assertTrue(p.spans.any { it.italic && p.text.substring(it.start, it.end) == "斜体" })
            assertTrue("hidden by css", texts.none { it.contains("不应显示") })
            val img = blocks.filterIsInstance<BookBlock.Image>().single()
            assertEquals("OEBPS/images/pic.png", img.path)
            assertEquals("插图", img.alt)
            assertTrue(e.image(img.path)!!.contentEquals(byteArrayOf(1, 2, 3)))
            val s2 = blocks.indexOfFirst { "s2" in it.anchors }
            assertEquals(s2, b.toc[1].block)
            assertTrue((blocks[s2] as BookBlock.Text).spans.any { it.bold })
            assertTrue(texts.contains("• 甲"))
            assertTrue(texts.contains("行一\n行二"))
            assertEquals(listOf("第二章 结束", "完。", "未闭合段落"), b.chapters[1].blocks.map { (it as BookBlock.Text).text })
        }
    }

    @Test fun readsAnEpub2BookWithNcx() {
        val opf = """<package version="2.0"><metadata><dc:title>Old</dc:title></metadata><manifest>
<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="a" href="a.html" media-type="application/xhtml+xml"/>
<item id="b" href="b.html" media-type="application/xhtml+xml"/></manifest><spine toc="ncx"><itemref idref="a"/><itemref idref="b"/></spine></package>"""
        val ncx = """<ncx><navMap><navPoint id="1"><navLabel><text>One</text></navLabel><content src="a.html"/>
<navPoint id="1a"><navLabel><text>One A</text></navLabel><content src="a.html#x"/></navPoint></navPoint>
<navPoint id="2"><navLabel><text>Two</text></navLabel><content src="b.html"/></navPoint></navMap></ncx>"""
        val f = epub(mapOf("META-INF/container.xml" to container.replace("OEBPS/content.opf", "content.opf"), "content.opf" to opf, "toc.ncx" to ncx,
            "a.html" to "<html><body><p>A</p><p id=\"x\">AX</p></body></html>", "b.html" to "<html><body><p>B</p></body></html>"))
        EpubParser.open(f).use { e ->
            assertEquals("Old", e.book.title)
            assertEquals(listOf("One", "One A", "Two"), e.book.toc.map { it.title })
            assertEquals(listOf(0, 1, 0), e.book.toc.map { it.depth })
            assertEquals(1, e.book.toc[1].block)
            assertEquals("One", e.book.chapters[0].title)
        }
    }

    @Test fun refusesDrm() {
        val enc = """<encryption><EncryptedData><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/><CipherData><CipherReference URI="OEBPS/text/ch1.xhtml"/></CipherData></EncryptedData></encryption>"""
        val f = epub(mapOf("META-INF/container.xml" to container, "META-INF/encryption.xml" to enc, "OEBPS/content.opf" to opf3(), "OEBPS/text/ch1.xhtml" to ch1))
        try {
            EpubParser.open(f).close()
            fail("DRM should be refused")
        } catch (e: EpubDrmException) {
            assertTrue(e.message!!.contains("DRM"))
        }
        val adept = epub(mapOf("META-INF/container.xml" to container, "META-INF/rights.xml" to "<rights/>", "OEBPS/content.opf" to opf3()))
        try { EpubParser.open(adept).close(); fail() } catch (e: EpubDrmException) { }
        // Font obfuscation alone is not DRM.
        val font = """<encryption><EncryptedData><EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/></EncryptedData></encryption>"""
        val ok = epub(mapOf("META-INF/container.xml" to container, "META-INF/encryption.xml" to font, "OEBPS/content.opf" to opf3(),
            "OEBPS/text/ch1.xhtml" to ch1, "OEBPS/text/ch 2.xhtml" to ch2, "OEBPS/nav.xhtml" to nav))
        EpubParser.open(ok).use { assertEquals(2, it.book.chapters.size) }
    }

    @Test fun rejectsBrokenFiles() {
        val notZip = File.createTempFile("tmp-x", ".epub").apply { writeText("hello") }
        try { EpubParser.open(notZip); fail() } catch (e: EpubException) { }
        val noContainer = epub(mapOf("a.txt" to "x"))
        try { EpubParser.open(noContainer); fail() } catch (e: EpubException) { assertTrue(e.message!!.contains("container")) }
    }

    @Test fun theSampleEpubFromTheTestFilesOpens() {
        val res = javaClass.classLoader!!.getResource("epub/sample.epub") ?: return
        val f = File.createTempFile("tmp-s", ".epub")
        res.openStream().use { i -> f.outputStream().use { i.copyTo(it) } }
        EpubParser.open(f).use { e ->
            assertTrue(e.book.chapters.size >= 3)
            assertTrue(e.book.toc.isNotEmpty())
            val img = e.book.chapters.flatMap { it.blocks }.filterIsInstance<BookBlock.Image>().firstOrNull()
            assertNotNull(img)
            assertNotNull(e.image(img!!.path))
        }
    }

    @Test fun htmlTokenizerIsForgiving() {
        val t = Html.tokenize("<p class='a' data-x=1 hidden>x &lt; y &#x4E2D;&#25991; &bogus; <b>b</p><unclosed")
        val start = t[0] as HTok.Start
        assertEquals("a", start.attrs["class"])
        assertEquals("1", start.attrs["data-x"])
        assertTrue(start.attrs.containsKey("hidden"))
        assertEquals("x < y 中文 &bogus; ", (t[1] as HTok.Text).text)
        assertTrue(t.last() is HTok.Text)
        assertEquals("OEBPS/images/a b.png", EpubParser.resolve("OEBPS/text", "../images/a%20b.png"))
        assertEquals("x.html#f", EpubParser.resolve("", "./x.html#f"))
    }

    @Test fun cssBasics() {
        val css = Css.parse("/* c */ h1, .title { text-align: center; font-weight: 700 } p.note em { font-style: normal } .gone{display:none !important}")
        assertEquals(CssStyle(bold = true, align = 1), css.styleFor("h1", emptyList(), null))
        assertEquals(CssStyle(bold = true, align = 1), css.styleFor("div", listOf("title"), null))
        assertEquals(true, css.styleFor("span", listOf("gone"), null).hidden)
        assertEquals(2, css.styleFor("p", emptyList(), "text-align:right").align)
    }
}
