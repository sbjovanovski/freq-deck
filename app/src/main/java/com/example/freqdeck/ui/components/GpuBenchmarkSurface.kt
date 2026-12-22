package com.example.freqdeck.ui.components

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class GpuBenchmarkMetrics {
    private val totalFrames = AtomicLong(0L)
    private val windowFrames = AtomicLong(0L)
    private val windowStartNs = AtomicLong(0L)
    private val runStartNs = AtomicLong(0L)

    @Volatile
    var latestFps: Double = 0.0
        private set

    fun reset() {
        val now = System.nanoTime()
        totalFrames.set(0L)
        windowFrames.set(0L)
        windowStartNs.set(now)
        runStartNs.set(now)
        latestFps = 0.0
    }

    fun onFrameRendered() {
        val now = System.nanoTime()
        totalFrames.incrementAndGet()
        val wFrames = windowFrames.incrementAndGet()
        val start = windowStartNs.get()
        val elapsedNs = now - start
        if (elapsedNs >= 400_000_000L) {
            latestFps = wFrames * 1_000_000_000.0 / elapsedNs.toDouble()
            windowFrames.set(0L)
            windowStartNs.set(now)
        }
    }

    fun getAverageFps(): Double {
        val frames = totalFrames.get()
        val elapsedSec = (System.nanoTime() - runStartNs.get()) / 1_000_000_000.0
        return if (elapsedSec > 0.1 && frames > 0L) frames / elapsedSec else latestFps
    }
}

/**
 * OpenGL ES 2.0 fragment shader GPU stress renderer.
 * Executes a heavy procedural multi-octave trigonometric/fractal loop per pixel
 * so Adreno GPU frequency caps produce clear, measurable FPS and power differences.
 */
@Composable
fun GpuBenchmarkSurface(
    isRunning: Boolean,
    metrics: GpuBenchmarkMetrics,
    modifier: Modifier = Modifier
) {
    val activeFlag = remember { AtomicBoolean(false) }
    val renderer = remember(metrics) { StressShaderRenderer(activeFlag, metrics) }
    var glViewRef: GLSurfaceView? = remember { null }

    LaunchedEffect(isRunning) {
        activeFlag.set(isRunning)
        glViewRef?.renderMode = if (isRunning) {
            GLSurfaceView.RENDERMODE_CONTINUOUSLY
        } else {
            GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        if (isRunning) {
            glViewRef?.requestRender()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeFlag.set(false)
            glViewRef?.onPause()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            GLSurfaceView(context).apply {
                setEGLContextClientVersion(2)
                setRenderer(renderer)
                renderMode = if (isRunning) {
                    GLSurfaceView.RENDERMODE_CONTINUOUSLY
                } else {
                    GLSurfaceView.RENDERMODE_WHEN_DIRTY
                }
                glViewRef = this
            }
        },
        update = { view ->
            glViewRef = view
            view.renderMode = if (isRunning) {
                GLSurfaceView.RENDERMODE_CONTINUOUSLY
            } else {
                GLSurfaceView.RENDERMODE_WHEN_DIRTY
            }
        }
    )
}

private class StressShaderRenderer(
    private val isRunning: AtomicBoolean,
    private val metrics: GpuBenchmarkMetrics
) : GLSurfaceView.Renderer {

    private var programId: Int = 0
    private var timeHandle: Int = -1
    private var resolutionHandle: Int = -1
    private var positionHandle: Int = -1
    private var width: Int = 1
    private var height: Int = 1
    private val startTimeNs = System.nanoTime()

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.06f, 0.08f, 0.11f, 1.0f)
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vertexShader)
            GLES20.glAttachShader(prog, fragmentShader)
            GLES20.glLinkProgram(prog)
        }
        positionHandle = GLES20.glGetAttribLocation(programId, "aPosition")
        timeHandle = GLES20.glGetUniformLocation(programId, "uTime")
        resolutionHandle = GLES20.glGetUniformLocation(programId, "uResolution")
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, this.width, this.height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (programId == 0) return

        GLES20.glUseProgram(programId)
        val elapsedSec = ((System.nanoTime() - startTimeNs) / 1_000_000_000.0).toFloat()
        GLES20.glUniform1f(timeHandle, elapsedSec)
        GLES20.glUniform2f(resolutionHandle, width.toFloat(), height.toFloat())

        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, quadBuffer)

        // Multiple full-quad overdraw passes while actively benchmarking to load flagship Adreno GPUs
        val passes = if (isRunning.get()) 6 else 1
        repeat(passes) {
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glFinish()

        if (isRunning.get()) {
            metrics.onFrameRendered()
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    companion object {
        private val QUAD_COORDS = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision highp float;
            uniform float uTime;
            uniform vec2 uResolution;

            void main() {
                vec2 uv = (gl_FragCoord.xy / uResolution.xy) * 2.0 - 1.0;
                uv.x *= uResolution.x / max(uResolution.y, 1.0);
                vec3 acc = vec3(0.0);
                vec2 p = uv;

                for (int i = 0; i < 42; i++) {
                    float fi = float(i) * 0.17 + uTime * 0.45;
                    p = vec2(
                        p.x * cos(0.31) - p.y * sin(0.31),
                        p.x * sin(0.31) + p.y * cos(0.31)
                    );
                    p += 0.25 * vec2(sin(p.y * 3.1 + fi), cos(p.x * 2.9 - fi));
                    float d = length(p) + 0.08;
                    float wave = sin(d * 8.0 - uTime * 2.2) * 0.5 + 0.5;
                    acc.r += 0.025 * wave / d;
                    acc.g += 0.032 * (1.0 - wave) / (d + 0.15);
                    acc.b += 0.040 * abs(cos(fi + d * 4.0)) / (d + 0.1);
                }

                vec3 col = 1.0 - exp(-acc * 0.65);
                gl_FragColor = vec4(col, 1.0);
            }
        """
    }
}
