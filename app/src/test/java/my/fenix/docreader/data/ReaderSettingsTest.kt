package my.fenix.docreader.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderSettingsTest {
    @Test fun themeChangeKeepsTypography() {
        val prefs = ReaderPrefs(RuntimeEnvironment.getApplication())
        val custom = ReaderSettings(textSize = 27f, lineSpacing = 2.2f, marginDp = 40f, theme = ReaderTheme.SEPIA, font = ReaderFont.SERIF, paged = false, indent = false, ttsRate = 1.5f, ttsPitch = 0.8f)
        prefs.saveAll(custom)
        val loaded = prefs.load()
        assertEquals(custom, loaded)
        val changed = loaded.withTheme(ReaderTheme.NIGHT)
        prefs.theme = ReaderTheme.NIGHT
        assertEquals(custom.copy(theme = ReaderTheme.NIGHT), changed)
        assertEquals(custom.copy(theme = ReaderTheme.NIGHT), prefs.load())
        assertEquals(27f, prefs.load().textSize)
    }

    @Test fun everyOtherSettingKeepsTheRest() {
        val base = ReaderSettings(textSize = 30f, lineSpacing = 2f, marginDp = 10f, font = ReaderFont.MONO)
        assertEquals(base, base.copy(font = ReaderFont.MONO))
        assertEquals(30f, base.withTheme(ReaderTheme.DAY).textSize)
        assertEquals(2f, base.withTheme(ReaderTheme.GREEN).lineSpacing)
        assertEquals(10f, base.withTheme(ReaderTheme.PAPER).marginDp)
    }
}
