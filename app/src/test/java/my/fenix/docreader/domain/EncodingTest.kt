package my.fenix.docreader.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EncodingTest {
    private val zh = "从前有座山，山里有座庙，庙里有个老和尚在给小和尚讲故事。我们今天学习中文的阅读和写作。"
    private val zhTrad = "從前有座山，山裡有座廟，廟裡有個老和尚在給小和尚講故事。我們今天學習中文的閱讀與寫作。"

    @Test fun detectsUtf8() {
        val d = EncodingDetector.detect(zh.toByteArray(Charsets.UTF_8))
        assertEquals(TextEncoding.UTF8, d.encoding)
        assertEquals(Bom.NONE, d.bom)
    }

    @Test fun detectsUtf8Bom() {
        val bytes = Bom.UTF8.bytes + "hello 你好".toByteArray(Charsets.UTF_8)
        val d = EncodingDetector.detect(bytes)
        assertEquals(TextEncoding.UTF8, d.encoding)
        assertEquals(Bom.UTF8, d.bom)
        assertEquals("hello 你好", TextCodec.decode(bytes, null).text)
    }

    @Test fun detectsGbk() {
        val bytes = zh.toByteArray(TextEncoding.GBK.charset)
        assertEquals(TextEncoding.GBK, EncodingDetector.detect(bytes).encoding)
        assertEquals(zh, TextCodec.decode(bytes, null).text)
    }

    @Test fun detectsBig5() {
        val bytes = zhTrad.toByteArray(TextEncoding.BIG5.charset)
        assertEquals(TextEncoding.BIG5, EncodingDetector.detect(bytes).encoding)
        assertEquals(zhTrad, TextCodec.decode(bytes, null).text)
    }

    @Test fun truncatedUtf8SampleStillUtf8() {
        val full = (zh.repeat(10)).toByteArray(Charsets.UTF_8)
        val cut = full.copyOf(full.size - 1)
        assertTrue(EncodingDetector.isValidUtf8(cut, allowTruncatedEnd = true))
        assertFalse(EncodingDetector.isValidUtf8(cut, allowTruncatedEnd = false))
        assertEquals(TextEncoding.UTF8, EncodingDetector.detect(cut, truncated = true).encoding)
    }

    @Test fun detectsUtf16() {
        val le = Bom.UTF16LE.bytes + "abc 中文".toByteArray(Charsets.UTF_16LE)
        assertEquals(TextEncoding.UTF16LE, EncodingDetector.detect(le).encoding)
        val be = Bom.UTF16BE.bytes + "abc 中文".toByteArray(Charsets.UTF_16BE)
        assertEquals(TextEncoding.UTF16BE, EncodingDetector.detect(be).encoding)
        val noBom = "plain ascii text in utf16 little endian".toByteArray(Charsets.UTF_16LE)
        assertEquals(TextEncoding.UTF16LE, EncodingDetector.detect(noBom).encoding)
    }

    @Test fun asciiIsUtf8() {
        assertEquals(TextEncoding.UTF8, EncodingDetector.detect("just ascii\nlines".toByteArray()).encoding)
    }

    @Test fun lineEndingsRoundTrip() {
        val crlf = "第一行\r\n第二行\r\n".toByteArray(TextEncoding.GBK.charset)
        val decoded = TextCodec.decode(crlf, TextEncoding.GBK)
        assertEquals("\r\n", decoded.lineEnding)
        assertEquals("第一行\n第二行\n", decoded.text)
        val enc = TextCodec.encode(decoded.text, TextEncoding.GBK, Bom.NONE, decoded.lineEnding)
        assertArrayEquals(crlf, enc.bytes)
        assertEquals("\n", TextCodec.lineEndingOf("a\nb"))
    }

    @Test fun encodeKeepsBom() {
        val r = TextCodec.encode("x", TextEncoding.UTF8, Bom.UTF8, "\n")
        assertArrayEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'x'.code.toByte()), r.bytes)
    }

    @Test fun unmappableIsReported() {
        val r = TextCodec.encode("abc😀", TextEncoding.BIG5, Bom.NONE, "\n")
        assertNull(r.bytes)
        assertEquals(3, r.firstUnmappable)
        assertEquals(3, TextCodec.firstUnmappable("abc😀", TextEncoding.BIG5))
        assertEquals(-1, TextCodec.firstUnmappable("abc中", TextEncoding.GBK))
        assertNotNull(TextCodec.encode("abc😀", TextEncoding.GBK, Bom.NONE, "\n").bytes) // GB18030 covers all of Unicode
    }
}
