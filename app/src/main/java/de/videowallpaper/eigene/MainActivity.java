package de.videowallpaper.eigene;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final int REQ_PICK_VIDEO = 1;
    private static final int REQ_PICK_GIF = 2;
    private static final int COLOR_BG = 0xFF080C12;
    private static final int COLOR_CYAN = 0xFF00CFFF;
    private static final int COLOR_GREEN = 0xFF39FF14;
    private static final int COLOR_ORANGE = 0xFFFF9800;

    private TextView status;
    private Button applyButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("VIDEO WALLPAPER");
        title.setTextColor(COLOR_CYAN);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        status.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(16);
        statusParams.bottomMargin = dp(16);
        root.addView(status, statusParams);

        Button pickButton = makeButton("VIDEO WAEHLEN", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickMedia("video/*", REQ_PICK_VIDEO);
            }
        });
        root.addView(pickButton, buttonParams());

        Button gifButton = makeButton("GIF WAEHLEN", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickMedia("image/gif", REQ_PICK_GIF);
            }
        });
        root.addView(gifButton, buttonParams());

        applyButton = makeButton("ALS HINTERGRUND SETZEN", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyWallpaper();
            }
        });
        root.addView(applyButton, buttonParams());

        root.addView(makeSwitch("Ton an", VideoWallpaperService.KEY_SOUND, false), switchParams());
        root.addView(makeSwitch("Einpassen statt Fuellen (schwarze Raender)",
                VideoWallpaperService.KEY_FIT, false), switchParams());
        root.addView(makeSwitch("Bei Energiesparmodus pausieren",
                VideoWallpaperService.KEY_SAVER, true), switchParams());

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean gif = VideoWallpaperService.TYPE_GIF.equals(
                getSharedPreferences(VideoWallpaperService.PREFS, MODE_PRIVATE)
                        .getString(VideoWallpaperService.KEY_TYPE, VideoWallpaperService.TYPE_VIDEO));
        File file = new File(getFilesDir(),
                gif ? VideoWallpaperService.GIF_NAME : VideoWallpaperService.VIDEO_NAME);
        if (file.exists()) {
            status.setText(String.format(Locale.US, "> %s geladen: %.1f MB",
                    gif ? "GIF" : "Video", file.length() / (1024.0 * 1024.0)));
            status.setTextColor(COLOR_GREEN);
            applyButton.setEnabled(true);
            applyButton.setAlpha(1f);
        } else {
            status.setText("> Kein Video/GIF gewaehlt");
            status.setTextColor(COLOR_ORANGE);
            applyButton.setEnabled(false);
            applyButton.setAlpha(0.4f);
        }
    }

    private void pickMedia(String mime, int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        try {
            startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Kein Dateiauswahl-Dialog gefunden", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        if (requestCode == REQ_PICK_VIDEO) {
            importMedia(data.getData(), VideoWallpaperService.VIDEO_NAME,
                    VideoWallpaperService.TYPE_VIDEO);
        } else if (requestCode == REQ_PICK_GIF) {
            importMedia(data.getData(), VideoWallpaperService.GIF_NAME,
                    VideoWallpaperService.TYPE_GIF);
        }
    }

    private void importMedia(final Uri uri, final String fileName, final String type) {
        status.setText("> Kopiere Datei ...");
        status.setTextColor(COLOR_CYAN);
        applyButton.setEnabled(false);
        applyButton.setAlpha(0.4f);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final File tmp = new File(getFilesDir(), "video.tmp");
                final File dst = new File(getFilesDir(), fileName);
                boolean copied = false;
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) {
                        throw new IOException("Kein Eingabestrom");
                    }
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    copied = true;
                } catch (IOException | RuntimeException e) {
                    copied = false;
                }
                final boolean ok = copied && tmp.renameTo(dst);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (ok) {
                            // Weckt laufende Wallpaper-Engines zum Neuladen.
                            getSharedPreferences(VideoWallpaperService.PREFS, MODE_PRIVATE)
                                    .edit()
                                    .putString(VideoWallpaperService.KEY_TYPE, type)
                                    .putLong(VideoWallpaperService.KEY_STAMP, System.currentTimeMillis())
                                    .apply();
                        } else {
                            tmp.delete();
                            Toast.makeText(MainActivity.this, "Kopieren fehlgeschlagen",
                                    Toast.LENGTH_LONG).show();
                        }
                        refreshStatus();
                    }
                });
            }
        }).start();
    }

    private void applyWallpaper() {
        Intent intent = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
        intent.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                new ComponentName(this, VideoWallpaperService.class));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER));
            } catch (ActivityNotFoundException e2) {
                Toast.makeText(this, "Live-Hintergrund-Auswahl nicht gefunden",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private Button makeButton(String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(COLOR_BG);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setBackgroundColor(COLOR_CYAN);
        b.setOnClickListener(listener);
        return b;
    }

    private Switch makeSwitch(String text, final String key, boolean defaultValue) {
        final SharedPreferences prefs =
                getSharedPreferences(VideoWallpaperService.PREFS, MODE_PRIVATE);
        Switch sw = new Switch(this);
        sw.setText(text);
        sw.setTextColor(0xFFCCE8F0);
        sw.setTypeface(Typeface.MONOSPACE);
        sw.setChecked(prefs.getBoolean(key, defaultValue));
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                prefs.edit().putBoolean(key, isChecked).apply();
            }
        });
        return sw;
    }

    private LinearLayout.LayoutParams switchParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(20);
        return p;
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        p.topMargin = dp(12);
        return p;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
