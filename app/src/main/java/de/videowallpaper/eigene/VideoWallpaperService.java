package de.videowallpaper.eigene;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.io.File;
import java.io.IOException;

public class VideoWallpaperService extends WallpaperService {

    static final String PREFS = "videowallpaper";
    static final String KEY_STAMP = "stamp";
    static final String KEY_TYPE = "type";
    static final String KEY_SOUND = "sound";
    static final String KEY_VOLUME = "volume";
    static final String KEY_FIT = "fit";
    static final String KEY_SAVER = "saver";
    static final String TYPE_VIDEO = "video";
    static final String TYPE_GIF = "gif";
    static final String VIDEO_NAME = "video.mp4";
    static final String GIF_NAME = "anim.gif";

    @Override
    public Engine onCreateEngine() {
        return new VideoEngine();
    }

    private class VideoEngine extends Engine {

        private final Handler handler = new Handler(Looper.getMainLooper());
        private MediaPlayer player;
        private GlVideoRenderer renderer;
        private Drawable image;
        private GlImageRenderer glImage;
        private Bitmap bitmap;
        private Canvas bitmapCanvas;
        private boolean prepared;
        private boolean drawing;
        private SurfaceHolder surfaceHolder;
        private SharedPreferences prefs;
        private PowerManager powerManager;

