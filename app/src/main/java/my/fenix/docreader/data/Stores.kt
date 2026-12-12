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
    private val prefs = context.getSharedPreferences("signature_names", Context.MODE_PRIVATE)

    fun list(): List<File> = dir.listFiles { f -> f.name.endsWith(".png") }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun save(bitmap: Bitmap, name: String? = null): File {
        val f = File(dir, "sig-" + System.currentTimeMillis() + ".png")
        f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        name?.takeIf { it.isNotBlank() }?.let { rename(f, it) }
        return f
    }

    /** The name the user gave, or a default based on the date it was saved. */
    fun nameOf(file: File): String = prefs.getString(file.name, null) ?: ("签名 " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(file.lastModified())))

    fun rename(file: File, name: String) {
        if (file.parentFile != dir) return
        prefs.edit().putString(file.name, name.trim().take(40)).apply()
    }

    fun delete(file: File) {
        if (file.parentFile == dir) {
            file.delete()
            prefs.edit().remove(file.name).apply()
        }
    }

    fun load(file: File): Bitmap? = BitmapFactory.decodeFile(file.absolutePath)
}

/** Look of the novel / EPUB reader. */
enum class ReaderTheme(val label: String, val background: Long, val text: Long, val muted: Long) {
    DAY("白天", 0xFFFFFFFF, 0xFF1E1E1E, 0xFF808080),
    SEPIA("护眼", 0xFFF4ECD8, 0xFF4A3B2A, 0xFF8A7A65),
    GREEN("豆沙绿", 0xFFCCE8CF, 0xFF233325, 0xFF5E7560),
    PAPER("羊皮纸", 0xFFE8DCC0, 0xFF3B2F1E, 0xFF7D6C52),
    NIGHT("夜间", 0xFF121212, 0xFFB8B8B8, 0xFF707070),
}

enum class ReaderFont(val label: String) { SYSTEM("系统默认"), SERIF("宋体风格"), SANS("黑体风格"), NOTO("内置思源黑体"), MONO("等宽") }

/** All reader settings as one value. Changing the theme goes through [withTheme], which touches nothing else. */
data class ReaderSettings(
    val textSize: Float = 19f,
    val lineSpacing: Float = 1.7f,
    val marginDp: Float = 22f,
    val theme: ReaderTheme = ReaderTheme.SEPIA,
    val font: ReaderFont = ReaderFont.SYSTEM,
    val paged: Boolean = true,
    val indent: Boolean = true,
    val ttsRate: Float = 1f,
    val ttsPitch: Float = 1f,
) {
    fun withTheme(t: ReaderTheme): ReaderSettings = copy(theme = t)
}

class ReaderPrefs(context: Context) {
    private val store = context.getSharedPreferences("reader", Context.MODE_PRIVATE)

    fun load(): ReaderSettings = ReaderSettings(
        textSize = textSize, lineSpacing = lineSpacing, marginDp = marginDp, theme = theme, font = font,
        paged = paged, indent = indent, ttsRate = ttsRate, ttsPitch = ttsPitch,
    )

    /** Writes every setting (used by tests and restores); normal changes write one key each. */
    fun saveAll(s: ReaderSettings) {
        textSize = s.textSize; lineSpacing = s.lineSpacing; marginDp = s.marginDp; theme = s.theme; font = s.font
        paged = s.paged; indent = s.indent; ttsRate = s.ttsRate; ttsPitch = s.ttsPitch
    }

    private val prefs get() = store

    var textSize: Float
        get() = prefs.getFloat("size", 19f)
        set(v) = prefs.edit().putFloat("size", v.coerceIn(12f, 36f)).apply()
    var lineSpacing: Float
        get() = prefs.getFloat("spacing", 1.7f)
        set(v) = prefs.edit().putFloat("spacing", v.coerceIn(1.1f, 2.6f)).apply()
    var marginDp: Float
        get() = prefs.getFloat("margin", 22f)
        set(v) = prefs.edit().putFloat("margin", v.coerceIn(4f, 56f)).apply()
    var theme: ReaderTheme
        get() = runCatching { ReaderTheme.valueOf(prefs.getString("theme", null) ?: "") }.getOrDefault(ReaderTheme.SEPIA)
        set(v) = prefs.edit().putString("theme", v.name).apply()
    var font: ReaderFont
        get() = runCatching { ReaderFont.valueOf(prefs.getString("font", null) ?: "") }.getOrDefault(ReaderFont.SYSTEM)
        set(v) = prefs.edit().putString("font", v.name).apply()
    var paged: Boolean
        get() = prefs.getBoolean("paged", true)
        set(v) = prefs.edit().putBoolean("paged", v).apply()
    var indent: Boolean
        get() = prefs.getBoolean("indent", true)
        set(v) = prefs.edit().putBoolean("indent", v).apply()
    var ttsRate: Float
        get() = prefs.getFloat("tts_rate", 1f)
        set(v) = prefs.edit().putFloat("tts_rate", v.coerceIn(0.5f, 2.5f)).apply()
    var ttsPitch: Float
        get() = prefs.getFloat("tts_pitch", 1f)
        set(v) = prefs.edit().putFloat("tts_pitch", v.coerceIn(0.5f, 2f)).apply()
    /** The "tap the middle for the menu" hint has been shown once. */
    var menuHintShown: Boolean
        get() = prefs.getBoolean("menu_hint", false)
        set(v) = prefs.edit().putBoolean("menu_hint", v).apply()
    /** Open txt files with detected chapters in the reader instead of the editor. */
    var txtAsBook: Boolean
        get() = prefs.getBoolean("txt_book", true)
        set(v) = prefs.edit().putBoolean("txt_book", v).apply()
}
