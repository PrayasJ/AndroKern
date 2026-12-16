package dev.androkern.app.ui

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HexLoopsTest {
    private val eps = 1e-3f

    @Test fun `periods match the board`() {
        assertEquals(2600, HexLoopVariant.Draw.periodMs)
        assertEquals(1800, HexLoopVariant.Pulse.periodMs)
        assertEquals(3200, HexLoopVariant.Fill.periodMs)
        assertEquals(1600, HexLoopVariant.Chase.periodMs)
    }

    @Test fun `hexagon perimeter and points follow the board path`() {
        val side = hypot(34f, 19f)
        assertEquals(4 * side + 2 * 38f, HexGeometry.perimeter, eps)
        val (x0, y0) = HexGeometry.pointAt(0f)
        assertEquals(48f, x0, eps); assertEquals(8f, y0, eps)
        val (x1, y1) = HexGeometry.pointAt(1f)
        assertEquals(48f, x1, eps); assertEquals(8f, y1, eps)
        val (xh, yh) = HexGeometry.pointAt(side / HexGeometry.perimeter / 2f)
        assertEquals(65f, xh, eps); assertEquals(17.5f, yh, eps)
        // Opposite side of the hexagon: halfway round is the bottom vertex (48, 84).
        val (xb, yb) = HexGeometry.pointAt(.5f)
        assertEquals(48f, xb, eps); assertEquals(84f, yb, eps)
        // Wraps.
        assertEquals(HexGeometry.pointAt(.25f).first, HexGeometry.pointAt(1.25f).first, eps)
    }

    @Test fun `draw loop draws the outline then pops the core`() {
        val v = HexLoopVariant.Draw
        assertEquals(0f, HexLoopMath.frame(v, 0f).outlineTrim, eps)
        assertEquals(0f, HexLoopMath.frame(v, 0f).coreScale, eps)
        assertEquals(.5f, HexLoopMath.frame(v, .25f).outlineTrim, .01f)
        assertEquals(1f, HexLoopMath.frame(v, .5f).outlineTrim, eps)
        assertEquals(0f, HexLoopMath.frame(v, .3f).coreScale, eps)
        assertEquals(1.18f, HexLoopMath.frame(v, .48f).coreScale, eps)
        assertEquals(1f, HexLoopMath.frame(v, .58f).coreScale, eps)
        assertEquals(1f, HexLoopMath.frame(v, .88f).outlineAlpha, eps)
        assertEquals(0f, HexLoopMath.frame(v, 1f).outlineAlpha, eps)
        assertEquals(0f, HexLoopMath.frame(v, 1f).coreAlpha, eps)
    }

    @Test fun `pulse ring grows and fades while the core breathes`() {
        val v = HexLoopVariant.Pulse
        val a = HexLoopMath.frame(v, 0f); val b = HexLoopMath.frame(v, 1f)
        assertEquals(.8f, a.ringScale, eps); assertEquals(.7f, a.ringAlpha, eps)
        assertEquals(2.6f, b.ringScale, eps); assertEquals(0f, b.ringAlpha, eps)
        assertEquals(1f, a.coreScale, eps)
        assertEquals(1.15f, HexLoopMath.frame(v, .5f).coreScale, eps)
        assertEquals(1f, b.coreScale, eps)
        // ease-out is front-loaded: past the halfway point of the ring's travel at half time.
        assertTrue(HexLoopMath.frame(v, .5f).ringScale > 1.7f)
    }

    @Test fun `fill rises from the bottom, holds, then fades`() {
        val v = HexLoopVariant.Fill
        assertEquals(0f, HexLoopMath.frame(v, 0f).fillScale, eps)
        assertEquals(1f, HexLoopMath.frame(v, .7f).fillScale, eps)
        assertEquals(1f, HexLoopMath.frame(v, .9f).fillScale, eps)
        assertEquals(1f, HexLoopMath.frame(v, .9f).fillAlpha, eps)
        assertEquals(0f, HexLoopMath.frame(v, 1f).fillAlpha, eps)
        var prev = -1f
        for (i in 0..70) { val s = HexLoopMath.frame(v, i / 100f).fillScale; assertTrue(s >= prev); prev = s }
    }

    @Test fun `chase is linear round the outline and loops seamlessly`() {
        val v = HexLoopVariant.Chase
        assertEquals(0f, HexLoopMath.frame(v, 0f).chaseShift, eps)
        assertEquals(.37f, HexLoopMath.frame(v, .37f).chaseShift, eps)
        assertEquals(1f, HexLoopMath.frame(v, 1f).chaseShift, eps)
        assertEquals(1f, HexLoopMath.frame(v, 0f).coreScale, eps)
        assertEquals(HexLoopMath.frame(v, 0f).coreScale, HexLoopMath.frame(v, 1f).coreScale, eps)
    }

    @Test fun `out of range positions are clamped`() {
        assertEquals(HexLoopMath.frame(HexLoopVariant.Chase, 1f), HexLoopMath.frame(HexLoopVariant.Chase, 5f))
        assertEquals(HexLoopMath.frame(HexLoopVariant.Draw, 0f), HexLoopMath.frame(HexLoopVariant.Draw, -1f))
    }

    @Test fun `reduced motion shows a finished static frame for every variant`() {
        for (v in HexLoopVariant.values()) {
            val f = HexLoopMath.staticFrame(v)
            assertEquals(1f, f.outlineTrim, eps); assertEquals(1f, f.outlineAlpha, eps)
            assertEquals(1f, f.coreScale, eps); assertEquals(1f, f.coreAlpha, eps)
            assertEquals(0f, f.ringAlpha, eps)
            assertEquals(0f, f.chaseShift, eps)
        }
        val fill = HexLoopMath.staticFrame(HexLoopVariant.Fill)
        assertEquals(1f, fill.fillScale, eps); assertEquals(HexLoopMath.FILL_STATIC_ALPHA, fill.fillAlpha, eps)
        assertFalse(HexLoopMath.staticFrame(HexLoopVariant.Draw).fillAlpha > 0f)
    }

    @Test fun `reduced motion follows animator scale zero`() {
        assertTrue(reducedMotion(0f)); assertFalse(reducedMotion(1f)); assertFalse(reducedMotion(.5f))
    }
}
