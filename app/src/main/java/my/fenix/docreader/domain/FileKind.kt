package my.fenix.docreader.domain

import java.util.Locale

enum class FileKind(val label: String) {
    PDF("PDF"),
    TEXT("文本"),
    MARKDOWN("Markdown"),
    DOCX("Word"),
    XLSX("Excel"),
    PPTX("PowerPoint"),
    EPUB("EPUB"),
    LEGACY_DOC("旧版 Word (.doc)"),
    LEGACY_XLS("旧版 Excel (.xls)"),
    LEGACY_PPT("旧版 PowerPoint (.ppt)"),
    UNKNOWN("未知"),
    ;

    val isLegacyOffice: Boolean get() = this == LEGACY_DOC || this == LEGACY_XLS || this == LEGACY_PPT
    val isEditableText: Boolean get() = this == TEXT || this == MARKDOWN
}

object FileKinds {
    private val textExtensions = setOf(
        "txt", "text", "log", "csv", "tsv", "ini", "conf", "cfg", "json", "xml", "yaml", "yml",
        "properties", "srt", "lrc", "nfo", "kt", "java", "py", "js", "ts", "html", "htm", "css", "sh", "bat",
    )
    private val markdownExtensions = setOf("md", "markdown", "mdown", "mkd", "mkdn")

    fun extensionOf(name: String?): String {
        val n = name?.substringAfterLast('/')?.trim().orEmpty()
        val dot = n.lastIndexOf('.')
        if (dot <= 0 || dot == n.length - 1) return ""
        return n.substring(dot + 1).lowercase(Locale.ROOT)
    }

    fun fromExtension(ext: String): FileKind? = when (ext) {
        "pdf" -> FileKind.PDF
        in markdownExtensions -> FileKind.MARKDOWN
        in textExtensions -> FileKind.TEXT
        "docx", "docm", "dotx" -> FileKind.DOCX
        "xlsx", "xlsm", "xltx" -> FileKind.XLSX
        "pptx", "pptm", "ppsx", "potx" -> FileKind.PPTX
        "epub" -> FileKind.EPUB
        "doc", "dot", "wps" -> FileKind.LEGACY_DOC
        "xls", "xlt", "et" -> FileKind.LEGACY_XLS
        "ppt", "pps", "pot", "dps" -> FileKind.LEGACY_PPT
        else -> null
    }

    fun fromMime(mime: String?): FileKind? {
        val m = mime?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim() ?: return null
        return when {
            m == "application/pdf" -> FileKind.PDF
            m == "application/epub+zip" -> FileKind.EPUB
            m == "text/markdown" || m == "text/x-markdown" -> FileKind.MARKDOWN
            m.endsWith("wordprocessingml.document") -> FileKind.DOCX
            m.endsWith("spreadsheetml.sheet") -> FileKind.XLSX
            m.endsWith("presentationml.presentation") || m.endsWith("presentationml.slideshow") -> FileKind.PPTX
            m == "application/msword" -> FileKind.LEGACY_DOC
            m == "application/vnd.ms-excel" -> FileKind.LEGACY_XLS
            m == "application/vnd.ms-powerpoint" -> FileKind.LEGACY_PPT
            m.startsWith("text/") -> FileKind.TEXT
            else -> null
        }
    }

