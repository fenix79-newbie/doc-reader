package my.fenix.docreader.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaptersTest {
    @Test fun recognisesChineseHeadings() {
        for (h in listOf("第一章 风起", "第12章", "第 3 章：重逢", "第一百二十三章　归来", "第三回 宴桃园豪杰三结义", "第5节", "正文 第一章 开端", "第十话", "楔子", "序章 雨夜", "尾声", "番外 小镇", "第１２章 全角数字")) {
            assertEquals(h, false, ChapterDetector.classify(h))
        }
        for (h in listOf("第一卷 少年", "第二部", "卷三 江湖")) assertEquals(h, true, ChapterDetector.classify(h))
    }

    @Test fun recognisesEnglishHeadings() {
        for (h in listOf("Chapter 1", "CHAPTER IV", "Chapter Twenty-One", "Chapter 3: The Road", "Prologue", "Epilogue")) {
            assertEquals(h, false, ChapterDetector.classify(h))
        }
        assertEquals(true, ChapterDetector.classify("Part Two"))
        assertEquals(true, ChapterDetector.classify("Book 1"))
    }

    @Test fun ignoresSentencesThatMentionChapters() {
        for (s in listOf(
            "他翻到第三章，发现那页被撕掉了。",
            "我们在第一章里说过，这件事并不简单，所以需要更多的耐心和时间去理解它的来龙去脉以及后续的影响。",
            "chapters of my life were long",
            "第一章的内容很精彩!",
            "",
        )) {
            assertNull(s, ChapterDetector.classify(s))
        }
    }

    @Test fun needsAtLeastTwoHeadings() {
        assertTrue(ChapterDetector.detect("第一章 开始\n正文\n").isEmpty())
        assertEquals(2, ChapterDetector.detect("第一章 开始\n正文\n第二章 继续\n更多\n").size)
    }

    @Test fun buildsChaptersParagraphsAndToc() {
        val text = "书名：测试\n作者：某人\n\n第一卷 少年\n第一章 风起\n　　第一段。\n　　第二段。\n\n第二章 云涌\n内容\n第二卷 江湖\n第三章 远行\n结尾\n"
        val book = TxtBook.build(text, "测试.txt")
        assertEquals(listOf("开头", "第一卷 少年", "第一章 风起", "第二章 云涌", "第二卷 江湖", "第三章 远行"), book.chapters.map { it.title })
        val ch1 = book.chapters[2]
        assertEquals("第一章 风起", (ch1.blocks[0] as BookBlock.Text).text)
        assertEquals(2, (ch1.blocks[0] as BookBlock.Text).heading)
        assertEquals(listOf("第一段。", "第二段。"), ch1.blocks.drop(1).map { (it as BookBlock.Text).text })
        assertEquals(listOf(0, 0, 1, 1, 0, 1), book.toc.map { it.depth })
    }

    @Test fun skipsATableOfContentsAtTheTop() {
        val sb = StringBuilder("目录\n")
        for (i in 1..5) sb.append("第").append(i).append("章 标题").append(i).append('\n')
        sb.append('\n')
        for (i in 1..5) sb.append("第").append(i).append("章 标题").append(i).append("\n正文").append(i).append("。\n")
        val book = TxtBook.build(sb.toString(), "x")
        val chapterTitles = book.chapters.map { it.title }.filter { it.startsWith("第") }
        assertEquals(5, chapterTitles.size)
        assertTrue(book.chapters.last().blocks.size >= 2)
    }

    @Test fun textWithoutHeadingsIsSplitIntoParts() {
        val para = "这是一个没有章节标题的长段落。".repeat(20) + "\n"
        val text = para.repeat(400) // ~120k chars
        val book = TxtBook.build(text, "长文.txt")
        assertTrue(book.chapters.size >= 3)
        assertTrue(book.chapters.all { it.title.startsWith("第 ") })
        assertEquals(text.count { it == '\n' }, book.chapters.sumOf { it.blocks.size })
        val small = TxtBook.build("只有一行", "短.txt")
        assertEquals(1, small.chapters.size)
        assertEquals("短.txt", small.chapters[0].title)
    }

    @Test fun positionsEncodeAndClamp() {
        val p = BookPos(3, 10, 25)
        assertEquals(p, BookPos.decode(p.encode()))
        assertNull(BookPos.decode("t:1:2"))
        assertNull(BookPos.decode("b:1:-2:3"))
        val book = TxtBook.build("第一章 a\n一二三\n第二章 b\n四五六\n", "x")
        assertEquals(BookPos(1, 1, 3), book.clamp(BookPos(9, 9, 99)))
        assertEquals(0f, book.progress(BookPos(0, 0, 0)), 0.0001f)
        assertTrue(book.progress(BookPos(1, 1, 3)) > 0.99f)
        assertEquals(1, book.tocIndexAt(BookPos(1, 1, 0)))
    }

    @Test fun sentencesForSpeech() {
        val blocks = listOf(BookBlock.Text("第一章"), BookBlock.Text("他说：“走吧。”她没回答！真的？"), BookBlock.Image("a.png", ""))
        val u = Sentences.split(blocks)
        assertEquals(listOf("第一章", "他说：“走吧。”", "她没回答！", "真的？"), u.map { it.text })
        assertEquals(1, u[1].block)
        val from = Sentences.split(blocks, BookPos(0, 1, 8))
        assertEquals("她没回答！", from.first().text)
        val long = Sentences.split(listOf(BookBlock.Text("很长，".repeat(200))))
        assertTrue(long.all { it.text.length <= 280 })
        assertEquals(600, long.sumOf { it.end - it.start })
    }
}
