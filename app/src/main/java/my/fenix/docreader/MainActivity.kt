package my.fenix.docreader

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import my.fenix.docreader.ui.App
import my.fenix.docreader.ui.OpenRequest

class MainActivity : ComponentActivity() {
    private val pending = mutableStateOf<OpenRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) pending.value = requestFrom(intent)
        setContent {
            App(pendingOpen = pending.value, onConsumed = { pending.value = null })
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestFrom(intent)?.let { pending.value = it }
    }

    private fun requestFrom(intent: Intent?): OpenRequest? {
        intent ?: return null
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri == null) {
            if (intent.action == Intent.ACTION_SEND) {
                return OpenRequest(null, null, 0, "分享的内容不是文件，无法打开。")
            }
            return null
        }
        return OpenRequest(uri, intent.type, intent.flags, null)
    }
}
