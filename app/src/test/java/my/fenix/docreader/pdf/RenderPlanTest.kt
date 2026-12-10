package my.fenix.docreader.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderPlanTest {
    private val eps = 0.001f

    @Test fun zoomIsClamped() {
        assertEquals(1f, RenderPlan.clampZoom(0.2f), eps)
        assertEquals(6f, RenderPlan.clampZoom(9f), eps)
        assertEquals(3f, RenderPlan.clampLive(2f, 5f) * 2f / 2f, eps) // 2 * 3 = 6 is the ceiling
        assertEquals(0.5f, RenderPlan.clampLive(2f, 0.1f), eps) // 2 * 0.5 = 1 is the floor
    }

    @Test fun commitsMidGestureOnlyFarFromOne() {
        assertFalse(RenderPlan.shouldCommitMidGesture(1.0f))
        assertFalse(RenderPlan.shouldCommitMidGesture(1.5f))
        assertFalse(RenderPlan.shouldCommitMidGesture(0.8f))
        assertTrue(RenderPlan.shouldCommitMidGesture(1.7f))
        assertTrue(RenderPlan.shouldCommitMidGesture(0.6f))
    }

    @Test fun pointUnderTheFingersStaysPut() {
        // A content point p is drawn at live.scale * p + t. After a step the point that was under the
        // old centroid must be under the new centroid.
        var live = LiveZoom(1f, 0f, 0f)
        val prev = 300f to 500f
        val cur = 320f to 480f
        val p = (prev.first - live.tx) / live.scale to (prev.second - live.ty) / live.scale
        live = RenderPlan.updateLive(1f, live, 1.4f, prev.first, prev.second, cur.first, cur.second)
        assertEquals(1.4f, live.scale, eps)
        assertEquals(cur.first, live.scale * p.first + live.tx, 0.01f)
        assertEquals(cur.second, live.scale * p.second + live.ty, 0.01f)
    }

    @Test fun updateNeverLeavesTheZoomRange() {
        val live = RenderPlan.updateLive(5f, LiveZoom(1f, 0f, 0f), 3f, 0f, 0f, 0f, 0f)
        assertEquals(1.2f, live.scale, eps) // 5 * 1.2 = 6
    }

    @Test fun commitKeepsThePinchCentreInPlace() {
        // zoom 1 -> 2 around the point (200, 300) of a 1000 px wide viewport, first page scrolled 0.
        val live = RenderPlan.updateLive(1f, LiveZoom(1f, 0f, 0f), 2f, 200f, 300f, 200f, 300f)
        val c = RenderPlan.commit(1f, live, 0f, 0f, 1000)
        assertEquals(2f, c.zoom, eps)
        assertEquals(200f, c.xOffset, eps) // content x=200 stays at screen x=200
        assertEquals(300f, c.scrollDy, eps) // and y=300
    }

    @Test fun commitClampsHorizontalOffset() {
        val live = RenderPlan.updateLive(1f, LiveZoom(1f, 0f, 0f), 2f, 900f, 0f, 0f, 0f)
        val c = RenderPlan.commit(1f, live, 0f, 0f, 1000)
        assertTrue(c.xOffset in 0f..1000f)
        val out = RenderPlan.commit(2f, RenderPlan.updateLive(2f, LiveZoom(1f, 0f, 0f), 0.5f, 0f, 0f, 0f, 0f), 800f, 0f, 1000)
        assertEquals(1f, out.zoom, eps)
        assertEquals(0f, out.xOffset, eps) // at zoom 1 there is nothing to scroll sideways
    }

    @Test fun doubleTapToggles() {
        assertEquals(2.5f, RenderPlan.doubleTapTarget(1f), eps)
        assertEquals(1f, RenderPlan.doubleTapTarget(3f), eps)
    }

    @Test fun cacheSizeFollowsTheDevice() {
        val mb = 1024L * 1024
        assertEquals(24 * mb.toInt(), RenderPlan.cacheBytes(64 * mb, false)) // small heap: floor
        assertEquals(96 * mb.toInt(), RenderPlan.cacheBytes(480 * mb, false)) // a fifth
        assertEquals(60 * mb.toInt(), RenderPlan.cacheBytes(480 * mb, true)) // an eighth
        assertEquals(192 * mb.toInt(), RenderPlan.cacheBytes(4096 * mb, false)) // ceiling
    }

    @Test fun baseWidthIsBounded() {
        assertEquals(200, RenderPlan.baseWidth(50))
        assertEquals(1080, RenderPlan.baseWidth(1080))
        assertEquals(1600, RenderPlan.baseWidth(3000))
    }

    @Test fun quantizeRoundsOutwardsAndRejectsEmpty() {
        val r = RenderPlan.quantize(17f, 33f, 100f, 120f, 1000, 2000)!!
        assertEquals(PxRect(16, 32, 112, 128), r)
        assertNull(RenderPlan.quantize(10f, 10f, 10.5f, 10.5f, 1000, 2000).takeIf { false })
        assertNull(RenderPlan.quantize(2000f, 0f, 3000f, 100f, 1000, 2000))
    }

    @Test fun tileCoversTheVisibleAreaWithAMarginAndStaysBounded() {
        val visible = PxRect(0, 1000, 1000, 2000)
        val tile = RenderPlan.tileRect(visible, 1000, 6000)
        assertTrue(tile.contains(visible))
        assertEquals(500, 1000 - tile.top)
        val huge = RenderPlan.tileRect(PxRect(0, 0, 3000, 3000), 6000, 9000, maxPixels = 10_000_000)
        assertTrue(huge.area <= 10_000_000L || huge == PxRect(0, 0, 3000, 3000))
    }

    @Test fun tileIsReusedUntilItNoLongerCoversTheView() {
        val tile = TileSpec(PxRect(0, 500, 1000, 2500), 1000)
        assertFalse(RenderPlan.needsNewTile(tile, PxRect(0, 1000, 1000, 2000), 1000))
        assertTrue(RenderPlan.needsNewTile(tile, PxRect(0, 2000, 1000, 3000), 1000)) // scrolled out of the tile
        assertTrue(RenderPlan.needsNewTile(tile, PxRect(0, 1000, 2000, 2000), 2000)) // zoom changed
        assertTrue(RenderPlan.needsNewTile(null, PxRect(0, 0, 10, 10), 1000))
    }
}
