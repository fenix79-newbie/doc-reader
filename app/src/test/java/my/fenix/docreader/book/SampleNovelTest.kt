package my.fenix.docreader.book

import my.fenix.docreader.domain.TextCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleNovelTest {
    @Test fun gbkNovelFromTestFiles() {
        val bytes = javaClass.classLoader!!.getResourceAsStream("novel-gbk.txt")!!.use { it.readBytes() }
        val text = TextCodec.decode(bytes, null).text
        assertTrue(text.contains("远方的灯"))
        val book = TxtBook.build(text, "测试小说")
        val titles = book.toc.map { it.title }
        assertEquals(titles.toString(), 1, titles.count { it.startsWith("第一章") })
        assertTrue(titles.toString(), titles.any { it.startsWith("第一卷") } && titles.any { it.startsWith("第二卷") })
        assertTrue(titles.toString(), titles.any { it.startsWith("第八章") } && titles.any { it.startsWith("番外") })
        assertTrue(ChapterDetector.detect(text).size >= 8)
    }
}
