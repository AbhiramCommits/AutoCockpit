package com.autocockpit.gauge

import android.opengl.GLES20
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autocockpit.gauge.render.GaugeRenderer
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Offscreen-EGL benchmark: creates a pbuffer context, renders 1000 gauge frames (after 100 warmup
 * frames), serialises each frame with glFinish and reports GPU-side ms/frame. The JSON lands in the
 * target app's files dir so `tools/emulator.sh` can `adb pull` it into results/.
 */
@RunWith(AndroidJUnit4::class)
class OffscreenGaugeBenchmark {

    @Test
    fun rendersOneThousandFramesOffscreen() {
        val egl = EglPbuffer(size = 1024)
        try {
            val renderer = GaugeRenderer()
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, 1024, 1024)
            assertTrue("gauge program failed to build: ${renderer.lastError}", renderer.programHandle != 0)

            repeat(WARMUP_FRAMES) { frame ->
                renderer.targetValue = sweep(frame, WARMUP_FRAMES)
                renderer.batteryValue = 0.4f + 0.5f * frame / WARMUP_FRAMES
                renderer.onDrawFrame(null)
            }
            GLES20.glFinish()

            val start = System.nanoTime()
            repeat(MEASURED_FRAMES) { frame ->
                renderer.targetValue = sweep(frame, MEASURED_FRAMES)
                renderer.batteryValue = 0.4f + 0.5f * frame / MEASURED_FRAMES
                renderer.onDrawFrame(null)
                GLES20.glFinish()
            }
            val totalNanos = System.nanoTime() - start
            val totalMs = totalNanos / 1_000_000.0
            val msPerFrame = totalMs / MEASURED_FRAMES

            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val out = File(context.filesDir, "gauge_egl_benchmark.json")
            val glVersion = GLES20.glGetString(GLES20.GL_VERSION)?.replace("\"", "") ?: "unknown"
            val glRenderer = GLES20.glGetString(GLES20.GL_RENDERER)?.replace("\"", "") ?: "unknown"
            val payload = "{" +
                "\"source\":\"OffscreenGaugeBenchmark\"," +
                "\"gpuSide\":true," +
                "\"width\":1024," +
                "\"height\":1024," +
                "\"warmupFrames\":$WARMUP_FRAMES," +
                "\"frames\":$MEASURED_FRAMES," +
                "\"totalMs\":${round3(totalMs)}," +
                "\"msPerFrame\":${round3(msPerFrame)}," +
                "\"fps\":${round3(1000.0 / msPerFrame)}," +
                "\"es3\":${renderer.useEs3}," +
                "\"glVersion\":\"$glVersion\"," +
                "\"glRenderer\":\"$glRenderer\"" +
                "}"
            out.writeText(payload)
            // The test APK is uninstalled after the run, so also emit the JSON to logcat for
            // tools/emulator.sh and CI to harvest.
            android.util.Log.i("AutoCockpitBenchmark", "AUTOCOCKPIT_EGL_JSON:$payload")
            assertTrue(out.exists())
            assertTrue("renderer drew no frames", renderer.frameCount >= WARMUP_FRAMES + MEASURED_FRAMES)
            println("offscreen EGL gauge: ${"%.3f".format(msPerFrame)} ms/frame over $MEASURED_FRAMES frames -> ${out.path}")
        } finally {
            egl.release()
        }
    }

    private fun sweep(index: Int, total: Int): Float {
        val phase = index.toFloat() / total
        return if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
    }

    private fun round3(value: Double): String = String.format("%.3f", value)

    companion object {
        private const val WARMUP_FRAMES = 100
        private const val MEASURED_FRAMES = 1_000
    }
}