    /**
     * Decides the kind from the first bytes, the display name and the MIME type, in that order of trust.
     * Magic bytes win because file managers often send application/octet-stream or a wrong extension.
     */
    fun detect(name: String?, mime: String?, head: ByteArray): FileKind {
        val ext = extensionOf(name)
        val byExt = fromExtension(ext)
        val byMime = fromMime(mime)
        val sniff = sniff(head)
        return when (sniff) {
            Sniff.PDF -> FileKind.PDF
            Sniff.ZIP -> when {
                byExt == FileKind.DOCX || byExt == FileKind.XLSX || byExt == FileKind.PPTX || byExt == FileKind.EPUB -> byExt
                byMime == FileKind.DOCX || byMime == FileKind.XLSX || byMime == FileKind.PPTX || byMime == FileKind.EPUB -> byMime
                // An EPUB starts with a stored "mimetype" entry saying so.
                String(head, Charsets.ISO_8859_1).contains("mimetypeapplication/epub+zip") -> FileKind.EPUB
                else -> FileKind.UNKNOWN
            }
            Sniff.OLE -> when {
                byExt?.isLegacyOffice == true -> byExt
                byMime?.isLegacyOffice == true -> byMime
                // An OLE file that claims to be docx/xlsx/pptx is the old format renamed.
                byExt == FileKind.DOCX -> FileKind.LEGACY_DOC
                byExt == FileKind.XLSX -> FileKind.LEGACY_XLS
                byExt == FileKind.PPTX -> FileKind.LEGACY_PPT
                else -> FileKind.LEGACY_DOC
            }
            Sniff.OTHER -> when {
                byExt == FileKind.MARKDOWN || byMime == FileKind.MARKDOWN -> FileKind.MARKDOWN
                byExt == FileKind.TEXT -> FileKind.TEXT
                byExt != null && byExt != FileKind.PDF && !byExt.isLegacyOffice &&
                    byExt != FileKind.DOCX && byExt != FileKind.XLSX && byExt != FileKind.PPTX && byExt != FileKind.EPUB -> byExt
                byMime == FileKind.TEXT -> FileKind.TEXT
                looksLikeText(head) -> FileKind.TEXT
                else -> byExt ?: byMime ?: FileKind.UNKNOWN
            }
        }
    }

    enum class Sniff { PDF, ZIP, OLE, OTHER }

    fun sniff(head: ByteArray): Sniff {
        if (head.size >= 4 && head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() && head[2] == 0x03.toByte() && head[3] == 0x04.toByte()) {
            return Sniff.ZIP
        }
        val ole = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        if (head.size >= 8 && (0 until 8).all { head[it] == ole[it] }) return Sniff.OLE
        // %PDF- may follow a little junk; the spec allows it within the first 1024 bytes.
        val limit = minOf(head.size, 1024) - 5
        for (i in 0..limit) {
            if (head[i] == '%'.code.toByte() && head[i + 1] == 'P'.code.toByte() && head[i + 2] == 'D'.code.toByte() &&
                head[i + 3] == 'F'.code.toByte() && head[i + 4] == '-'.code.toByte()
            ) {
                return Sniff.PDF
            }
        }
        return Sniff.OTHER
    }

    /** Text has no NUL bytes outside UTF-16 and few control characters. */
    fun looksLikeText(head: ByteArray): Boolean {
        if (head.isEmpty()) return true
        if (head.size >= 2 && ((head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) || (head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()))) {
            return true
        }
        var bad = 0
        for (b in head) {
            val v = b.toInt() and 0xFF
            if (v == 0) return false
            if (v < 0x09 || (v in 0x0E..0x1F && v != 0x1B)) bad++
        }
        return bad * 50 < head.size
    }

    fun unsupportedMessage(kind: FileKind): String = when (kind) {
        FileKind.LEGACY_DOC -> "这是旧版 Word 文件（.doc）。本应用只支持 .docx，请在电脑上用 Word 或 WPS「另存为 .docx」后再打开。"
        FileKind.LEGACY_XLS -> "这是旧版 Excel 文件（.xls）。本应用只支持 .xlsx，请在电脑上用 Excel 或 WPS「另存为 .xlsx」后再打开。"
        FileKind.LEGACY_PPT -> "这是旧版 PowerPoint 文件（.ppt）。本应用只支持 .pptx，请在电脑上用 PowerPoint 或 WPS「另存为 .pptx」后再打开。"
        else -> "不支持这种文件。支持：PDF、TXT、Markdown、EPUB、DOCX、XLSX、PPTX。"
    }
}
