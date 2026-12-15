package com.imguibundle.androiddemo

import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImGuiInstrumentedTest {

    @Test
    fun testPythonWheelSmoke() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context))
        }

        val module = Python.getInstance().getModule("android_imgui_app")
        val result = module.callAttr("run_headless_smoke_tests")

        val version = result.callAttr("__getitem__", "version").toString()
        val pythonVersion = result.callAttr("__getitem__", "python_version").toString()
        val openGl3Bound = result.callAttr("__getitem__", "opengl3_bound").toBoolean()
        val submodulesCount = result.callAttr("__getitem__", "submodules_count").toInt()
        val totalVtxCount = result.callAttr("__getitem__", "total_vtx_count").toInt()
        val totalIdxCount = result.callAttr("__getitem__", "total_idx_count").toInt()

        assertTrue("Expected non-empty imgui_bundle.__version__, got '$version'", version.isNotBlank())
        assertTrue("Expected imgui.backends.opengl3_init to be bound", openGl3Bound)
        assertTrue("Expected submodulesCount > 0, got $submodulesCount", submodulesCount > 0)
        assertTrue("Expected total_vtx_count > 0, got $totalVtxCount", totalVtxCount > 0)
        assertTrue("Expected total_idx_count > 0, got $totalIdxCount", totalIdxCount > 0)
        Log.i(
            "ImGuiInstrumentedTest",
            "SMOKE version=$version python=$pythonVersion opengl3=$openGl3Bound submodules=$submodulesCount vtx=$totalVtxCount idx=$totalIdxCount",
        )
    }

    @Test
    fun testActivityRendersAndHandlesTouch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var glView: ImGuiGLSurfaceView
            scenario.onActivity { activity ->
                glView = activity.glSurfaceView
            }

            waitUntil(timeoutMs = 15_000L, description = "at least 10 rendered frames") {
                checkNoRenderError(glView)
                glView.getFrameCount() >= 10
            }

            val nonBgRatio = glView.measureNonBackgroundPixelRatio(timeoutMs = 5_000L)
            checkNoRenderError(glView)
            assertTrue(
                "Expected non-background rendered pixel ratio > 0.05, got $nonBgRatio",
                nonBgRatio > 0.05f,
            )

            val center = glView.getButtonCenterPx()
            assertNotNull("Expected Increment Counter button rect to be recorded", center)
            val cx = center!!.first
            val cy = center.second
            assertTrue("Expected valid button center ($cx, $cy)", cx > 0f && cy > 0f)

            val clicksBefore = glView.getClickCount()
            val downTime = SystemClock.uptimeMillis()
            val framesBeforeDown = glView.getFrameCount()

            scenario.onActivity { activity ->
                val downEvent = MotionEvent.obtain(
                    downTime,
                    downTime,
                    MotionEvent.ACTION_DOWN,
                    cx,
                    cy,
                    0,
                )
                try {
                    activity.glSurfaceView.dispatchTouchEvent(downEvent)
                } finally {
                    downEvent.recycle()
                }
            }

            waitUntil(timeoutMs = 5_000L, description = "3 frames while touch is held") {
                checkNoRenderError(glView)
                glView.getFrameCount() >= framesBeforeDown + 3
            }

            val upTime = SystemClock.uptimeMillis()
            scenario.onActivity { activity ->
                val upEvent = MotionEvent.obtain(
                    downTime,
                    upTime,
                    MotionEvent.ACTION_UP,
                    cx,
                    cy,
                    0,
                )
                try {
                    activity.glSurfaceView.dispatchTouchEvent(upEvent)
                } finally {
                    upEvent.recycle()
                }
            }

            waitUntil(timeoutMs = 5_000L, description = "click count increment") {
                checkNoRenderError(glView)
                glView.getClickCount() >= clicksBefore + 1
            }

            assertEquals(clicksBefore + 1, glView.getClickCount())
            assertTrue("Expected click count >= 1", glView.getClickCount() >= 1)
            Log.i(
                "ImGuiInstrumentedTest",
                "UI frames=${glView.getFrameCount()} nonBgRatio=$nonBgRatio buttonCenter=($cx,$cy) clicksBefore=$clicksBefore clicksAfter=${glView.getClickCount()}",
            )
        }
    }

    private fun checkNoRenderError(glView: ImGuiGLSurfaceView) {
        val error = glView.getRenderError()
        if (error != null) {
            throw AssertionError("GL/Python rendering error: ${error.message}", error)
        }
    }

    private fun waitUntil(timeoutMs: Long, description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) {
                return
            }
            SystemClock.sleep(50L)
        }
        throw AssertionError("Timed out after ${timeoutMs}ms waiting for: $description")
    }
}
