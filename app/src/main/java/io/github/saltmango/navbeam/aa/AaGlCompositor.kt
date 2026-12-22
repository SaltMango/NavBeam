package io.github.saltmango.navbeam.aa

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * OpenGL ES 2.0 dual-output compositor for Android Auto video.
 *
 * The Android Auto H.264 decoder renders into [inputSurface] (800x480 OES external texture).
 * Every incoming frame is immediately latched so AA's MediaCodec decoder never stalls.
 * - When the Motorcycle Dash encoder surface is attached via [setOutput], a paced clock samples
 *   [DashFrameFit.Mapping] (`source` -> `dest` + black `cover` bands) into the encoder surface at
 *   Dash pacing (active FPS on new pictures, idle FPS repeat when still, or black until first frame).
 * - When the phone's Android Auto Preview screen attaches a surface via [setPreview], the full
 *   800x480 picture is drawn simultaneously with swap-interval 0 (never blocking the Dash frame).
 */
@Suppress("TooManyFunctions")
internal class AaGlCompositor(
    private val log: (String) -> Unit,
) {
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val gl = GlState()

    @Volatile
    var inputSurface: Surface? = null
        private set

    // All remaining fields are mutated on `thread` only (`busyStartMs` read from caller threads).
    private var sourceW = AaVideo.WIDTH
    private var sourceH = AaVideo.HEIGHT
    private var areaW = DashGlass.FRAME_W
    private var areaH = DashGlass.FRAME_H
    private var window = AaCompositorMath.WHOLE_PICTURE
    private var dest = RectPx(0, 0, DashGlass.FRAME_W, DashGlass.FRAME_H)
    private val viewport: RectPx get() = AaCompositorMath.viewport(dest, areaH)
    private var cover: List<RectPx> = emptyList()
    private var fitInUse: DashFrameFit.Mapping? = null

    private var previewW = 0
    private var previewH = 0
    private var activeTickMs = DEFAULT_ACTIVE_MS
    private var idleTickMs = DEFAULT_IDLE_MS
    private var hasImage = false
    private var newImage = false
    private var sinceLastFrameMs = 0L
    private var tickSpanMs = 0L
    private var nextTickAtMs = 0L
    private var ptsMs = 0.0
    private var lastStampMs = -1L
    private var onFrameSubmitted: (Long) -> Unit = {}
    private var postFailing = false

    @Volatile
    private var busyStartMs = 0L

    /** Starts EGL + creates [inputSurface]. Returns false if OpenGL ES initialization fails. */
    fun start(
        sourceW: Int = AaVideo.WIDTH,
        sourceH: Int = AaVideo.HEIGHT,
        areaW: Int = DashGlass.FRAME_W,
        areaH: Int = DashGlass.FRAME_H,
    ): Boolean {
        val t = runCatching { HandlerThread("aa-dash-compositor").apply { start() } }.getOrNull() ?: return false
        val looper = runCatching { t.looper }.getOrNull()
        val h = if (looper != null) runCatching { Handler(looper) }.getOrNull() else null
        if (h == null) {
            runCatching { t.quitSafely() }
            return false
        }
        thread = t
        handler = h

        var ok = false
        onGlThread(wait = true) {
            runCatching {
                gl.start()
                this.sourceW = sourceW
                this.sourceH = sourceH
                this.areaW = areaW
                this.areaH = areaH
                val initialMapping = DashFrameFit.wholeVisible(RectPx(0, 0, sourceW, sourceH), areaW, areaH)
                applyMappingLocked(initialMapping)
                inputSurface = gl.createInput(sourceW, sourceH, h) {
                    if (gl.latch()) {
                        hasImage = true
                        newImage = true
                        if ((!gl.hasOutput || postFailing) && gl.hasPreview) {
                            drawPreview()
                        }
                    }
                }
                ok = true
                log("AA GL compositor ready (${sourceW}x${sourceH} -> ${areaW}x${areaH})")
            }.onFailure { err ->
                log("AA GL compositor init failed: ${err.message}")
            }
        }
        if (!ok) {
            runCatching { t.quitSafely() }
            thread = null
            handler = null
        }
        return ok
    }

    /** Updates Dash crop/fit [mapping] and schedules a prompt refresh if output is active. */
    fun setMapping(mapping: DashFrameFit.Mapping): Boolean {
        var ok = false
        onGlThread(wait = true) {
            val problems = DashFrameFit.problems(mapping, sourceW, sourceH, areaW, areaH)
            if (problems.isEmpty()) {
                applyMappingLocked(mapping)
                // Force next tick to emit the updated crop/position immediately even on static map.
                sinceLastFrameMs = idleTickMs
                ok = true
            } else {
                log("AA compositor rejected mapping $problems: $mapping")
            }
        }
        return ok
    }

    private fun applyMappingLocked(mapping: DashFrameFit.Mapping) {
        fitInUse = mapping
        window = AaCompositorMath.texWindow(mapping.source, sourceW, sourceH)
        dest = mapping.dest
        cover = AaCompositorMath.coverRects(mapping.cover, areaW, areaH)
    }

    /** Updates expected source dimensions from Android Auto video config. */
    fun setSource(width: Int, height: Int) = onGlThread(wait = false) {
        if (width <= 0 || height <= 0 || (width == sourceW && height == sourceH)) return@onGlThread
        sourceW = width
        sourceH = height
        gl.resizeInput(width, height)
        fitInUse?.let { applyMappingLocked(it) }
        log("AA compositor source resized to ${width}x${height}")
    }

    /** Updates Dash frame pacing (`activeMs` while image changes, `idleMs` when static). */
    fun setPace(activeMs: Long, idleMs: Long) = onGlThread(wait = false) {
        val (normActive, normIdle) = AaCompositorMath.normalizedPace(activeMs, idleMs)
        activeTickMs = normActive
        idleTickMs = normIdle
    }

    /** Attaches Dash MediaCodec encoder input surface and starts the composition clock. */
    fun setOutput(
        encoderSurface: Surface,
        width: Int = DashGlass.FRAME_W,
        height: Int = DashGlass.FRAME_H,
        onFrameSubmitted: (Long) -> Unit = {},
    ) {
        onGlThread(wait = true) {
            runCatching {
                dropOutputLocked()
                if (width != areaW || height != areaH) {
                    areaW = width
                    areaH = height
                    fitInUse?.let { cover = AaCompositorMath.coverRects(it.cover, areaW, areaH) }
                }
                gl.attachOutput(encoderSurface, width, height)
                this.onFrameSubmitted = onFrameSubmitted
                postFailing = false
                sinceLastFrameMs = idleTickMs
                tickSpanMs = 0L
                nextTickAtMs = 0L
                handler?.post(tick)
                log("AA compositor output attached (${width}x${height}, active=${activeTickMs}ms, idle=${idleTickMs}ms)")
            }.onFailure { err ->
                log("AA compositor setOutput failed: ${err.message}")
            }
        }
    }

    /**
     * Stops the composition tick loop and detaches the encoder EGL surface before invoking [after]
     * on the GL thread so the encoder cannot be released while a swap is in flight.
     */
    fun clearOutput(after: () -> Unit = {}) {
        onGlThreadThen(after) {
            runCatching { dropOutputLocked() }
        }
    }

    /** Attaches phone preview SurfaceView surface for zero-vsync-stall mirroring. */
    fun setPreview(surface: Surface, width: Int, height: Int) = onGlThread(wait = false) {
        runCatching {
            gl.attachPreview(surface)
            previewW = width
            previewH = height
            if (hasImage) {
                drawPreview()
            }
        }.onFailure { err ->
            log("AA compositor preview attach failed: ${err.message}")
        }
    }

    /** Detaches the phone preview EGL surface without disturbing the Dash stream. */
    fun clearPreview() = onGlThread(wait = false) {
        gl.detachPreview()
    }

    /** Milliseconds spent inside the active frame draw/swap, or 0 when idle between frames. */
    fun busyMs(): Long {
        val started = busyStartMs
        return if (started == 0L) 0L else (SystemClock.uptimeMillis() - started).coerceAtLeast(0L)
    }

    /** Shuts down the GL thread, surfaces, and EGL context. */
    fun release() {
        val t = thread
        onGlThread(wait = true) {
            runCatching { dropOutputLocked() }
            inputSurface = null
            gl.release()
        }
        runCatching { t?.quitSafely() }
        thread = null
        handler = null
    }

    private fun dropOutputLocked() {
        handler?.removeCallbacks(tick)
        gl.detachOutput()
        onFrameSubmitted = {}
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!gl.hasOutput) return
            sinceLastFrameMs += tickSpanMs
            when (AaCompositorMath.decide(newImage, sinceLastFrameMs, activeTickMs, idleTickMs)) {
                AaTickAction.DRAW, AaTickAction.REPEAT -> drawAndPost()
                AaTickAction.WAIT -> Unit
            }
            val now = SystemClock.uptimeMillis()
            tickSpanMs = activeTickMs
            nextTickAtMs = AaCompositorMath.nextTickAt(nextTickAtMs, tickSpanMs, now)
            handler?.postAtTime(this, nextTickAtMs)
        }
    }

    private fun drawAndPost() {
        busyStartMs = SystemClock.uptimeMillis()
        try {
            if (gl.hasPreview && hasImage) {
                runCatching { drawPreview() }
            }

            val outputOk = runCatching {
                gl.draw(window.takeIf { hasImage }, viewport)
                gl.fillBlack(cover)

                val (nextPts, stampMs) = AaCompositorMath.advanceVideoPts(lastStampMs, ptsMs, sinceLastFrameMs)
                ptsMs = nextPts
                onFrameSubmitted(stampMs)
                val posted = gl.post(stampMs)
                if (posted) {
                    lastStampMs = stampMs
                }
                posted
            }.getOrDefault(false)

            if (!outputOk && !postFailing) {
                log("AA compositor output surface refused frame")
            }
            postFailing = !outputOk
            sinceLastFrameMs = 0L
            newImage = false
        } finally {
            busyStartMs = 0L
        }
    }

    private fun drawPreview() {
        val shown = runCatching {
            gl.drawPreview(previewW, previewH, previewViewport(sourceW, sourceH, previewW, previewH))
        }
        if (!shown.getOrDefault(false)) {
            runCatching { gl.detachPreview() }
        }
    }

    private fun onGlThread(wait: Boolean, block: () -> Unit) {
        val t = thread ?: return
        val h = handler ?: return
        if (Thread.currentThread() === t) {
            block()
            return
        }
        val done = CountDownLatch(1)
        val posted = h.post {
            try {
                block()
            } finally {
                done.countDown()
            }
        }
        if (wait && posted) {
            done.await(GL_WAIT_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun onGlThreadThen(after: () -> Unit, block: () -> Unit) {
        val h = handler
        if (h == null) {
            runCatching(after)
            return
        }
        val done = CountDownLatch(1)
        val posted = h.post {
            try {
                block()
            } finally {
                runCatching(after).onFailure { err ->
                    log("AA compositor teardown callback failed: ${err.message}")
                }
                done.countDown()
            }
        }
        if (!posted) {
            runCatching(after)
            return
        }
        if (!done.await(GL_WAIT_MS, TimeUnit.MILLISECONDS)) {
            log("AA compositor GL thread wait timed out after ${GL_WAIT_MS}ms; teardown will finish on GL thread")
        }
    }

    private class GlState {
        private var eglDisplay: EGLDisplay? = null
        private var eglContext: EGLContext? = null
        private var eglConfig: EGLConfig? = null
        private var pbuffer: EGLSurface? = null
        private var windowSurface: EGLSurface? = null
        private var previewSurface: EGLSurface? = null

        private var program = 0
        private var textureId = 0
        private var surfaceTexture: SurfaceTexture? = null
        private var inputSurface: Surface? = null
        private val texMatrix = FloatArray(16)
        private var outputW = DashGlass.FRAME_W
        private var outputH = DashGlass.FRAME_H

        private val quad: FloatBuffer = ByteBuffer
            .allocateDirect(4 * 4 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(
                    floatArrayOf(
                        -1f, -1f, 0f, 0f,
                        1f, -1f, 1f, 0f,
                        -1f, 1f, 0f, 1f,
                        1f, 1f, 1f, 1f,
                    ),
                )
                position(0)
            }

        val hasOutput: Boolean get() = windowSurface != null && windowSurface != EGL14.EGL_NO_SURFACE
        val hasPreview: Boolean get() = previewSurface != null && previewSurface != EGL14.EGL_NO_SURFACE

        fun start() {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != null && display != EGL14.EGL_NO_DISPLAY) { "eglGetDisplay failed" }
            eglDisplay = display
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
            val cfgAttrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfig = IntArray(1)
            check(EGL14.eglChooseConfig(eglDisplay, cfgAttrs, 0, configs, 0, 1, numConfig, 0) && numConfig[0] > 0) {
                "No recordable EGL config"
            }
            eglConfig = configs[0]
            eglContext = EGL14.eglCreateContext(
                eglDisplay,
                eglConfig,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
            check(eglContext != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
            pbuffer = EGL14.eglCreatePbufferSurface(
                eglDisplay,
                eglConfig,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
                0,
            )
            check(EGL14.eglMakeCurrent(eglDisplay, pbuffer, pbuffer, eglContext)) { "eglMakeCurrent failed" }

            program = buildProgram(VERTEX_SOURCE, FRAGMENT_SOURCE)
            Matrix.setIdentityM(texMatrix, 0)

            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            textureId = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        fun createInput(width: Int, height: Int, handler: Handler, onPicture: () -> Unit): Surface {
            val texture = SurfaceTexture(textureId)
            texture.setDefaultBufferSize(width, height)
            texture.setOnFrameAvailableListener({ onPicture() }, handler)
            surfaceTexture = texture
            return Surface(texture).also { inputSurface = it }
        }

        fun resizeInput(width: Int, height: Int) {
            surfaceTexture?.setDefaultBufferSize(width, height)
        }

        fun latch(): Boolean = runCatching { checkNotNull(surfaceTexture).updateTexImage() }.isSuccess

        fun attachOutput(encoderSurface: Surface, width: Int, height: Int) {
            detachOutput()
            outputW = width
            outputH = height
            windowSurface = EGL14.eglCreateWindowSurface(
                eglDisplay,
                eglConfig,
                encoderSurface,
                intArrayOf(EGL14.EGL_NONE),
                0,
            )
            check(hasOutput) { "eglCreateWindowSurface failed: 0x${Integer.toHexString(EGL14.eglGetError())}" }
        }

        fun detachOutput() {
            if (!hasOutput) return
            EGL14.eglMakeCurrent(eglDisplay, pbuffer, pbuffer, eglContext)
            EGL14.eglDestroySurface(eglDisplay, windowSurface)
            windowSurface = EGL14.EGL_NO_SURFACE
        }

        fun attachPreview(surface: Surface) {
            detachPreview()
            previewSurface = EGL14.eglCreateWindowSurface(
                eglDisplay,
                eglConfig,
                surface,
                intArrayOf(EGL14.EGL_NONE),
                0,
            )
            check(hasPreview) { "eglCreateWindowSurface (preview) failed: 0x${Integer.toHexString(EGL14.eglGetError())}" }
        }

        fun detachPreview() {
            if (!hasPreview) return
            EGL14.eglMakeCurrent(eglDisplay, pbuffer, pbuffer, eglContext)
            EGL14.eglDestroySurface(eglDisplay, previewSurface)
            previewSurface = EGL14.EGL_NO_SURFACE
        }

        fun draw(window: AaCompositorMath.TexWindow?, viewport: RectPx) {
            EGL14.eglMakeCurrent(eglDisplay, windowSurface, windowSurface, eglContext)
            GLES20.glViewport(0, 0, outputW, outputH)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (window == null) return
            drawQuad(window, viewport)
        }

        fun fillBlack(rects: List<RectPx>) {
            if (rects.isEmpty()) return
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            for (r in rects) {
                GLES20.glScissor(r.x, r.y, r.w, r.h)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            }
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }

        fun drawPreview(canvasW: Int, canvasH: Int, viewport: RectPx): Boolean {
            if (viewport.w <= 0 || viewport.h <= 0) return true
            if (!EGL14.eglMakeCurrent(eglDisplay, previewSurface, previewSurface, eglContext)) return false
            EGL14.eglSwapInterval(eglDisplay, 0)
            GLES20.glViewport(0, 0, canvasW, canvasH)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            drawQuad(AaCompositorMath.WHOLE_PICTURE, viewport)
            return EGL14.eglSwapBuffers(eglDisplay, previewSurface)
        }

        fun post(stampMs: Long): Boolean {
            EGLExt.eglPresentationTimeANDROID(eglDisplay, windowSurface, stampMs * NS_PER_MS)
            return EGL14.eglSwapBuffers(eglDisplay, windowSurface)
        }

        fun release() {
            runCatching { detachPreview() }
            runCatching { detachOutput() }
            runCatching { inputSurface?.release() }
            inputSurface = null
            runCatching { surfaceTexture?.release() }
            surfaceTexture = null
            val display = eglDisplay
            if (display != null && display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                val pb = pbuffer
                if (pb != null && pb != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pb)
                val ctx = eglContext
                if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, ctx)
            }
            pbuffer = null
            eglDisplay = null
            eglContext = null
        }

        private fun drawQuad(window: AaCompositorMath.TexWindow, viewport: RectPx) {
            surfaceTexture?.getTransformMatrix(texMatrix)
            GLES20.glViewport(viewport.x, viewport.y, viewport.w, viewport.h)
            GLES20.glUseProgram(program)
            val position = GLES20.glGetAttribLocation(program, "aPosition")
            val texCoord = GLES20.glGetAttribLocation(program, "aTexCoord")

            quad.position(0)
            GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, QUAD_STRIDE, quad)
            GLES20.glEnableVertexAttribArray(position)
            quad.position(2)
            GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, QUAD_STRIDE, quad)
            GLES20.glEnableVertexAttribArray(texCoord)

            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTexMatrix"), 1, false, texMatrix, 0)
            GLES20.glUniform4f(
                GLES20.glGetUniformLocation(program, "uWindow"),
                window.offsetU,
                window.offsetV,
                window.scaleU,
                window.scaleV,
            )

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(position)
            GLES20.glDisableVertexAttribArray(texCoord)
        }

        private fun buildProgram(vsSrc: String, fsSrc: String): Int {
            fun compile(type: Int, src: String): Int {
                val shader = GLES20.glCreateShader(type)
                GLES20.glShaderSource(shader, src)
                GLES20.glCompileShader(shader)
                val status = IntArray(1)
                GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
                check(status[0] == GLES20.GL_TRUE) { "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}" }
                return shader
            }
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, compile(GLES20.GL_VERTEX_SHADER, vsSrc))
            GLES20.glAttachShader(prog, compile(GLES20.GL_FRAGMENT_SHADER, fsSrc))
            GLES20.glLinkProgram(prog)
            val status = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
            check(status[0] == GLES20.GL_TRUE) { "Program link failed: ${GLES20.glGetProgramInfoLog(prog)}" }
            return prog
        }

        private companion object {
            const val NS_PER_MS = 1_000_000L
            const val QUAD_STRIDE = 16
            val VERTEX_SOURCE = """
                uniform mat4 uTexMatrix;
                uniform vec4 uWindow;
                attribute vec4 aPosition;
                attribute vec4 aTexCoord;
                varying vec2 vTexCoord;
                varying vec2 vPicture;
                void main() {
                    gl_Position = aPosition;
                    float u = uWindow.x + aTexCoord.x * uWindow.z;
                    float v = uWindow.y + aTexCoord.y * uWindow.w;
                    vTexCoord = (uTexMatrix * vec4(u, v, 0.0, 1.0)).xy;
                    vPicture = vec2(u, v);
                }
            """.trimIndent()

            val FRAGMENT_SOURCE = """
                #extension GL_OES_EGL_image_external : require
                precision mediump float;
                varying vec2 vTexCoord;
                varying vec2 vPicture;
                uniform samplerExternalOES sTexture;
                void main() {
                    if (vPicture.x < 0.0 || vPicture.x > 1.0 || vPicture.y < 0.0 || vPicture.y > 1.0) {
                        gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                    } else {
                        gl_FragColor = texture2D(sTexture, vTexCoord);
                    }
                }
            """.trimIndent()
        }
    }

    private companion object {
        const val GL_WAIT_MS = 2_000L
        const val DEFAULT_ACTIVE_MS = 167L
        const val DEFAULT_IDLE_MS = 250L
    }
}
