package my.fenix.docreader.photo

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** A photo copied into app cache once: where it is, and its upright size. */
class PhotoInfo(val file: File, val width: Int, val height: Int, val exif: Int)

/**
 * Everything slow about photos happens here, off the main thread and at most once:
 * the picture is copied from its content URI a single time, a small preview is decoded once,
 * edited thumbnails are derived from that preview and cached. Full quality is only decoded for the PDF.
 */
class PhotoStore(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val dir = File(context.cacheDir, "photos").apply { mkdirs() }
    private val gate = Semaphore(2)
    private val previews = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val thumbs = object : LruCache<Pair<String, PhotoEdit>, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Pair<String, PhotoEdit>, value: Bitmap) = value.byteCount
    }
    private val editorImages = object : LruCache<String, Bitmap>(40 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    suspend fun import(uri: Uri): PhotoInfo = withContext(Dispatchers.IO) {
        gate.withPermit {
            val f = File(dir, "p" + System.nanoTime() + ".img")
            (resolver.openInputStream(uri) ?: throw java.io.IOException("无法读取这张图片")).use { i -> f.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
            val b = PhotoBitmaps.bounds(f) ?: run { f.delete(); throw java.io.IOException("不是可识别的图片") }
            val exif = PhotoBitmaps.exifRotation(f)
            PhotoBitmaps.preview(f, exif, PREVIEW)?.let { previews.put(f.name, it) }
            val turned = exif % 180 != 0
            PhotoInfo(f, if (turned) b[1] else b[0], if (turned) b[0] else b[1], exif)
        }
    }

    private fun previewOf(info: PhotoInfo): Bitmap? =
        previews.get(info.file.name) ?: PhotoBitmaps.preview(info.file, info.exif, PREVIEW)?.also { previews.put(info.file.name, it) }

    /** A small picture with [edit] applied; cached. */
    suspend fun thumb(info: PhotoInfo, edit: PhotoEdit): Bitmap? {
        val key = info.file.name to edit
        thumbs.get(key)?.let { return it }
        return withContext(Dispatchers.Default) {
            val base = previewOf(info) ?: return@withContext null
            val out = PhotoBitmaps.apply(base.copy(Bitmap.Config.ARGB_8888, true), edit)
            thumbs.put(key, out)
            out
        }
    }

    /** The picture for the editor (about 1300 px), decoded once. */
    suspend fun editorImage(info: PhotoInfo): Bitmap? {
        editorImages.get(info.file.name)?.let { return it }
        return withContext(Dispatchers.IO) {
            PhotoBitmaps.preview(info.file, info.exif, EDITOR)?.also { editorImages.put(info.file.name, it) }
        }
    }

    fun forExport(info: PhotoInfo, edit: PhotoEdit): Bitmap? = PhotoBitmaps.forExport(info.file, info.exif, edit)

    fun forget(info: PhotoInfo) {
        info.file.delete()
        previews.remove(info.file.name)
        editorImages.remove(info.file.name)
    }

    fun clear() {
        previews.evictAll(); thumbs.evictAll(); editorImages.evictAll()
        dir.listFiles()?.forEach { it.delete() }
        File(dir.parentFile, "camera").listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val PREVIEW = 512
        const val EDITOR = 1300
    }
}
