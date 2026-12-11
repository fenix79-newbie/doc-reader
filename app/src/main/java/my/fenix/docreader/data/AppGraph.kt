package my.fenix.docreader.data

import android.content.Context

class AppGraph(context: Context) {
    private val app = context.applicationContext
    val files = FileStore(app)
    val recents = RecentStore(app)
    val settings = SettingsStore(app)
    val signatures = SignatureStore(app)
    val reader = ReaderPrefs(app)
}
