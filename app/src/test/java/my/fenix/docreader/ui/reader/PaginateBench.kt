package my.fenix.docreader.ui.reader

import android.graphics.Typeface
import my.fenix.docreader.book.BookBlock
import my.fenix.docreader.book.BookPos
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Rough JVM numbers (Robolectric native text, desktop CPU): the real phone is slower, the ratios are what matter. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaginateBench {
    private val sentence = "夜色像一层薄纱，轻轻罩在城市的屋檐上，她把信折好放进外套口袋，转身走向车站。"
    private fun chapter(paragraphs: Int) = List(paragraphs) { BookBlock.Text("　　" + sentence.repeat(6)) }
    private fun style(hq: Boolean) = ReaderStyle(57f, 1.7f, Typeface.DEFAULT, 0xFF000000.toInt(), true, 31f, highQuality = hq)

    @Test fun pageTurnBackAcrossChapterBeforeAndAfter() {
        val blocks = chapter(120) // about 100k characters
        val images = ReaderImages(null)
        val w = 1000; val h = 1900
        // warm up the text stack
        runCatching { Paginator.paginate(0, chapter(5), w, h, style(true), images) }.onFailure { assumeTrue("text layout unavailable: " + it, false) }
        fun ms(f: () -> Unit): Double { val t = System.nanoTime(); f(); return (System.nanoTime() - t) / 1e6 }
        val hq = (1..3).map { ms { Paginator.paginate(1, blocks, w, h, style(true), images) } }.min()
        val simple = (1..3).map { ms { Paginator.paginate(1, blocks, w, h, style(false), images) } }.min()
        val cache = PageCache(6) { c -> Paginator.paginate(c, blocks, w, h, style(false), images) }
        cache.prefetch(2, 10)
        val hit = (1..1000).map { ms { cache.peek(1)!!.last().start } }.average()
        val pages = cache.peek(1)!!.size
        println("BENCH paginate 1 chapter (" + blocks.size + " paragraphs, " + pages + " pages): old = break strategy HIGH_QUALITY, laid out when you go back: " + "%.1f".format(hq) + " ms; new off-thread SIMPLE: " + "%.1f".format(simple) + " ms; new prefetched lookup on page back: " + "%.4f".format(hit) + " ms")
        assertTrue(hit < hq)
    }
}
