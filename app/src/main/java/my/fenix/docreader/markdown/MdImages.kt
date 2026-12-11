package my.fenix.docreader.markdown

import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale

/** A folder or file in the tree the user granted. The Android side wraps DocumentFile; tests use a fake. */
interface FsNode {
    val name: String
    val isDirectory: Boolean
    fun children(): List<FsNode>
    fun length(): Long
    fun read(): ByteArray?
}

/** Where markdown image paths point: pure string work, no Android types. */
object MdPaths {
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    /** True for http(s), data: and any other URL-like source; those are never loaded from the folder. */
    fun isLocal(src: String): Boolean {
        val s = src.trim()
        return s.isNotEmpty() && !MdModel.isRemote(s) && !MdModel.isDataUri(s) && !scheme.containsMatchIn(s)
    }

    /**
     * Resolves [src] against the folder [baseDir] (path segments from the granted folder's root).
     * Handles ./, ../ (never above the root), %XX escapes, Chinese names and Windows slashes.
     * Returns null for URLs, absolute paths and anything that would leave the folder.
     */
    fun resolve(baseDir: List<String>, src: String): List<String>? {
        if (!isLocal(src)) return null
        val clean = src.trim().substringBefore('#').substringBefore('?').replace('\\', '/')
        if (clean.isEmpty() || clean.startsWith("/")) return null
        val out = ArrayList(baseDir)
        for (raw in clean.split('/')) {
            if (raw.isEmpty() || raw == ".") continue
            val p = try {
                URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
            } catch (e: IllegalArgumentException) {
                raw
            }
            if (p.contains('/') || p.contains('\u0000')) return null
            when (p) {
                "." -> Unit
                ".." -> if (raw == "..") {
                    if (out.isEmpty()) return null
                    out.removeAt(out.size - 1)
                } else {
                    return null // %2e%2e: refuse
                }
                else -> out.add(p)
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }
}

/** Understands SAF document / tree URIs well enough to find a file's folder inside a granted tree. */
object TreeDocs {
    const val EXTERNAL = "com.android.externalstorage.documents"
    private const val DOWNLOADS = "com.android.providers.downloads.documents"

    private fun segmentsOf(uri: String): List<String> {
        val afterScheme = uri.substringAfter("://", "")
        if (afterScheme.isEmpty()) return emptyList()
        return afterScheme.substringBefore('?').split('/').drop(1)
    }

    private fun dec(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        s
    }

    fun authorityOf(uri: String): String = uri.substringAfter("://", "").substringBefore('/').substringBefore('?')

    /** The document id of a document URI, or of a tree URI's root. */
    fun docIdOf(uri: String): String? {
        val seg = segmentsOf(uri)
        val d = seg.lastIndexOf("document")
        if (d >= 0 && d + 1 < seg.size) return dec(seg[d + 1])
        val t = seg.indexOf("tree")
        if (t >= 0 && t + 1 < seg.size) return dec(seg[t + 1])
        return null
    }

    /** The root document id of a tree URI. */
    fun treeIdOf(uri: String): String? {
        val seg = segmentsOf(uri)
        val t = seg.indexOf("tree")
        return if (t >= 0 && t + 1 < seg.size) dec(seg[t + 1]) else null
    }

    /** Maps provider-specific ids to external-storage ids where possible, so a Downloads "raw:" path matches a "primary:" tree. */
    private fun normalized(authority: String, id: String): Pair<String, String> {
        if (authority == DOWNLOADS && id.startsWith("raw:/storage/emulated/0/")) {
            return EXTERNAL to ("primary:" + id.removePrefix("raw:/storage/emulated/0/"))
        }
        if (authority == DOWNLOADS && id.startsWith("raw:/")) return DOWNLOADS to id.removePrefix("raw:")
        return authority to id
    }

    /**
     * The folder of [docUri] as path segments below the root of [treeUri]. Null when that cannot be known:
     * the document is outside the tree, or the provider does not use path-like ids.
     */
    fun relativeDir(treeUri: String, docUri: String): List<String>? {
        val (ta, tid) = normalized(authorityOf(treeUri), treeIdOf(treeUri) ?: return null)
        val (da, did) = normalized(authorityOf(docUri), docIdOf(docUri) ?: return null)
        if (ta != da) return null
        val rest = when {
            did == tid -> return null
            tid.endsWith(":") && did.startsWith(tid) -> did.removePrefix(tid)
            did.startsWith("$tid/") -> did.removePrefix("$tid/")
            else -> return null
        }
        val parts = rest.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        return parts.dropLast(1)
    }

    /** Known to be inside the tree (see [relativeDir]). */
    fun treeContains(treeUri: String, docUri: String): Boolean = relativeDir(treeUri, docUri) != null

    /** Both ids are comparable (same provider family) yet the document is not under the tree. */
    fun isKnownOutside(treeUri: String, docUri: String): Boolean {
        val (ta, _) = normalized(authorityOf(treeUri), treeIdOf(treeUri) ?: return false)
        val (da, did) = normalized(authorityOf(docUri), docIdOf(docUri) ?: return false)
        if (ta != da) return false
        if (!did.contains(':') && ta == EXTERNAL) return false
        return relativeDir(treeUri, docUri) == null
    }

    /** Authority and id of the folder holding [docUri], for pointing the folder picker at it. Null if the id has no path. */
    fun parentDoc(docUri: String): Pair<String, String>? {
        val (a, id) = normalized(authorityOf(docUri), docIdOf(docUri) ?: return null)
        if (a != EXTERNAL) return null
        val colon = id.indexOf(':')
        if (colon < 0) return null
        val slash = id.lastIndexOf('/')
        return if (slash > colon) a to id.substring(0, slash) else a to id.substring(0, colon + 1)
    }
}

/** Child lookup that tolerates case and Unicode form differences (common with Chinese names). */
object TreeLookup {
    private fun key(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase(Locale.ROOT)

    fun child(dir: FsNode, name: String): FsNode? {
        if (!dir.isDirectory) return null
        val kids = dir.children()
        return kids.firstOrNull { it.name == name } ?: kids.firstOrNull { key(it.name) == key(name) }
    }

    fun walk(root: FsNode, segments: List<String>): FsNode? {
        var node: FsNode = root
        for (s in segments) node = child(node, s) ?: return null
        return node
    }

    /** Breadth-first search for a file called [fileName]; returns the folder path that holds it. Bounded. */
    fun locateParent(root: FsNode, fileName: String, maxNodes: Int = 3000, maxDepth: Int = 5): List<String>? {
        val queue = ArrayDeque<Pair<FsNode, List<String>>>()
        queue.add(root to emptyList())
        var seen = 0
        while (queue.isNotEmpty() && seen < maxNodes) {
            val (dir, path) = queue.removeFirst()
            val kids = dir.children()
            seen += kids.size
            if (kids.any { !it.isDirectory && key(it.name) == key(fileName) }) return path
            if (path.size < maxDepth) kids.filter { it.isDirectory }.forEach { queue.add(it to (path + it.name)) }
        }
        return null
    }
}

sealed class ImageLookup {
    class Found(val node: FsNode, val path: List<String>) : ImageLookup()
    class NotFound(val path: String) : ImageLookup()
    object NotLocal : ImageLookup()
}

/**
 * Finds the file a markdown image points to, inside the folder the user granted. [relativeDir] is the
 * markdown file's own folder below that root when it is known; otherwise the root is assumed to be the
 * markdown file's folder, with a bounded search for the markdown file as a fallback.
 */
class MdImageResolver(private val root: FsNode, private val relativeDir: List<String>?, private val mdName: String) {
    private val located: List<String>? by lazy { if (relativeDir == null) TreeLookup.locateParent(root, mdName) else null }

    fun find(src: String): ImageLookup {
        if (!MdPaths.isLocal(src)) return ImageLookup.NotLocal
        val bases = ArrayList<List<String>>()
        bases.add(relativeDir ?: emptyList())
        if (relativeDir == null) located?.takeIf { it.isNotEmpty() }?.let { bases.add(it) }
        var firstPath: List<String>? = null
        for (base in bases) {
            val path = MdPaths.resolve(base, src) ?: continue
            if (firstPath == null) firstPath = path
            TreeLookup.walk(root, path)?.takeIf { !it.isDirectory }?.let { return ImageLookup.Found(it, path) }
        }
        // The user may have granted a sub-folder of the document's folder (for example just "images"):
        // try the path with its leading folders dropped.
        val full = firstPath ?: MdPaths.resolve(emptyList(), src) ?: return ImageLookup.NotLocal
        for (k in 1 until full.size) {
            val rest = full.drop(k)
            TreeLookup.walk(root, rest)?.takeIf { !it.isDirectory }?.let { return ImageLookup.Found(it, rest) }
        }
        return ImageLookup.NotFound(full.joinToString("/"))
    }
}
