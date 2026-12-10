package my.fenix.docreader.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import my.fenix.docreader.domain.FileKind
import my.fenix.docreader.domain.JsonMini
import java.io.File

data class RecentEntry(
    val uri: String,
    val name: String,
    val kind: FileKind,
    val openedAt: Long,
    val persisted: Boolean,
)

/** Recent files and last reading positions. Only URIs, names and positions are stored, never passwords. */
class RecentStore(context: Context) {
    private val prefs = context.getSharedPreferences("recents", Context.MODE_PRIVATE)

    fun list(): List<RecentEntry> {
        val raw = prefs.getString(KEY_LIST, null) ?: return emptyList()
        val arr = runCatching { JsonMini.parse(raw) as? List<*> }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { item ->
            @Suppress("UNCHECKED_CAST")
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            RecentEntry(
                uri = JsonMini.str(m, "uri") ?: return@mapNotNull null,
                name = JsonMini.str(m, "name") ?: "未命名",
                kind = runCatching { FileKind.valueOf(JsonMini.str(m, "kind") ?: "") }.getOrDefault(FileKind.UNKNOWN),
                openedAt = JsonMini.long(m, "at") ?: 0L,
                persisted = JsonMini.bool(m, "persisted"),
            )
        }
    }

    fun touch(uri: Uri, name: String, kind: FileKind, persisted: Boolean) {
        val key = uri.toString()
        val old = list().filterNot { it.uri == key }
        val keepPersisted = persisted || list().firstOrNull { it.uri == key }?.persisted == true
        val updated = listOf(RecentEntry(key, name, kind, System.currentTimeMillis(), keepPersisted)) + old
        save(updated.take(MAX))
    }

    fun remove(uri: String) = save(list().filterNot { it.uri == uri })

    fun clear() = save(emptyList())

    private fun save(list: List<RecentEntry>) {
        val json = JsonMini.encode(
            list.map {
                mapOf("uri" to it.uri, "name" to it.name, "kind" to it.kind.name, "at" to it.openedAt, "persisted" to it.persisted)
            },
        )
        prefs.edit().putString(KEY_LIST, json).apply()
    }

    fun position(uri: Uri): String? = prefs.getString(posKey(uri), null)

    fun savePosition(uri: Uri, value: String) {
        prefs.edit().putString(posKey(uri), value).apply()
    }

    private fun posKey(uri: Uri) = "pos:" + uri.toString()

    companion object {
        private const val KEY_LIST = "list"
        private const val MAX = 40
    }
}

enum class ReadingMode(val label: String) { NORMAL("正常"), NIGHT("夜间"), SEPIA("护眼") }

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var readingMode: ReadingMode
        get() = runCatching { ReadingMode.valueOf(prefs.getString("mode", null) ?: "") }.getOrDefault(ReadingMode.NORMAL)
        set(v) = prefs.edit().putString("mode", v.name).apply()

    var textSizeSp: Float
        get() = prefs.getFloat("text_size", 17f)
        set(v) = prefs.edit().putFloat("text_size", v.coerceIn(10f, 36f)).apply()

    var betaUpdates: Boolean
        get() = prefs.getBoolean("beta", false)
        set(v) = prefs.edit().putBoolean("beta", v).apply()

    var lastInstallError: String?
        get() = prefs.getString("install_error", null)
        set(v) = prefs.edit().putString("install_error", v).apply()
}

/** Handwritten signatures the user chose to keep. App-private storage only, never shared or uploaded. */
class SignatureStore(context: Context) {
    private val dir = File(context.filesDir, "signatures").apply { mkdirs() }

    fun list(): List<File> = dir.listFiles { f -> f.name.endsWith(".png") }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun save(bitmap: Bitmap): File {
        val f = File(dir, "sig-" + System.currentTimeMillis() + ".png")
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    fun delete(file: File) {
        if (file.parentFile == dir) file.delete()
    }

    fun load(file: File): Bitmap? = BitmapFactory.decodeFile(file.absolutePath)
}
