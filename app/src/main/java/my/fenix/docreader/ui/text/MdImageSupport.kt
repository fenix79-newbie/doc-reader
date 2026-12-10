package my.fenix.docreader.ui.text

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.documentfile.provider.DocumentFile
import my.fenix.docreader.markdown.FsNode
import my.fenix.docreader.markdown.ImageLookup
import my.fenix.docreader.markdown.MdImageResolver
import my.fenix.docreader.markdown.MdModel
import my.fenix.docreader.markdown.MdPaths
import my.fenix.docreader.markdown.TreeDocs
import my.fenix.docreader.ui.markdown.MdImageResult

/** A folder or file of the granted tree, read through the Storage Access Framework. */
internal class SafNode(private val doc: DocumentFile, private val context: Context) : FsNode {
    override val name: String get() = doc.name.orEmpty()
    override val isDirectory: Boolean by lazy { doc.isDirectory }
    private val kids: List<FsNode> by lazy { doc.listFiles().map { SafNode(it, context) } }
    override fun children(): List<FsNode> = kids
    override fun length(): Long = doc.length()
    override fun read(): ByteArray? = context.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }

    companion object {
        fun root(context: Context, tree: Uri): SafNode? {
            val d = DocumentFile.fromTreeUri(context, tree) ?: return null
            return if (d.exists() && d.isDirectory) SafNode(d, context) else null
        }
    }
}

/** Decoded images, kept in memory (process wide, bounded). */
internal object MdImageCache {
    private val cache = object : LruCache<String, ImageBitmap>(sizeBytes()) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    private fun sizeBytes(): Int = (Runtime.getRuntime().maxMemory() / 8).coerceIn(16L shl 20, 96L shl 20).toInt()
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, value: ImageBitmap) { cache.put(key, value) }
    fun clear() = cache.evictAll()
}

/**
 * The folder permission to use for a document: the one chosen earlier for this very file if it is still
 * granted, otherwise any granted folder that contains the file. Null when none applies.
 */
internal fun grantedTreeFor(context: Context, stored: Uri?, docUri: Uri): Uri? {
    val granted = runCatching {
        context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
            .map { it.uri }
    }.getOrDefault(emptyList())
    if (stored != null && stored in granted) return stored
    return granted
        .filter { TreeDocs.treeContains(it.toString(), docUri.toString()) }
        .maxByOrNull { TreeDocs.treeIdOf(it.toString()).orEmpty().length }
}

/** Points the folder picker at the document's own folder when the provider allows it. */
internal fun pickerHint(docUri: Uri): Uri? =
    TreeDocs.parentDoc(docUri.toString())?.let { (authority, id) ->
        runCatching { DocumentsContract.buildDocumentUri(authority, id) }.getOrNull()
    }

/** Loads the images of one markdown document. Never touches the network. */
internal class MdImageSource(private val context: Context, private val docUri: Uri, private val mdName: String, private val tree: Uri?) {
    private val resolver: MdImageResolver? by lazy {
        val t = tree ?: return@lazy null
        val root = SafNode.root(context, t) ?: return@lazy null
        MdImageResolver(root, TreeDocs.relativeDir(t.toString(), docUri.toString()), mdName)
    }

    fun load(src: String): MdImageResult {
        if (MdModel.isDataUri(src)) {
            return try {
                val bytes = Base64.decode(src.substringAfter(";base64,"), Base64.DEFAULT)
                decodeSampled(bytes)?.let { MdImageResult.Loaded(it) } ?: MdImageResult.Failed("不是可识别的图片")
            } catch (e: IllegalArgumentException) {
                MdImageResult.Failed("内嵌图片损坏")
            }
        }
        // http(s) and any other URL: never fetched.
        if (!MdPaths.isLocal(src)) return MdImageResult.Remote
        val t = tree ?: return MdImageResult.NoAccess
        val r = resolver ?: return MdImageResult.NoAccess
        return when (val found = r.find(src)) {
            is ImageLookup.NotLocal -> MdImageResult.Failed("路径无效")
            is ImageLookup.NotFound -> MdImageResult.NotFound(found.path)
            is ImageLookup.Found -> {
                val key = t.toString() + "|" + found.path.joinToString("/")
                MdImageCache.get(key)?.let { return MdImageResult.Loaded(it) }
                if (found.node.length() > 30L * 1024 * 1024) return MdImageResult.Failed("图片超过 30 MB")
                val bytes = try {
                    found.node.read()
                } catch (e: Exception) {
                    return MdImageResult.Failed("读取失败：" + (e.message ?: e.javaClass.simpleName))
                } ?: return MdImageResult.Failed("读取失败")
                val bmp = decodeSampled(bytes) ?: return MdImageResult.Failed("不是可识别的图片")
                MdImageCache.put(key, bmp)
                MdImageResult.Loaded(bmp)
            }
        }
    }
}
