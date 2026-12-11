package my.fenix.docreader.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileKindTest {
    private val pdf = "%PDF-1.7\n".toByteArray()
    private val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0, 0, 0)
    private val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())

    @Test fun extensions() {
        assertEquals("pdf", FileKinds.extensionOf("a/b/Report.PDF"))
        assertEquals("", FileKinds.extensionOf("README"))
        assertEquals(FileKind.MARKDOWN, FileKinds.fromExtension("md"))
        assertEquals(FileKind.XLSX, FileKinds.fromExtension("xlsx"))
    }

    @Test fun detectByNameAndMagic() {
        assertEquals(FileKind.PDF, FileKinds.detect("x.pdf", null, pdf))
        assertEquals(FileKind.PDF, FileKinds.detect("download", "application/octet-stream", pdf))
        assertEquals(FileKind.DOCX, FileKinds.detect("a.docx", null, zip))
        assertEquals(FileKind.PPTX, FileKinds.detect("a.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", zip))
        assertEquals(FileKind.TEXT, FileKinds.detect("notes.txt", "text/plain", "hello".toByteArray()))
        assertEquals(FileKind.MARKDOWN, FileKinds.detect("a.md", "text/plain", "# hi".toByteArray()))
    }

    @Test fun legacyOffice() {
        val k = FileKinds.detect("old.doc", "application/msword", ole)
        assertTrue(k.isLegacyOffice)
        assertTrue(FileKinds.unsupportedMessage(k).contains(".docx"))
        assertTrue(FileKinds.detect("old.xls", null, ole).isLegacyOffice)
        assertTrue(FileKinds.detect("old.ppt", null, ole).isLegacyOffice)
    }

    @Test fun sniffAndText() {
        assertEquals(FileKinds.Sniff.PDF, FileKinds.sniff(pdf))
        assertEquals(FileKinds.Sniff.ZIP, FileKinds.sniff(zip))
        assertEquals(FileKinds.Sniff.OLE, FileKinds.sniff(ole))
        assertTrue(FileKinds.looksLikeText("中文 text".toByteArray()))
        assertFalse(FileKinds.looksLikeText(byteArrayOf(0, 1, 2, 3, 0, 0, 5)))
    }
}
