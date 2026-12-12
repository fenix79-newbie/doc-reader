package my.fenix.docreader.ui.reader

import my.fenix.docreader.book.Book
import my.fenix.docreader.book.BookBlock
import my.fenix.docreader.book.BookPos
import my.fenix.docreader.book.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageCacheBench {
    private fun pages(chapter: Int, n: Int) = List(n) { ReaderPage(emptyList(), BookPos(chapter, it, 0)) }

    @Test fun neighboursAreReadyAfterPrefetch() {
        var calls = 0
        val cache = PageCache(6) { c -> calls++; pages(c, 3) }
        cache.get(5)
        cache.prefetch(5, 20)
        assertNotNull(cache.peek(4)); assertNotNull(cache.peek(6)); assertNotNull(cache.peek(7))
        assertEquals(4, calls)
        cache.get(4); cache.get(6) // turning back or across a boundary: no new layout
        assertEquals(4, calls)
    }

    @Test fun oldEntriesAreEvicted() {
        val cache = PageCache(3) { c -> pages(c, 1) }
        for (c in 0..5) cache.get(c)
        assertNull(cache.peek(0)); assertNotNull(cache.peek(5))
    }

    @Test fun pageOfIsBinarySearch() {
        val ps = List(500) { ReaderPage(emptyList(), BookPos(0, it, 0)) }
        assertEquals(0, Paginator.pageOf(ps, BookPos(0, 0, 0)))
        assertEquals(250, Paginator.pageOf(ps, BookPos(0, 250, 3)))
        assertEquals(499, Paginator.pageOf(ps, BookPos(3, 0, 0)))
    }

    /** Old progress() summed every earlier block on each draw; the new one is a table lookup. */
    @Test fun progressBeforeAndAfter() {
        val chapters = List(3000) { c -> Chapter("第" + c + "章", List(60) { BookBlock.Text("　　" + "字".repeat(80)) }) }
        val book = Book("t", null, chapters, emptyList())
        fun old(pos: BookPos): Float {
            var n = 0L
            for (ci in 0 until pos.chapter) n += book.chapters[ci].blocks.sumOf { (it as? BookBlock.Text)?.text?.length?.toLong() ?: 1L }
            val ch = book.chapters[pos.chapter]
            for (bi in 0 until pos.block) n += (ch.blocks[bi] as? BookBlock.Text)?.text?.length?.toLong() ?: 1L
            return (n.toDouble() / book.totalChars).toFloat()
        }
        val pos = BookPos(2900, 30, 5)
        assertEquals(old(pos), book.progress(pos), 1e-6f)
        book.progress(pos) // build tables
        val runs = 200
        var t0 = System.nanoTime(); var sink = 0f
        repeat(runs) { sink += old(pos) }
        val oldMs = (System.nanoTime() - t0) / 1e6 / runs
        t0 = System.nanoTime()
        repeat(runs) { sink += book.progress(pos) }
        val newMs = (System.nanoTime() - t0) / 1e6 / runs
        println("BENCH progress() per page draw, 3000 chapters x 60 paragraphs: before " + "%.3f".format(oldMs) + " ms, after " + "%.5f".format(newMs) + " ms (sink " + sink + ")")
        assertTrue(newMs < oldMs)
    }
}
