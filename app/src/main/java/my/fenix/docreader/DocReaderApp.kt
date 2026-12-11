package my.fenix.docreader

import android.app.Application
import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import my.fenix.docreader.data.AppGraph

class DocReaderApp : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        // PdfBox needs this for its bundled fonts and glyph lists before any save.
        PDFBoxResourceLoader.init(applicationContext)
        // Bundled Chinese font for form fields (Noto Sans SC subset, SIL OFL 1.1).
        my.fenix.docreader.pdf.CjkFont.source = my.fenix.docreader.pdf.CjkFontSource { assets.open("fonts/NotoSansSC-Subset.ttf") }
        Thread { runCatching { graph.files.cleanStaleCache() } }.start()
    }
}

fun Context.appGraph(): AppGraph = (applicationContext as DocReaderApp).graph
