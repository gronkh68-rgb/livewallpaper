package de.videowallpaper.eigene;

import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

import java.io.File;
import java.io.IOException;

public class VideoWallpaperService extends WallpaperService {

    static final String PREFS = "videowallpaper";
    static final String KEY_STAMP = "stamp";
    static final String VIDEO_NAME = "video.mp4";

    @Override
    public Engine onCreateEngine() {
        return new VideoEngine();
    }

    private class VideoEngine extends Engine {

        private MediaPlayer player;
        private boolean prepared;
        private SurfaceHolder surfaceHolder;
        private SharedPreferences prefs;

        // Starke Referenz noetig: SharedPreferences haelt Listener nur schwach.
        private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
                (sharedPreferences, key) -> {
                    if (KEY_STAMP.equals(key)) {
                        releasePlayer();
                        ensurePlayer();
                    }
                };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            surfaceHolder = holder;
            ensurePlayer();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            releasePlayer();
            surfaceHolder = null;
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            if (visible) {
                ensurePlayer();
                if (player != null && prepared && !player.isPlaying()) {
                    player.start();
                }
            } else if (player != null && prepared && player.isPlaying()) {
                player.pause();
            }
        }

        @Override
        public void onDestroy() {
            if (prefs != null) {
                prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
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
                mp.setSurface(surfaceHolder.getSurface());
                mp.setDataSource(file.getAbsolutePath());
                mp.setLooping(true);
                mp.setVolume(0f, 0f);
                mp.setOnPreparedListener(p -> {
                    prepared = true;
                    try {
                        p.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
                    } catch (RuntimeException ignored) {
                        // Skalierungsmodus optional
                    }
                    if (isVisible()) {
                        p.start();
                    }
                });
                mp.setOnErrorListener((p, what, extra) -> {
                    releasePlayer();
                    return true;
                });
                player = mp;
                prepared = false;
                mp.prepareAsync();
            } catch (IOException | RuntimeException e) {
                mp.release();
                player = null;
                prepared = false;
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
        }
    }
}
