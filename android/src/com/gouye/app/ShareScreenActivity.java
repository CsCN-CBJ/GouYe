package com.gouye.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.gouye.app.sync.GouyeSync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ShareScreenActivity extends Activity {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private GouyeSync sync;
    private Uri image;
    private long sharedAt;
    private boolean uploading;
    private boolean saved;
    private String error = "";
    private TextView status;
    private Button action;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        sync = new GouyeSync(this);
        image = sharedImage(getIntent());
        sharedAt = state == null ? System.currentTimeMillis() : state.getLong("sharedAt");
        saved = state != null && state.getBoolean("saved");

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int margin = dp(24);
        body.setPadding(margin, dp(44), margin, margin);

        TextView title = new TextView(this);
        title.setText("记录屏幕");
        title.setTextSize(28);
        title.setTextColor(Color.rgb(24, 49, 42));
        title.setTypeface(null, Typeface.BOLD);
        body.addView(title);

        TextView destination = new TextView(this);
        destination.setText("保存到远程日记的「附件 / 屏幕记录」");
        destination.setTextSize(16);
        destination.setPadding(0, dp(12), 0, dp(18));
        body.addView(destination);

        status = new TextView(this);
        status.setTextSize(15);
        body.addView(status);

        action = new Button(this);
        LinearLayout.LayoutParams control = new LinearLayout.LayoutParams(-1, -2);
        control.topMargin = dp(14);
        body.addView(action, control);
        setContentView(body);
    }

    @Override protected void onResume() {
        super.onResume();
        showStatus();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putLong("sharedAt", sharedAt);
        state.putBoolean("saved", saved);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }

    private void showStatus() {
        if (uploading) {
            status.setText("正在上传…");
            action.setEnabled(false);
            return;
        }
        action.setEnabled(true);
        if (image == null || saved) {
            status.setText(saved ? "已归档" : "请从系统分享一张图片");
            action.setText("关闭");
            action.setOnClickListener(view -> finish());
        } else if (!sync.isSignedIn()) {
            status.setText(error.isEmpty() ? "登录 GouYe 后可上传截图" : error);
            action.setText("去登录");
            action.setOnClickListener(view -> {
                error = "";
                startActivity(new Intent(this, MainActivity.class)
                        .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true));
            });
        } else {
            status.setText(error);
            action.setText(error.isEmpty() ? "上传到日记" : "重试上传");
            action.setOnClickListener(view -> upload());
        }
    }

    private void upload() {
        uploading = true;
        showStatus();
        worker.execute(() -> {
            String problem = "";
            try {
                sync.uploadScreenshot(readImage(), sharedAt);
            } catch (IOException | SecurityException failure) {
                problem = failure.getMessage();
                if (problem == null || failure instanceof SecurityException) {
                    problem = "无法读取图片，请重新分享";
                }
            }
            String result = problem;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                uploading = false;
                error = result;
                saved = result.isEmpty();
                showStatus();
            });
        });
    }

    private byte[] readImage() throws IOException {
        try (InputStream input = getContentResolver().openInputStream(image)) {
            if (input == null) throw new IOException("无法读取图片，请重新分享");
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int size;
            while ((size = input.read(chunk)) != -1) {
                if (data.size() + size > MAX_BYTES) throw new IOException("图片超过 8 MB");
                data.write(chunk, 0, size);
            }
            if (data.size() == 0) throw new IOException("图片内容为空，请重新分享");
            return data.toByteArray();
        }
    }

    private static Uri sharedImage(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction()) || intent.getType() == null
                || !intent.getType().startsWith("image/")) return null;
        Parcelable extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        Uri uri = extra instanceof Uri ? (Uri) extra : null;
        ClipData clip = intent.getClipData();
        if (uri == null && clip != null && clip.getItemCount() == 1) uri = clip.getItemAt(0).getUri();
        return uri != null && "content".equals(uri.getScheme()) ? uri : null;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
