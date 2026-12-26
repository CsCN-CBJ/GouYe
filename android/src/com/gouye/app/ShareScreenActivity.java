package com.gouye.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.widget.Toast;

import com.gouye.app.sync.GouyeSync;
import java.io.IOException;

public final class ShareScreenActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            finish();
            return;
        }
        Uri image = sharedImage(getIntent());
        if (image == null) {
            message("请分享一张图片");
            return;
        }
        GouyeSync sync = new GouyeSync(this);
        if (!sync.isSignedIn()) {
            startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true));
            message("请登录后重新分享图片");
            return;
        }
        String scope = sync.logScope();
        // The temporary URI grant can expire as soon as we finish.
        new Thread(() -> {
            try {
                ShareUploadJob.stage(this, scope, image);
                runOnUiThread(this::finish);
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> message(e instanceof ShareCache.InvalidImage
                        ? e.getMessage() : "图片接收失败，请重新分享"));
            }
        }, "share-copy").start();
    }

    private void message(String text) {
        Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show();
        finish();
    }

    private static Uri sharedImage(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction()) || intent.getType() == null
                || !intent.getType().startsWith("image/")) return null;
        Parcelable extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        Uri uri = extra instanceof Uri ? (Uri) extra : null;
        ClipData clip = intent.getClipData();
        if (clip != null && clip.getItemCount() > 1) return null;
        if (uri == null && clip != null && clip.getItemCount() == 1) uri = clip.getItemAt(0).getUri();
        return uri != null && "content".equals(uri.getScheme()) ? uri : null;
    }
}
