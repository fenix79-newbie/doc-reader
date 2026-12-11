package my.fenix.docreader.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import my.fenix.docreader.domain.FileKind
import my.fenix.docreader.domain.FileKinds
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** What the app knows about an opened document. The URI is the only handle; nothing else is kept. */
data class DocRef(
    val uri: Uri,
    val name: String,
    val mime: String?,
    val size: Long,
    val kind: FileKind,
)

class TooLargeException(val limit: Long) : IOException("too large")

class FileStore(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    /** Working copies of opened files. Cleared at start-up after a day. */
    private val openDir: File get() = File(context.cacheDir, "open").apply { mkdirs() }
    val scratchDir: File get() = File(context.cacheDir, "scratch").apply { mkdirs() }

    fun describe(uri: Uri, mimeHint: String? = null): DocRef {
        var name: String? = null
        var size = -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        }
        if (name.isNullOrBlank()) name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
        val mime = runCatching { resolver.getType(uri) }.getOrNull() ?: mimeHint
        val head = readHead(uri, 2048)
        val kind = FileKinds.detect(name, mime, head)
        return DocRef(uri, name ?: "未命名", mime, size, kind)
    }

    fun readHead(uri: Uri, n: Int): ByteArray = try {
        open(uri).use { input ->
            val buf = ByteArray(n)
            var off = 0
            while (off < n) {
                val r = input.read(buf, off, n - off)
                if (r < 0) break
                off += r
            }
            buf.copyOf(off)
        }
    } catch (_: Exception) {
        ByteArray(0)
    }

    fun open(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())

    fun readAll(uri: Uri, limit: Long): ByteArray = open(uri).use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            total += r
            if (total > limit) throw TooLargeException(limit)
            out.write(buf, 0, r)
        }
        out.toByteArray()
    }

    /** Copies a document into the private cache so PDF and zip readers get a seekable file. */
    fun copyToCache(uri: Uri, extension: String): File {
        val name = sha1(uri.toString()) + "." + extension.ifBlank { "bin" }
        val dest = File(openDir, name)
        val tmp = File(openDir, "$name.part")
        open(uri).use { input -> tmp.outputStream().use { input.copyTo(it, 256 * 1024) } }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) throw IOException("rename")
        return dest
    }

    fun cleanStaleCache() {
        val cutoff = System.currentTimeMillis() - 24L * 3600L * 1000L
        listOf(openDir, scratchDir).forEach { dir ->
            dir.listFiles()?.forEach { f -> if (f.lastModified() < cutoff) f.deleteRecursively() }
        }
    }

    /** Whether the provider says this document can be written in place. */
    fun canWrite(uri: Uri): Boolean {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.path?.let { File(it).canWrite() } == true
        val persisted = resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        val flags = runCatching {
            resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null
            }
        }.getOrNull()
        val supports = flags != null && (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0
        if (supports && persisted) return true
        if (supports) {
            return context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED || persisted
        }
        return false
    }

    /**
     * Replaces the content of [uri]. "wt" truncates; some providers only know "w", which on old
     * providers may not truncate, so the shorter-file case is checked against the written length.
     */
    fun overwrite(uri: Uri, writer: (OutputStream) -> Unit) {
        val modes = listOf("wt", "rwt", "w")
        var last: Exception? = null
        for (mode in modes) {
            try {
                val out = resolver.openOutputStream(uri, mode) ?: continue
                out.use { writer(it) }
                return
            } catch (e: IllegalArgumentException) {
                last = e
            } catch (e: FileNotFoundException) {
                last = e
            } catch (e: UnsupportedOperationException) {
                last = e
            }
        }
        throw IOException("无法写入这个文件", last)
    }

    fun writeNew(uri: Uri, writer: (OutputStream) -> Unit) = overwrite(uri, writer)

    /** Keeps access across restarts when the picker allowed it. Returns whether it stuck. */
    fun persist(uri: Uri, intentFlags: Int): Boolean {
        val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val wanted = intentFlags and readWrite
        if (wanted == 0) return false
        return try {
            resolver.takePersistableUriPermission(uri, wanted)
            true
        } catch (_: SecurityException) {
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun release(uri: Uri) {
        runCatching {
            resolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun hasPersisted(uri: Uri): Boolean = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
