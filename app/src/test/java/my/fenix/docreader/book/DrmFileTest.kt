package my.fenix.docreader.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class DrmFileTest {
    private fun res(name: String): File {
        val f = File.createTempFile("tmp-epub", ".epub")
        f.deleteOnExit()
        javaClass.classLoader!!.getResourceAsStream(name)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }

    @Test fun simulatedDrmFileIsRejectedWithDrmMessage() {
        try {
            EpubParser.open(res("epub/drm.epub")).close()
            fail("DRM epub must not open")
        } catch (e: EpubDrmException) {
            assertTrue(e.message!!.contains("DRM"))
        }
    }

    @Test fun normalSampleOpens() {
        EpubParser.open(res("epub/sample.epub")).use { assertEquals(3, it.book.chapters.size) }
    }
}
