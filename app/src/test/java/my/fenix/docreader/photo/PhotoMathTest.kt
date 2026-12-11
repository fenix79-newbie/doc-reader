package my.fenix.docreader.photo

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMathTest {
    @Test fun identityMatrixKeepsColours() {
        val m = PhotoMath.colorMatrix(PhotoEdit())
        assertArrayEquals(intArrayOf(10, 128, 250), PhotoMath.applyTo(m, 10, 128, 250))
    }

    @Test fun grayFilterRemovesColour() {
        val c = PhotoMath.applyTo(PhotoMath.colorMatrix(PhotoEdit(filter = PhotoFilter.GRAY)), 200, 50, 20)
        assertEquals(c[0], c[1]); assertEquals(c[1], c[2])
    }

    @Test fun enhanceWhitensPaperAndDarkensText() {
        val m = PhotoMath.colorMatrix(PhotoEdit(filter = PhotoFilter.ENHANCE))
        assertTrue(PhotoMath.applyTo(m, 200, 200, 200)[0] > 225)
        assertTrue(PhotoMath.applyTo(m, 50, 50, 50)[0] < 50)
    }

    @Test fun brightnessRaisesValues() {
        val c = PhotoMath.applyTo(PhotoMath.colorMatrix(PhotoEdit(brightness = 0.25f)), 100, 100, 100)
        assertEquals(132, c[0])
    }

    @Test fun cropRectAndClamp() {
        assertArrayEquals(intArrayOf(100, 50, 900, 450), PhotoMath.cropRect(1000, 500, PhotoEdit(cropL = 0.1f, cropT = 0.1f, cropR = 0.9f, cropB = 0.9f)))
        val c = PhotoMath.clampCrop(0.5f, -0.2f, 0.52f, 1.4f)
        assertTrue(c[2] - c[0] >= PhotoMath.MIN_CROP - 1e-6f)
        assertEquals(0f, c[1]); assertEquals(1f, c[3])
    }

    @Test fun rotatingKeepsCropOnSamePart() {
        val e = PhotoEdit(cropL = 0.1f, cropT = 0.2f, cropR = 0.5f, cropB = 0.6f)
        val r = e.rotated(90)
        assertEquals(90, r.rotation)
        assertEquals(0.4f, r.cropL, 1e-5f); assertEquals(0.1f, r.cropT, 1e-5f)
        assertEquals(0.8f, r.cropR, 1e-5f); assertEquals(0.5f, r.cropB, 1e-5f)
        val back = r.rotated(270)
        assertEquals(0, back.rotation)
        assertEquals(e.cropL, back.cropL, 1e-5f); assertEquals(e.cropB, back.cropB, 1e-5f)
    }

    @Test fun sampleSize() {
        assertEquals(1, PhotoMath.sampleSize(1000, 800, 2400))
        assertEquals(2, PhotoMath.sampleSize(4000, 3000, 2000))
        assertEquals(4, PhotoMath.sampleSize(8000, 6000, 2000))
    }
}
