package com.autocockpit.gauge

import android.opengl.GLES20
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autocockpit.gauge.render.GaugeRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import kotlin.math.hypot

/** Draws one frame offscreen and looks at the pixels. */
@RunWith(AndroidJUnit4::class)
class GaugePixelsTest {

    @Test
    fun dialOpensDownwardsAndNothingIsDrawnInsideIt() {
        val frame = render(value = 0.5f, battery = 0.5f)
        // The dial's band, straight up and straight down from the centre.
        assertTrue("no dial at the top", frame.isLit(0f, 0.74f))
        assertTrue("the gap is not at the bottom", !frame.isLit(0f, -0.74f))
        // Tick marks belong outside the band; stray lines would cross the middle.
        assertEquals("pixels lit inside the dial", 0, frame.litWithin(0.58f))
    }

    @Test
    fun tickMarksSurroundTheDial() {
        val frame = render(value = 0f, battery = 0f)
        // The middle one of the 21 ticks points straight up.
        assertTrue("no tick at the top", (-3..3).any { frame.isLit(it / SIZE.toFloat(), 0.92f) })
    }

    @Test
    fun energyBarIsBlueUpToTheBatteryLevel() {
        val frame = render(value = 0f, battery = 0.5f)
        val (red, _, blue) = frame.rgb(-0.3f, -0.83f)
        assertTrue("filled part is not blue: $red $blue", blue > 200 && blue > red)
        assertTrue("empty part is lit like the filled one", frame.rgb(0.3f, -0.83f)[2] < 100)
    }

    private fun render(value: Float, battery: Float): Frame {
        val egl = EglPbuffer(SIZE)
        try {
            val renderer = GaugeRenderer()
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, SIZE, SIZE)
            renderer.targetValue = value
            renderer.batteryValue = battery
            renderer.onDrawFrame(null)
            assertEquals(GLES20.GL_NO_ERROR, GLES20.glGetError())
            val pixels = ByteBuffer.allocateDirect(SIZE * SIZE * 4)
            GLES20.glReadPixels(0, 0, SIZE, SIZE, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            return Frame(pixels)
        } finally {
            egl.release()
        }
    }

    /** Coordinates are the renderer's own: the centre is 0,0, Y points up and the dial's radius is 0.88. */
    private class Frame(private val pixels: ByteBuffer) {

        fun rgb(x: Float, y: Float): List<Int> = at(toPixel(x), toPixel(y))

        fun isLit(x: Float, y: Float): Boolean = isLit(rgb(x, y))

        fun litWithin(radius: Float): Int {
            val centre = SIZE / 2f
            val limit = radius * SCALE * centre
            var lit = 0
            for (y in 0 until SIZE) {
                for (x in 0 until SIZE) {
                    if (hypot(x - centre, y - centre) < limit && isLit(at(x, y))) lit++
                }
            }
            return lit
        }

        private fun toPixel(v: Float): Int = ((v * SCALE + 1f) / 2f * SIZE).toInt()

        private fun at(x: Int, y: Int): List<Int> =
            (0..2).map { pixels.get((y * SIZE + x) * 4 + it).toInt() and 0xFF }

        private fun isLit(rgb: List<Int>): Boolean = rgb.max() > 30
    }

    private companion object {
        const val SIZE = 512
        const val SCALE = 0.92f
    }
}
