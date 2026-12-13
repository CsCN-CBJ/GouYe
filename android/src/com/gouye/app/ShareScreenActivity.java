package com.gouye.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
import android.widget.ProgressBar;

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
    private ProgressBar progress;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        sync = new GouyeSync(this);
        image = sharedImage(getIntent());
        sharedAt = state == null ? System.currentTimeMillis() : state.getLong("sharedAt");
        saved = state != null && state.getBoolean("saved");

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xfff6f8f3);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(16), dp(20), dp(24));
        scroll.addView(body);

        TextView brand = text("狗爷", 12, 0xff60766a);
        body.addView(brand);
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("保存截图", 24, 0xff214438);
        title.setTypeface(null, Typeface.BOLD);
        title.setAccessibilityHeading(true);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = new Button(this);
        close.setText("关闭");
        close.setTextColor(0xff60766a);
        close.setTextSize(14);
        close.setAllCaps(false);
        close.setBackgroundColor(Color.TRANSPARENT);
        close.setOnClickListener(view -> finish());
        toolbar.addView(close);
        body.addView(toolbar);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(shape(Color.WHITE, 20));
        TextView source = text("来自系统分享", 16, 0xff214438);
        source.setTypeface(null, Typeface.BOLD);
        card.addView(source);
        TextView destination = text("上传到助手", 14, 0xff60766a);
        destination.setPadding(0, dp(16), 0, dp(4));
        card.addView(destination);
        card.addView(text("助手附件 / app", 15, 0xff214438));
        status = text("", 14, 0xff60766a);
        status.setPadding(0, dp(18), 0, 0);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        card.addView(status);
        LinearLayout.LayoutParams cardSize = new LinearLayout.LayoutParams(-1, -2);
        cardSize.topMargin = dp(18);
        body.addView(card, cardSize);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(0xff205b49));
        LinearLayout.LayoutParams progressSize = new LinearLayout.LayoutParams(-1, dp(4));
        progressSize.topMargin = dp(18);
        body.addView(progress, progressSize);
        action = new Button(this);
        action.setTextSize(16);
        action.setTextColor(Color.WHITE);
        action.setAllCaps(false);
        action.setMinHeight(dp(48));
        action.setStateListAnimator(null);
        action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                shape(0xff205b49, 14), shape(Color.WHITE, 14)));
        LinearLayout.LayoutParams control = new LinearLayout.LayoutParams(-1, -2);
        control.topMargin = dp(12);
        body.addView(action, control);
        setContentView(scroll);
    }

    private TextView text(String value, int size, int color) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(color);
        result.setCornerRadius(dp(radius));
        return result;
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
        progress.setVisibility(uploading ? View.VISIBLE : View.GONE);
        if (uploading) {
            action.setText("正在上传…");
            status.setText("正在上传…");
            action.setEnabled(false);
            return;
        }
        action.setEnabled(true);
        if (image == null || saved) {
            status.setText(saved ? "图片已上传到助手" : "请从系统分享一张图片");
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
            status.setText(error.isEmpty() ? "图片准备就绪" : error);
            action.setText(error.isEmpty() ? "上传到助手" : "重试上传");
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
