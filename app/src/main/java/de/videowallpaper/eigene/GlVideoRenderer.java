package de.videowallpaper.eigene;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Zeichnet das Video per OpenGL mit schwarzen Raendern (Seitenverhaeltnis bleibt erhalten).
 * Alle Aufrufe laufen auf dem Main-Thread.
 */
final class GlVideoRenderer implements SurfaceTexture.OnFrameAvailableListener {

    private static final String VERTEX_SHADER =
            "uniform mat4 uMvp;\n"
            + "uniform mat4 uTex;\n"
            + "attribute vec4 aPos;\n"
            + "attribute vec2 aUv;\n"
            + "varying vec2 vUv;\n"
            + "void main() {\n"
            + "  gl_Position = uMvp * aPos;\n"
            + "  vUv = (uTex * vec4(aUv, 0.0, 1.0)).xy;\n"
            + "}\n";

    private static final String FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float;\n"
            + "varying vec2 vUv;\n"
            + "uniform samplerExternalOES uSampler;\n"
            + "void main() {\n"
            + "  gl_FragColor = texture2D(uSampler, vUv);\n"
            + "}\n";

    private static final float[] POSITIONS = {-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f};
    private static final float[] UVS = {0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float[] texMatrix = new float[16];
    private final float[] mvp = new float[16];
    private final FloatBuffer posBuffer = toBuffer(POSITIONS);
    private final FloatBuffer uvBuffer = toBuffer(UVS);

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private SurfaceTexture surfaceTexture;
    private Surface videoSurface;

    private int program;
    private int textureId;
    private int locPos;
    private int locUv;
    private int locMvp;
    private int locTex;
    private int videoWidth;
    private int videoHeight;
    private boolean released;

    GlVideoRenderer(Surface windowSurface) {
        try {
            init(windowSurface);
        } catch (RuntimeException e) {
            release();
            throw e;
        }
    }

    Surface getVideoSurface() {
        return videoSurface;
    }

    void setVideoSize(int width, int height) {
        videoWidth = width;
        videoHeight = height;
    }

    private void init(Surface windowSurface) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY) {
            throw new RuntimeException("EGL: kein Display");
        }
        int[] version = new int[2];
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            throw new RuntimeException("EGL: Initialisierung fehlgeschlagen");
        }
        int[] configAttribs = {
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] numConfigs = new int[1];
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)
                || numConfigs[0] < 1) {
            throw new RuntimeException("EGL: keine passende Config");
        }
        int[] contextAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0);
        if (context == EGL14.EGL_NO_CONTEXT) {
            throw new RuntimeException("EGL: Context fehlgeschlagen");
        }
        int[] surfaceAttribs = {EGL14.EGL_NONE};
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], windowSurface, surfaceAttribs, 0);
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            throw new RuntimeException("EGL: Window-Surface fehlgeschlagen");
        }
        makeCurrent();

        program = buildProgram();
        locPos = GLES20.glGetAttribLocation(program, "aPos");
        locUv = GLES20.glGetAttribLocation(program, "aUv");
        locMvp = GLES20.glGetUniformLocation(program, "uMvp");
        locTex = GLES20.glGetUniformLocation(program, "uTex");

        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        textureId = tex[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        surfaceTexture = new SurfaceTexture(textureId);
        surfaceTexture.setOnFrameAvailableListener(this, handler);
        videoSurface = new Surface(surfaceTexture);
    }

    @Override
    public void onFrameAvailable(SurfaceTexture st) {
        draw();
    }

    private void draw() {
        if (released) {
            return;
        }
        try {
            makeCurrent();
            surfaceTexture.updateTexImage();
            surfaceTexture.getTransformMatrix(texMatrix);

            int[] w = new int[1];
            int[] h = new int[1];
            EGL14.eglQuerySurface(display, eglSurface, EGL14.EGL_WIDTH, w, 0);
            EGL14.eglQuerySurface(display, eglSurface, EGL14.EGL_HEIGHT, h, 0);
            if (w[0] <= 0 || h[0] <= 0) {
                return;
            }

            Matrix.setIdentityM(mvp, 0);
            if (videoWidth > 0 && videoHeight > 0) {
                float screenAspect = (float) w[0] / h[0];
                float videoAspect = (float) videoWidth / videoHeight;
                if (videoAspect > screenAspect) {
                    Matrix.scaleM(mvp, 0, 1f, screenAspect / videoAspect, 1f);
                } else {
                    Matrix.scaleM(mvp, 0, videoAspect / screenAspect, 1f, 1f);
                }
            }

            GLES20.glViewport(0, 0, w[0], h[0]);
            GLES20.glClearColor(0f, 0f, 0f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId);
            GLES20.glUniformMatrix4fv(locMvp, 1, false, mvp, 0);
            GLES20.glUniformMatrix4fv(locTex, 1, false, texMatrix, 0);

            GLES20.glEnableVertexAttribArray(locPos);
            GLES20.glVertexAttribPointer(locPos, 2, GLES20.GL_FLOAT, false, 0, posBuffer);
            GLES20.glEnableVertexAttribArray(locUv);
            GLES20.glVertexAttribPointer(locUv, 2, GLES20.GL_FLOAT, false, 0, uvBuffer);

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

            GLES20.glDisableVertexAttribArray(locPos);
            GLES20.glDisableVertexAttribArray(locUv);

            EGL14.eglSwapBuffers(display, eglSurface);
        } catch (RuntimeException ignored) {
            // Einzelnes Frame verwerfen
        }
    }

    void release() {
        if (released) {
            return;
        }
        released = true;
        handler.removeCallbacksAndMessages(null);
        if (surfaceTexture != null) {
            surfaceTexture.setOnFrameAvailableListener(null);
        }
        if (videoSurface != null) {
            videoSurface.release();
            videoSurface = null;
        }
        if (surfaceTexture != null) {
            surfaceTexture.release();
            surfaceTexture = null;
        }
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (eglSurface != EGL14.EGL_NO_SURFACE && context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context);
                if (program != 0) {
                    GLES20.glDeleteProgram(program);
                }
                if (textureId != 0) {
                    GLES20.glDeleteTextures(1, new int[]{textureId}, 0);
                }
            }
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT);
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(display, eglSurface);
            }
            if (context != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(display, context);
            }
        }
        eglSurface = EGL14.EGL_NO_SURFACE;
        context = EGL14.EGL_NO_CONTEXT;
    }

    private void makeCurrent() {
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) {
            throw new RuntimeException("EGL: makeCurrent fehlgeschlagen");
        }
    }

    private static int buildProgram() {
        int vs = compile(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fs = compile(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        int prog = GLES20.glCreateProgram();
        GLES20.glAttachShader(prog, vs);
        GLES20.glAttachShader(prog, fs);
        GLES20.glLinkProgram(prog);
        int[] status = new int[1];
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0);
        GLES20.glDeleteShader(vs);
        GLES20.glDeleteShader(fs);
        if (status[0] == 0) {
            GLES20.glDeleteProgram(prog);
            throw new RuntimeException("GL: Programm-Link fehlgeschlagen");
        }
        return prog;
    }

    private static int compile(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            GLES20.glDeleteShader(shader);
            throw new RuntimeException("GL: Shader-Kompilierung fehlgeschlagen");
        }
        return shader;
    }

    private static FloatBuffer toBuffer(float[] data) {
        FloatBuffer fb = ByteBuffer.allocateDirect(data.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        fb.put(data).position(0);
        return fb;
    }
}
