package my.fenix.docreader.office

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.Closeable
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

class OfficeFormatException(message: String) : IOException(message)

/** Raised inside a SAX handler to stop parsing early once a size limit is hit. */
class StopParsing : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

data class Rel(val id: String, val type: String, val target: String, val external: Boolean)

/**
 * Read-only access to an Office Open XML package (a zip). Every read is bounded so a zip bomb or a
 * huge part cannot exhaust memory.
 */
class OoxmlPackage(file: File) : Closeable {
    private val zip: ZipFile = try {
        ZipFile(file)
    } catch (e: Exception) {
        throw OfficeFormatException("文件已损坏，或不是 Office 文档（无法作为 zip 打开）。")
    }
    private val names: Map<String, String> = buildMap {
        val entries = zip.entries()
        var count = 0
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (++count > MAX_ENTRIES) throw OfficeFormatException("文档包含的部件太多，无法打开。")
            put(e.name.trimStart('/').lowercase(), e.name)
        }
    }

    fun has(path: String): Boolean = names.containsKey(path.trimStart('/').lowercase())

    fun stream(path: String, limit: Long = MAX_PART_BYTES): InputStream? {
        val real = names[path.trimStart('/').lowercase()] ?: return null
        val entry = zip.getEntry(real) ?: return null
        return LimitedInputStream(zip.getInputStream(entry), limit)
    }

    fun read(path: String, limit: Long = MAX_PART_BYTES): ByteArray? = stream(path, limit)?.use { it.readBytes() }

    /** Relationships of a part, keyed by id. Targets are resolved to package paths. */
    fun rels(partPath: String): Map<String, Rel> {
        val dir = partPath.substringBeforeLast('/', "")
        val file = partPath.substringAfterLast('/')
        val relsPath = (if (dir.isEmpty()) "" else "$dir/") + "_rels/$file.rels"
        val input = stream(relsPath) ?: return emptyMap()
        val out = LinkedHashMap<String, Rel>()
        input.use {
            Sax.parse(it, object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                    if (Sax.name(localName, qName) != "Relationship") return
                    val id = Sax.attr(attributes, "Id") ?: return
                    val target = Sax.attr(attributes, "Target") ?: return
                    val type = Sax.attr(attributes, "Type").orEmpty()
                    val external = Sax.attr(attributes, "TargetMode").equals("External", ignoreCase = true)
                    out[id] = Rel(id, type, if (external) target else resolve(dir, target), external)
                }
            })
        }
        return out
    }

    override fun close() = zip.close()

    companion object {
        const val MAX_ENTRIES = 20_000
        const val MAX_PART_BYTES = 200L * 1024 * 1024

        /** Resolves a relationship target against the folder of the source part. */
        fun resolve(baseDir: String, target: String): String {
            val t = target.replace('\\', '/')
            val raw = if (t.startsWith("/")) t.trimStart('/') else (if (baseDir.isEmpty()) t else "$baseDir/$t")
            val parts = ArrayList<String>()
            for (p in raw.split('/')) {
                when (p) {
                    "", "." -> Unit
                    ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                    else -> parts.add(java.net.URLDecoder.decode(p.replace("+", "%2B"), "UTF-8"))
                }
            }
            return parts.joinToString("/")
        }
    }
}

class LimitedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0 && ++count > limit) throw OfficeFormatException("文档中的某个部件太大，已停止读取。")
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            count += n
            if (count > limit) throw OfficeFormatException("文档中的某个部件太大，已停止读取。")
        }
        return n
    }
}

object Sax {
    private val factory: SAXParserFactory by lazy {
        SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
    }

    fun parse(input: InputStream, handler: DefaultHandler) {
        val parser = factory.newSAXParser()
        try {
            parser.parse(InputSource(input), handler)
        } catch (_: StopParsing) {
            // A size limit was reached; what was read so far is kept.
        } catch (e: OfficeFormatException) {
            throw e
        } catch (e: org.xml.sax.SAXException) {
            val cause = e.exception
            if (cause is StopParsing) return
            if (cause is OfficeFormatException) throw cause
            throw OfficeFormatException("文档内容格式有误：" + (e.message ?: "XML"))
        }
    }

    /** Local element name, whether or not the parser reports namespaces. */
    fun name(localName: String?, qName: String?): String =
        if (!localName.isNullOrEmpty()) localName else qName.orEmpty().substringAfter(':')

    /** Attribute by local name, ignoring the prefix (w:val, r:id, val...). */
    fun attr(attributes: Attributes, local: String): String? {
        for (i in 0 until attributes.length) {
            val ln = attributes.getLocalName(i)
            val name = if (!ln.isNullOrEmpty()) ln else attributes.getQName(i).substringAfter(':')
            if (name == local) return attributes.getValue(i)
        }
        return null
    }

    /** Attribute in the relationships namespace (r:id, r:embed). */
    fun relAttr(attributes: Attributes, local: String): String? {
        for (i in 0 until attributes.length) {
            val ns = attributes.getURI(i).orEmpty()
            val ln = attributes.getLocalName(i)
            val q = attributes.getQName(i)
            val name = if (!ln.isNullOrEmpty()) ln else q.substringAfter(':')
            if (name == local && (ns.contains("relationships") || q.startsWith("r:"))) return attributes.getValue(i)
        }
        return null
    }

    fun isOn(attributes: Attributes): Boolean {
        val v = attr(attributes, "val") ?: return true
        return v != "0" && !v.equals("false", true) && !v.equals("off", true) && !v.equals("none", true)
    }
}
