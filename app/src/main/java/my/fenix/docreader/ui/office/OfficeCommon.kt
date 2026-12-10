package my.fenix.docreader.ui.office

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import my.fenix.docreader.office.OoxmlPackage

object OfficeImages {
    private val cache = object : android.util.LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    /** Decodes a picture from the package at most [maxSide] pixels on its long side. EMF/WMF are not supported. */
    fun load(pkg: OoxmlPackage, part: String, maxSide: Int = 1600): ImageBitmap? {
        val key = System.identityHashCode(pkg).toString() + ":" + part
        cache.get(key)?.let { return it }
        val lower = part.lowercase()
        if (lower.endsWith(".emf") || lower.endsWith(".wmf") || lower.endsWith(".svg") || lower.endsWith(".tif") || lower.endsWith(".tiff")) return null
        val bytes = pkg.read(part, 40L * 1024 * 1024) ?: return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0) return null
        var sample = 1
        while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val img = bmp.asImageBitmap()
        cache.put(key, img)
        return img
    }
}

@Composable
fun OfficeImage(pkg: OoxmlPackage, part: String, widthEmu: Long, heightEmu: Long, modifier: Modifier = Modifier) {
    val image by produceState<ImageBitmap?>(null, part) {
        value = withContext(Dispatchers.IO) { runCatching { OfficeImages.load(pkg, part) }.getOrNull() }
    }
    val img = image
    // EMU: 914400 per inch; about 1/9525 of a px at 96 dpi.
    val wantDp = if (widthEmu > 0) (widthEmu / 9525f).coerceIn(24f, 2000f) else null
    if (img != null) {
        val m = if (wantDp != null) modifier.width(wantDp.dp).heightIn(max = 1600.dp) else modifier.fillMaxWidth().heightIn(max = 1600.dp)
        Image(img, contentDescription = null, contentScale = ContentScale.Fit, modifier = m)
    } else {
        Box(
            modifier.fillMaxWidth().height(48.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant).padding(8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text("［图片：" + part.substringAfterLast('/') + "］", style = MaterialTheme.typography.bodySmall)
        }
    }
}
