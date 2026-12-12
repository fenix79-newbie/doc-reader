package my.fenix.docreader.photo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportPlanTest {
    @Test fun fiftyMegapixelPhotoIsDecodedSmaller() {
        val p = PhotoMath.exportPlan(8160, 6120, PhotoEdit())
        assertEquals(2, p.sample)
        assertEquals(2480, p.outLong)
        val decoded = 8160 / p.sample
        assertTrue(decoded <= 4096)
        assertEquals(2480f, decoded * p.scale, 2f)
    }

    @Test fun smallPhotoIsLeftAlone() {
        val p = PhotoMath.exportPlan(1600, 1200, PhotoEdit())
        assertEquals(1, p.sample); assertEquals(1f, p.scale, 0f); assertEquals(1600, p.outLong)
    }

    @Test fun tightCropKeepsResolutionButIsCapped() {
        val e = PhotoEdit(cropL = 0.4f, cropT = 0.4f, cropR = 0.6f, cropB = 0.6f)
        val p = PhotoMath.exportPlan(8160, 6120, e)
        assertTrue("decoded long side " + 8160 / p.sample, 8160 / p.sample <= 4096)
        assertTrue(p.sample >= 2)
    }

    @Test fun rotationSwapsTheCropAxes() {
        val e = PhotoEdit(rotation = 90, cropL = 0f, cropT = 0f, cropR = 1f, cropB = 0.5f)
        val p = PhotoMath.exportPlan(4000, 3000, e) // rotated image is 3000 wide x 4000 high, crop 3000 x 2000
        assertEquals(2480, p.outLong)
        val small = PhotoMath.exportPlan(1000, 750, e) // rotated 750 x 1000, crop 750 x 500
        assertEquals(750, small.outLong)
    }
}
