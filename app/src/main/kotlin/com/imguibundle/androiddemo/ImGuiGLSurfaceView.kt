package com.imguibundle.androiddemo

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

class ImGuiGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private val renderer = ImGuiRenderer(context.applicationContext, resources.displayMetrics.density)

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> "down"
            MotionEvent.ACTION_MOVE -> "move"
            MotionEvent.ACTION_UP -> "up"
            MotionEvent.ACTION_CANCEL -> "cancel"
            else -> return super.onTouchEvent(event)
        }
        val x = event.x
        val y = event.y
        queueEvent {
            renderer.handleTouch(action, x, y)
        }
        if (action == "up") {
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun getFrameCount(): Int = renderer.getFrameCount()

    fun getClickCount(): Int = renderer.getClickCount()

    fun getButtonCenterPx(): Pair<Float, Float>? = renderer.getButtonCenterPx()

    fun getRenderError(): Throwable? = renderer.getRenderError()

    /**
     * Samples the rendered GLES3 back buffer on the GL thread immediately after a frame is drawn
     * and returns the fraction of non-background pixels (or -1f on error/timeout).
     */
    fun measureNonBackgroundPixelRatio(timeoutMs: Long = 5000L): Float {
        if (renderer.getRenderError() != null) {
            return -1f
        }
        val request = PixelCheckRequest()
        queueEvent {
            renderer.requestPixelCheck(request)
        }
        requestRender()
        val completed = request.latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return if (completed) request.ratio else -1f
    }

    private class PixelCheckRequest {
        val latch = CountDownLatch(1)
        @Volatile
        var ratio: Float = -1f

        fun complete(value: Float) {
            ratio = value
            latch.countDown()
        }
    }

    private class ImGuiRenderer(
        private val appContext: Context,
        private val displayDensity: Float,
    ) : Renderer {

        private var pyModule: PyObject? = null
        private var surfaceWidth = 0
        private var surfaceHeight = 0

        private val frameCount = AtomicInteger(0)
        private val clickCount = AtomicInteger(0)
        private val buttonRect = AtomicReference<FloatArray?>(null)
        private val renderError = AtomicReference<Throwable?>(null)
        private val pendingPixelCheck = AtomicReference<PixelCheckRequest?>(null)

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            try {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(appContext))
                }
                val module = Python.getInstance().getModule(PYTHON_MODULE)
                pyModule = module
                frameCount.set(0)
                clickCount.set(0)
                buttonRect.set(null)
                renderError.set(null)
                module.callAttr("init_gl")
            } catch (t: Throwable) {
                recordError("onSurfaceCreated failed", t)
            }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceWidth = width
            surfaceHeight = height
            GLES30.glViewport(0, 0, width, height)
            if (renderError.get() != null) {
                return
            }
            try {
                pyModule?.callAttr("resize", width, height, displayDensity)
            } catch (t: Throwable) {
                recordError("onSurfaceChanged failed", t)
            }
        }

        override fun onDrawFrame(gl: GL10?) {
            val module = pyModule
            if (module == null || renderError.get() != null) {
                pendingPixelCheck.getAndSet(null)?.complete(-1f)
                return
            }
            try {
                GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
                GLES30.glClearColor(CLEAR_R, CLEAR_G, CLEAR_B, CLEAR_A)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

                module.callAttr("draw_frame")

                frameCount.set(module.callAttr("get_frame_count").toInt())
                clickCount.set(module.callAttr("get_click_count").toInt())

                val rectObj = module.callAttr("get_button_rect")
                if (rectObj != null) {
                    val items = rectObj.asList()
                    if (items.size >= 4) {
                        buttonRect.set(
                            floatArrayOf(
                                items[0].toFloat(),
                                items[1].toFloat(),
                                items[2].toFloat(),
                                items[3].toFloat(),
                            )
                        )
                    }
                }

                val check = pendingPixelCheck.getAndSet(null)
                if (check != null) {
                    check.complete(sampleBackBufferRatio())
                }
            } catch (t: Throwable) {
                recordError("onDrawFrame failed", t)
            }
        }

        fun handleTouch(action: String, x: Float, y: Float) {
            val module = pyModule ?: return
            if (renderError.get() != null) {
                return
            }
            try {
                module.callAttr("on_touch", action, x, y)
            } catch (t: Throwable) {
                recordError("handleTouch failed", t)
            }
        }

        fun requestPixelCheck(request: PixelCheckRequest) {
            pendingPixelCheck.getAndSet(request)?.complete(-1f)
        }

        fun getFrameCount(): Int = frameCount.get()

        fun getClickCount(): Int = clickCount.get()

        fun getButtonCenterPx(): Pair<Float, Float>? {
            val rect = buttonRect.get() ?: return null
            return Pair((rect[0] + rect[2]) * 0.5f, (rect[1] + rect[3]) * 0.5f)
        }

        fun getRenderError(): Throwable? = renderError.get()

        private fun sampleBackBufferRatio(): Float {
            if (surfaceWidth <= 0 || surfaceHeight <= 0) {
                return -1f
            }
            GLES30.glFinish()
            val pixelBuffer = ByteBuffer
                .allocateDirect(surfaceWidth * surfaceHeight * 4)
                .order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(
                0,
                0,
                surfaceWidth,
                surfaceHeight,
                GLES30.GL_RGBA,
                GLES30.GL_UNSIGNED_BYTE,
                pixelBuffer,
            )

            var sampled = 0
            var nonBackground = 0
            val step = 4
            for (y in 0 until surfaceHeight step step) {
                val rowOffset = y * surfaceWidth * 4
                for (x in 0 until surfaceWidth step step) {
                    val idx = rowOffset + x * 4
                    val r = pixelBuffer.get(idx).toInt() and 0xFF
                    val g = pixelBuffer.get(idx + 1).toInt() and 0xFF
                    val b = pixelBuffer.get(idx + 2).toInt() and 0xFF
                    sampled++
                    val differsFromClear =
                        abs(r - BG_R) > 12 || abs(g - BG_G) > 12 || abs(b - BG_B) > 12
                    if (differsFromClear && (r + g + b > 30)) {
                        nonBackground++
                    }
                }
            }
            val ratio = if (sampled > 0) nonBackground.toFloat() / sampled.toFloat() else 0f
            Log.i(
                TAG,
                "Pixel ratio: $ratio ($nonBackground / $sampled sampled pixels on ${surfaceWidth}x$surfaceHeight)",
            )
            return ratio
        }

        private fun recordError(message: String, t: Throwable) {
            Log.e(TAG, message, t)
            renderError.compareAndSet(null, t)
            pendingPixelCheck.getAndSet(null)?.complete(-1f)
        }
    }

    private companion object {
        private const val TAG = "ImGuiGLSurfaceView"
        private const val PYTHON_MODULE = "android_imgui_app"
        private const val CLEAR_R = 0.12f
        private const val CLEAR_G = 0.14f
        private const val CLEAR_B = 0.18f
        private const val CLEAR_A = 1.0f
        private const val BG_R = 31
        private const val BG_G = 36
        private const val BG_B = 46
    }
}
