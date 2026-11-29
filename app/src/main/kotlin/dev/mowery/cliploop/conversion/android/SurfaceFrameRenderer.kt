// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.android

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Off-screen EGL14 + OpenGL ES 2.0 renderer backed by a [SurfaceTexture] and [Surface] for hardware
 * video decoding. Applies [SurfaceTexture.getTransformMatrix] cleanly (avoiding double rotation)
 * and reads exact `targetWidth x targetHeight` RGBA frames into a reusable [Bitmap].
 *
 * Instances have EGL thread affinity and must be created, invoked, and closed on the same thread.
 */
internal class SurfaceFrameRenderer(
    private val width: Int,
    private val height: Int,
) : AutoCloseable {

    private val frameLock = ReentrantLock()
    private val frameCondition = frameLock.newCondition()
    private var frameAvailable = false

    private val eglDisplay: EGLDisplay
    private val eglContext: EGLContext
    private val eglSurface: EGLSurface
    private val programId: Int
    private val textureId: Int
    private val positionHandle: Int
    private val texCoordHandle: Int
    private val stMatrixHandle: Int
    private val textureUniformHandle: Int
    private val vertexBuffer: FloatBuffer
    private val stMatrix = FloatArray(16)
    private val pixelBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
    private val reusableBitmap: Bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val handlerThread: HandlerThread
    private val surfaceTexture: SurfaceTexture
    val surface: Surface

    init {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val versions = IntArray(2)
        check(EGL14.eglInitialize(display, versions, 0, versions, 1)) {
            "Unable to initialize EGL14"
        }
        eglDisplay = display

        val config = chooseEglConfig(display)
        eglContext = createEglContext(display, config)
        eglSurface = createPbufferSurface(display, config, width, height)
        check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            "eglMakeCurrent failed"
        }

        programId = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        positionHandle = GLES20.glGetAttribLocation(programId, "aPosition")
        texCoordHandle = GLES20.glGetAttribLocation(programId, "aTextureCoord")
        stMatrixHandle = GLES20.glGetUniformLocation(programId, "uSTMatrix")
        textureUniformHandle = GLES20.glGetUniformLocation(programId, "sTexture")
        vertexBuffer =
            ByteBuffer.allocateDirect(QUAD_VERTICES.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(QUAD_VERTICES)
                    position(0)
                }
        textureId = createExternalOesTexture()

        handlerThread = HandlerThread("ClipLoopFrameSurface").apply { start() }
        surfaceTexture =
            SurfaceTexture(textureId).apply {
                setOnFrameAvailableListener(
                    {
                        frameLock.withLock {
                            frameAvailable = true
                            frameCondition.signalAll()
                        }
                    },
                    Handler(handlerThread.looper),
                )
            }
        surface = Surface(surfaceTexture)
    }

    fun prepareForFrame() {
        frameLock.withLock { frameAvailable = false }
    }

    fun awaitAndRenderToBitmap(): Bitmap {
        awaitFrameAvailable()
        surfaceTexture.updateTexImage()
        surfaceTexture.getTransformMatrix(stMatrix)
        drawTexturedQuad()
        pixelBuffer.rewind()
        GLES20.glReadPixels(
            0,
            0,
            width,
            height,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            pixelBuffer,
        )
        pixelBuffer.rewind()
        reusableBitmap.copyPixelsFromBuffer(pixelBuffer)
        return reusableBitmap
    }

    fun currentBitmap(): Bitmap = reusableBitmap

    override fun close() {
        runCatching { surface.release() }
        runCatching { surfaceTexture.release() }
        runCatching { handlerThread.quitSafely() }
        runCatching {
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            GLES20.glDeleteProgram(programId)
        }
        runCatching {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        if (!reusableBitmap.isRecycled) {
            reusableBitmap.recycle()
        }
    }

    private fun awaitFrameAvailable() {
        frameLock.withLock {
            var remainingNanos = TimeUnit.MILLISECONDS.toNanos(FRAME_WAIT_TIMEOUT_MS)
            while (!frameAvailable && remainingNanos > 0L) {
                remainingNanos = frameCondition.awaitNanos(remainingNanos)
            }
            check(frameAvailable) { "Timed out waiting for decoded video frame" }
            frameAvailable = false
        }
    }

    private fun drawTexturedQuad() {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(textureUniformHandle, 0)
        GLES20.glUniformMatrix4fv(stMatrixHandle, 1, false, stMatrix, 0)

        vertexBuffer.position(0)
        GLES20.glVertexAttribPointer(
            positionHandle,
            2,
            GLES20.GL_FLOAT,
            false,
            STRIDE_BYTES,
            vertexBuffer,
        )
        GLES20.glEnableVertexAttribArray(positionHandle)

        vertexBuffer.position(2)
        GLES20.glVertexAttribPointer(
            texCoordHandle,
            2,
            GLES20.GL_FLOAT,
            false,
            STRIDE_BYTES,
            vertexBuffer,
        )
        GLES20.glEnableVertexAttribArray(texCoordHandle)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(texCoordHandle)
        GLES20.glFinish()
    }

    private fun chooseEglConfig(display: EGLDisplay): EGLConfig {
        val attribs =
            intArrayOf(
                EGL14.EGL_RED_SIZE,
                8,
                EGL14.EGL_GREEN_SIZE,
                8,
                EGL14.EGL_BLUE_SIZE,
                8,
                EGL14.EGL_ALPHA_SIZE,
                8,
                EGL14.EGL_RENDERABLE_TYPE,
                EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE,
                EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE,
            )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0)) {
            "eglChooseConfig failed"
        }
        return checkNotNull(configs[0]) { "No matching EGLConfig found" }
    }

    private fun createEglContext(display: EGLDisplay, config: EGLConfig): EGLContext {
        val attribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, attribs, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        return context
    }

    private fun createPbufferSurface(
        display: EGLDisplay,
        config: EGLConfig,
        width: Int,
        height: Int,
    ): EGLSurface {
        val attribs = intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE)
        val surface = EGL14.eglCreatePbufferSurface(display, config, attribs, 0)
        check(surface != EGL14.EGL_NO_SURFACE) { "eglCreatePbufferSurface failed" }
        return surface
    }

    private fun createExternalOesTexture(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val texId = textures[0]
        check(texId != 0) { "glGenTextures failed" }
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        return texId
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        check(program != 0) { "glCreateProgram failed" }
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
        check(linkStatus[0] == GLES20.GL_TRUE) {
            "Program link failed: ${GLES20.glGetProgramInfoLog(program)}"
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "glCreateShader failed for type $type" }
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] == GLES20.GL_TRUE) {
            val info = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            "Shader compile failed: $info"
        }
        return shader
    }

    private companion object {
        private const val FRAME_WAIT_TIMEOUT_MS = 2_500L
        private const val STRIDE_BYTES = 4 * 4

        // Flip Y in NDC-vs-UV so glReadPixels row 0 (OpenGL bottom) receives the video top.
        private val QUAD_VERTICES =
            floatArrayOf(
                -1f,
                -1f,
                0f,
                1f,
                1f,
                -1f,
                1f,
                1f,
                -1f,
                1f,
                0f,
                0f,
                1f,
                1f,
                1f,
                0f,
            )

        private const val VERTEX_SHADER =
            """
            uniform mat4 uSTMatrix;
            attribute vec4 aPosition;
            attribute vec4 aTextureCoord;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vTextureCoord = (uSTMatrix * aTextureCoord).xy;
            }
            """

        private const val FRAGMENT_SHADER =
            """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTextureCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = vec4(texture2D(sTexture, vTextureCoord).rgb, 1.0);
            }
            """
    }
}
