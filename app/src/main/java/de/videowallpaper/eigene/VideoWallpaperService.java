package de.videowallpaper.eigene;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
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
    static final String KEY_SOUND = "sound";
    static final String KEY_FIT = "fit";
    static final String KEY_SAVER = "saver";
    static final String VIDEO_NAME = "video.mp4";

    @Override
    public Engine onCreateEngine() {
        return new VideoEngine();
    }

    private class VideoEngine extends Engine {

        private final Handler handler = new Handler(Looper.getMainLooper());
        private MediaPlayer player;
        private GlVideoRenderer renderer;
        private boolean prepared;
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

        // Starke Referenz noetig: SharedPreferences haelt Listener nur schwach.
        private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
                (sharedPreferences, key) -> {
                    if (KEY_STAMP.equals(key)) {
                        handler.removeCallbacks(rebuild);
                        rebuild.run();
                    } else if (KEY_FIT.equals(key)) {
                        // Kurze Pause, damit die Surface vom alten Modus sauber freigegeben ist.
                        releasePlayer();
                        handler.removeCallbacks(rebuild);
                        handler.postDelayed(rebuild, 300);
                    } else if (KEY_SOUND.equals(key)) {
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
            if (player != null || surfaceHolder == null) {
                return;
            }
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

        private void applyVolume() {
            if (player == null) {
                return;
            }
            float v = prefs.getBoolean(KEY_SOUND, false) ? 1f : 0f;
            try {
                player.setVolume(v, v);
            } catch (IllegalStateException ignored) {
                // Player im ungueltigen Zustand
            }
        }

        private void updatePlayback() {
            if (player == null || !prepared) {
                return;
            }
            boolean saverActive = prefs.getBoolean(KEY_SAVER, true)
                    && powerManager != null && powerManager.isPowerSaveMode();
            boolean wantPlay = isVisible() && !saverActive;
            try {
                if (wantPlay && !player.isPlaying()) {
                    player.start();
                } else if (!wantPlay && player.isPlaying()) {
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
        }

        private void releaseRenderer() {
            if (renderer != null) {
                renderer.release();
                renderer = null;
            }
        }
    }
}
