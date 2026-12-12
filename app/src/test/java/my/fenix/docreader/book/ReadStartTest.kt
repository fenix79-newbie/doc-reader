package my.fenix.docreader.book

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadStartTest {
    private val t = "　　他来了。她笑了笑，没有回头。明天再说吧！"

    @Test fun insideSentenceGoesToItsStart() {
        val i = t.indexOf("没有")
        assertEquals(t.indexOf("她笑"), ReadStart.sentenceStart(t, i))
    }

    @Test fun atSentenceStartStays() {
        val i = t.indexOf("她笑")
        assertEquals(i, ReadStart.sentenceStart(t, i))
    }

    @Test fun firstSentence() {
        assertEquals(2, ReadStart.sentenceStart(t, 3))
        assertEquals(0, ReadStart.sentenceStart(t, 0))
    }

    @Test fun paragraphSkipsPictures() {
        val blocks = listOf<BookBlock>(BookBlock.Image("a.png", ""), BookBlock.Text("第一段。第二句。"))
        assertEquals(BookPos(3, 1, 0), ReadStart.paragraph(blocks, 3, 0))
        val i = "第一段。第二句。".indexOf("第二")
        assertEquals(BookPos(3, 1, i), ReadStart.forPos(blocks, BookPos(3, 1, i + 1)))
    }
}
