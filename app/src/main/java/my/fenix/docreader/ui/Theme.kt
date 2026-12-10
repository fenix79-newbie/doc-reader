package my.fenix.docreader.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import my.fenix.docreader.data.ReadingMode

private val Blue = Color(0xFF2E5C8A)

@Composable
fun DocTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) {
        darkColorScheme(primary = Color(0xFF9CC3EA), secondary = Color(0xFFB0C7DE))
    } else {
        lightColorScheme(primary = Blue, secondary = Color(0xFF52677E))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Page colors for text-like documents in each reading mode. */
data class PaperColors(val background: Color, val text: Color, val muted: Color, val link: Color, val codeBg: Color, val border: Color)

@Composable
fun paperColors(mode: ReadingMode): PaperColors = when (mode) {
    ReadingMode.NIGHT -> PaperColors(Color(0xFF121212), Color(0xFFD6D6D6), Color(0xFF9A9A9A), Color(0xFF8AB4F8), Color(0xFF1E1E1E), Color(0xFF3A3A3A))
    ReadingMode.SEPIA -> PaperColors(Color(0xFFF4ECD8), Color(0xFF4A3B2A), Color(0xFF7A6A55), Color(0xFF1F5F99), Color(0xFFEADFC6), Color(0xFFCBB993))
    ReadingMode.NORMAL -> if (isSystemInDarkTheme()) {
        PaperColors(Color(0xFF1B1B1B), Color(0xFFE3E3E3), Color(0xFFA0A0A0), Color(0xFF8AB4F8), Color(0xFF262626), Color(0xFF444444))
    } else {
        PaperColors(Color.White, Color(0xFF1B1B1B), Color(0xFF6B6B6B), Color(0xFF1565C0), Color(0xFFF2F2F2), Color(0xFFD0D0D0))
    }
}