        private final Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                releasePlayer();
                ensurePlayer();
            }
        };

        private final BroadcastReceiver powerReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                updatePlayback();
            }
        };

        private final Drawable.Callback imageCallback = new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {
                drawImage();
            }

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long when) {
                handler.postAtTime(what, who, when);
            }

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {
                handler.removeCallbacks(what, who);
            }
        };

        // Starke Referenz noetig: SharedPreferences haelt Listener nur schwach.
        private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
                (sharedPreferences, key) -> {
                    if (KEY_STAMP.equals(key)) {
                        // Kurze Pause, damit die Surface vom alten Modus sauber freigegeben ist.
                        releasePlayer();
                        handler.removeCallbacks(rebuild);
                        handler.postDelayed(rebuild, 300);
                    } else if (KEY_FIT.equals(key)) {
                        if (image != null) {
                            drawImage();
                        } else {
                            releasePlayer();
                            handler.removeCallbacks(rebuild);
                            handler.postDelayed(rebuild, 300);
                        }
                    } else if (KEY_SOUND.equals(key) || KEY_VOLUME.equals(key)) {
                        applyVolume();
                    } else if (KEY_SAVER.equals(key)) {
                        updatePlayback();
                    }
                };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            prefs.registerOnSharedPreferenceChangeListener(prefsListener);
            powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
            IntentFilter filter = new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(powerReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(powerReceiver, filter);
            }
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            surfaceHolder = holder;
            ensurePlayer();
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            drawImage();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            handler.removeCallbacks(rebuild);
            releasePlayer();
            surfaceHolder = null;
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            if (visible) {
                ensurePlayer();
            }
            updatePlayback();
        }

        @Override
        public void onDestroy() {
            handler.removeCallbacks(rebuild);
            if (prefs != null) {
                prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
            }
            try {
                unregisterReceiver(powerReceiver);
            } catch (IllegalArgumentException ignored) {
                // nicht registriert
            }
            releasePlayer();
            super.onDestroy();
        }

        private void ensurePlayer() {
            if (player != null || image != null || surfaceHolder == null) {
                return;
            }
            if (TYPE_GIF.equals(prefs.getString(KEY_TYPE, TYPE_VIDEO))) {
                ensureImage();
            } else {
                ensureVideo();
            }
        }

        private void ensureImage() {
            File file = new File(getFilesDir(), GIF_NAME);
            if (!file.exists()) {
                return;
            }
            try {
                Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file));
                if (d instanceof AnimatedImageDrawable) {
                    ((AnimatedImageDrawable) d).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                }
                // Bevorzugt ueber OpenGL zeichnen: gibt die Surface beim Freigeben wieder frei,
                // sodass danach ein Video darauf laufen kann (lockCanvas() blockiert sie dauerhaft).
                int iw = d.getIntrinsicWidth();
                int ih = d.getIntrinsicHeight();
                if (iw > 0 && ih > 0) {
                    try {
                        float scale = Math.min(1f, 1280f / Math.max(iw, ih));
                        int bw = Math.max(1, Math.round(iw * scale));
                        int bh = Math.max(1, Math.round(ih * scale));
                        glImage = new GlImageRenderer(surfaceHolder.getSurface());
                        bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                        bitmapCanvas = new Canvas(bitmap);
                        d.setBounds(0, 0, bw, bh);
                    } catch (RuntimeException e) {
                        releaseImageRenderer(); // Fallback: Canvas
                    }
                }
                d.setCallback(imageCallback);
                image = d;
                updatePlayback();
            } catch (IOException | RuntimeException e) {
                releaseImageRenderer();
                image = null;
            }
        }

        private void ensureVideo() {
            File file = new File(getFilesDir(), VIDEO_NAME);
            if (!file.exists()) {
                return;
            }
            MediaPlayer mp = new MediaPlayer();
            try {
                boolean fit = prefs.getBoolean(KEY_FIT, false);
                if (fit) {
                    try {
                        renderer = new GlVideoRenderer(surfaceHolder.getSurface());
                    } catch (RuntimeException e) {
                        renderer = null; // Fallback: Zuschnitt
                    }
                }
                final boolean useCrop = renderer == null;
                mp.setSurface(renderer != null
                        ? renderer.getVideoSurface() : surfaceHolder.getSurface());
                mp.setDataSource(file.getAbsolutePath());
                mp.setLooping(true);
                mp.setOnVideoSizeChangedListener((p, w, h) -> {
                    if (renderer != null) {
                        renderer.setVideoSize(w, h);
                    }
                });
                mp.setOnPreparedListener(p -> {
                    prepared = true;
                    if (useCrop) {
                        try {
                            p.setVideoScalingMode(
                                    MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
                        } catch (RuntimeException ignored) {
                            // Skalierungsmodus optional
                        }
                    }
                    updatePlayback();
                });
                mp.setOnErrorListener((p, what, extra) -> {
                    releasePlayer();
                    return true;
                });
                player = mp;
                prepared = false;
                applyVolume();
                mp.prepareAsync();
            } catch (IOException | RuntimeException e) {
                mp.release();
                player = null;
                prepared = false;
                releaseRenderer();
            }
        }

        private void drawImage() {
            if (image == null || surfaceHolder == null || drawing) {
                return;
            }
            drawing = true;
            try {
                boolean fit = prefs.getBoolean(KEY_FIT, false);
                if (glImage != null && bitmap != null) {
                    bitmap.eraseColor(Color.BLACK);
                    image.draw(bitmapCanvas);
                    glImage.draw(bitmap, fit);
                } else {
                    drawImageCanvas(fit);
                }
            } catch (RuntimeException ignored) {
                // Frame verwerfen
            } finally {
                drawing = false;
            }
        }

        // Fallback ohne OpenGL. Achtung: belegt die Surface dauerhaft.
        private void drawImageCanvas(boolean fit) {
            Canvas canvas = null;
            try {
                canvas = surfaceHolder.lockCanvas();
                if (canvas == null) {
                    return;
                }
                int cw = canvas.getWidth();
                int ch = canvas.getHeight();
                canvas.drawColor(Color.BLACK);
                int iw = image.getIntrinsicWidth();
                int ih = image.getIntrinsicHeight();
                if (iw > 0 && ih > 0 && cw > 0 && ch > 0) {
                    float sx = (float) cw / iw;
                    float sy = (float) ch / ih;
                    float scale = fit ? Math.min(sx, sy) : Math.max(sx, sy);
                    int w = Math.round(iw * scale);
                    int h = Math.round(ih * scale);
                    int l = (cw - w) / 2;
                    int t = (ch - h) / 2;
                    image.setBounds(l, t, l + w, t + h);
                } else {
                    image.setBounds(0, 0, cw, ch);
                }
                image.draw(canvas);
            } catch (RuntimeException ignored) {
                // Frame verwerfen
            } finally {
                if (canvas != null) {
                    try {
                        surfaceHolder.unlockCanvasAndPost(canvas);
                    } catch (RuntimeException ignored) {
                        // Surface weg
                    }
                }
            }
        }

        private void applyVolume() {
            if (player == null) {
                return;
            }
            float level = Math.max(0, Math.min(100, prefs.getInt(KEY_VOLUME, 100))) / 100f;
            // Quadratische Kennlinie: wirkt gleichmaessiger als linear
            float v = prefs.getBoolean(KEY_SOUND, false) ? level * level : 0f;
            try {
                player.setVolume(v, v);
            } catch (IllegalStateException ignored) {
                // Player im ungueltigen Zustand
            }
        }

        private boolean wantPlay() {
            boolean saverActive = prefs.getBoolean(KEY_SAVER, true)
                    && powerManager != null && powerManager.isPowerSaveMode();
            return isVisible() && !saverActive;
        }

        private void updatePlayback() {
            if (image != null) {
                boolean play = wantPlay();
                if (image instanceof AnimatedImageDrawable) {
                    AnimatedImageDrawable anim = (AnimatedImageDrawable) image;
                    if (play && !anim.isRunning()) {
                        anim.start();
                    } else if (!play && anim.isRunning()) {
                        anim.stop();
                    }
                }
                if (play) {
                    drawImage();
                }
                return;
            }
            if (player == null || !prepared) {
                return;
            }
            boolean play = wantPlay();
            try {
                if (play && !player.isPlaying()) {
                    player.start();
                } else if (!play && player.isPlaying()) {
                    player.pause();
                }
            } catch (IllegalStateException ignored) {
                // Player im ungueltigen Zustand
            }
        }

        private void releasePlayer() {
            if (player != null) {
                try {
                    player.release();
                } catch (RuntimeException ignored) {
                    // bereits freigegeben
                }
                player = null;
            }
            prepared = false;
            releaseRenderer();
            if (image != null) {
                if (image instanceof AnimatedImageDrawable) {
                    ((AnimatedImageDrawable) image).stop();
                }
                image.setCallback(null);
                image = null;
            }
            releaseImageRenderer();
        }

        private void releaseImageRenderer() {
            if (glImage != null) {
                glImage.release();
                glImage = null;
            }
            bitmapCanvas = null;
            if (bitmap != null) {
                bitmap.recycle();
                bitmap = null;
            }
        }

        private void releaseRenderer() {
            if (renderer != null) {
                renderer.release();
                renderer = null;
            }
        }
    }
}
