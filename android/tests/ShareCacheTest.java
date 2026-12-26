package com.gouye.app;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;

public final class ShareCacheTest {
    private static void reject(File target, byte[] data) throws Exception {
        try {
            ShareCache.save(target, new ByteArrayInputStream(data));
            throw new AssertionError("accepted invalid image");
        } catch (ShareCache.InvalidImage expected) {
            if (target.exists()) throw new AssertionError("partial file left");
        }
    }

    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("share-test").toFile();
        File file = ShareCache.file(dir, 1);
        byte[] jpeg = {-1, -40, -1, 7};
        reject(file, new byte[0]);
        reject(file, new byte[100]);
        reject(file, Arrays.copyOf(jpeg, ShareCache.LIMIT + 1));
        byte[][] images = {Arrays.copyOf(jpeg, ShareCache.LIMIT),
                {-119,80,78,71,13,10,26,10}, {'R','I','F','F',0,0,0,0,'W','E','B','P'}};
        for (byte[] image : images) {
            ShareCache.save(file, new ByteArrayInputStream(image));
            try {
                ShareCache.save(file, new ByteArrayInputStream(jpeg));
                throw new AssertionError("duplicate overwrote existing share");
            } catch (IOException expected) { }
            if (!Arrays.equals(image, Files.readAllBytes(file.toPath()))) throw new AssertionError();
            if (!file.setLastModified(1)) throw new AssertionError();
            File next = ShareCache.file(dir, 2);
            ShareCache.save(next, new ByteArrayInputStream(jpeg));
            if (file.exists() || !next.delete()) throw new AssertionError();
        }
        Files.delete(file.getParentFile().toPath());
        Files.delete(dir.toPath());
        System.out.println("ShareCache tests passed");
    }
}
