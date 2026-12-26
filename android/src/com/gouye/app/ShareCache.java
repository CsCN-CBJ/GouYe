package com.gouye.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

final class ShareCache {
    static final int LIMIT = 8 * 1024 * 1024;
    static final long TTL = TimeUnit.DAYS.toMillis(1);

    static final class InvalidImage extends IOException {
        InvalidImage(String message) { super(message); }
    }

    static File file(File root, long id) {
        return new File(new File(root, "shares"), id + ".image");
    }

    private static boolean supported(File file) throws IOException {
        byte[] h = new byte[12];
        try (FileInputStream in = new FileInputStream(file)) {
            if (in.read(h) < 3) return false;
        }
        return (h[0] == -1 && h[1] == -40 && h[2] == -1)
                || Arrays.equals(Arrays.copyOf(h, 8), new byte[]{-119,80,78,71,13,10,26,10})
                || (h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                    && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P');
    }

    static void save(File target, InputStream input) throws IOException {
        if (input == null) throw new InvalidImage("无法读取图片，请重新分享");
        File dir = target.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException();
        File[] old = dir.listFiles();
        long cutoff = System.currentTimeMillis() - TTL;
        if (old != null) for (File f : old) if (f.lastModified() < cutoff) f.delete();
        if (!target.createNewFile()) throw new IOException();
        try (FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            int total = 0;
            for (int n; (n = input.read(buffer)) != -1;) {
                total += n;
                if (total > LIMIT) throw new InvalidImage("图片超过 8 MB");
                out.write(buffer, 0, n);
            }
            if (total == 0) throw new InvalidImage("图片内容为空，请重新分享");
            if (!supported(target)) throw new InvalidImage("请分享 PNG、JPEG 或 WebP 图片");
        } catch (IOException | RuntimeException e) {
            target.delete();
            throw e;
        }
    }
}
