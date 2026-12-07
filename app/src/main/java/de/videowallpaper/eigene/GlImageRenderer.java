package de.videowallpaper.eigene;

import android.graphics.Bitmap;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Zeichnet Bitmaps (GIF-Frames) per OpenGL auf die Wallpaper-Surface.
 * Wichtig: Die Surface wird so ueber EGL belegt und beim Freigeben sauber getrennt,
 * damit danach wieder ein Video (MediaPlayer) darauf laufen kann. Mit lockCanvas()
 * bleibt die Surface dagegen dauerhaft belegt.
 * Alle Aufrufe laufen auf dem Main-Thread.
 */
final class GlImageRenderer {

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
            "precision mediump float;\n"
            + "varying vec2 vUv;\n"
            + "uniform sampler2D uSampler;\n"
            + "void main() {\n"
            + "  gl_FragColor = texture2D(uSampler, vUv);\n"
            + "}\n";

    private static final float[] POSITIONS = {-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f};
    private static final float[] UVS = {0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f};

    private final float[] texMatrix = new float[16];
    private final float[] mvp = new float[16];
    private final FloatBuffer posBuffer = toBuffer(POSITIONS);
    private final FloatBuffer uvBuffer = toBuffer(UVS);

    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

    private int program;
    private int textureId;
    private int locPos;
    private int locUv;
    private int locMvp;
    private int locTex;
    private int locSampler;
    private boolean released;

    GlImageRenderer(Surface windowSurface) {
        try {
            init(windowSurface);
        } catch (RuntimeException e) {
            release();
            throw e;
        }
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
        locSampler = GLES20.glGetUniformLocation(program, "uSampler");

        int[] tex = new int[1];
        GLES20.glGenTextures(1, tex, 0);
        textureId = tex[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        // Bitmap-Zeile 0 liegt oben, Textur-Koordinate v=0 unten: vertikal spiegeln.
        Matrix.setIdentityM(texMatrix, 0);
        Matrix.translateM(texMatrix, 0, 0f, 1f, 0f);
        Matrix.scaleM(texMatrix, 0, 1f, -1f, 1f);
    }

    /** Zeichnet das Bitmap bildschirmfuellend (fit=false, Zuschnitt) oder eingepasst (fit=true). */
    void draw(Bitmap bitmap, boolean fit) {
        if (released || bitmap == null || bitmap.isRecycled()) {
            return;
        }
        try {
            makeCurrent();

            int[] w = new int[1];
            int[] h = new int[1];
            EGL14.eglQuerySurface(display, eglSurface, EGL14.EGL_WIDTH, w, 0);
            EGL14.eglQuerySurface(display, eglSurface, EGL14.EGL_HEIGHT, h, 0);
            if (w[0] <= 0 || h[0] <= 0) {
                return;
            }

            float screenAspect = (float) w[0] / h[0];
            float imageAspect = (float) bitmap.getWidth() / bitmap.getHeight();
            float sx = 1f;
            float sy = 1f;
            if (fit) {
                if (imageAspect > screenAspect) {
                    sy = screenAspect / imageAspect;
                } else {
                    sx = imageAspect / screenAspect;
                }
            } else {
                if (imageAspect > screenAspect) {
                    sx = imageAspect / screenAspect;
                } else {
                    sy = screenAspect / imageAspect;
                }
            }
            Matrix.setIdentityM(mvp, 0);
            Matrix.scaleM(mvp, 0, sx, sy, 1f);

            GLES20.glViewport(0, 0, w[0], h[0]);
            GLES20.glClearColor(0f, 0f, 0f, 1f);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
            GLES20.glUniform1i(locSampler, 0);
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
