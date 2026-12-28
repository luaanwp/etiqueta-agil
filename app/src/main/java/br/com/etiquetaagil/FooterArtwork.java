package br.com.etiquetaagil;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;

final class FooterArtwork {
    private static final int MAX_SOURCE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_SOURCE_DIMENSION = 25_000;
    private static final int MAX_PNG_BYTES = 96 * 1024;
    private static final int MAX_BASE64_LENGTH = (MAX_PNG_BYTES + 2) / 3 * 4;
    private static final int MAX_WIDTH = 1024;
    private static final int MAX_HEIGHT = 256;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(2 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };

    private FooterArtwork() {}

    static String prepare(InputStream source) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int read = source.read(buffer); read != -1; read = source.read(buffer)) {
            if (bytes.size() + read > MAX_SOURCE_BYTES) throw new IOException("A imagem deve ter até 8 MB.");
            bytes.write(buffer, 0, read);
        }
        byte[] sourceBytes = bytes.toByteArray();
        BitmapFactory.Options bounds = readBounds(sourceBytes);
        if ((!"image/png".equals(bounds.outMimeType) && !"image/jpeg".equals(bounds.outMimeType))
                || !validBounds(bounds, MAX_SOURCE_DIMENSION, MAX_SOURCE_DIMENSION)) {
            throw new IOException("Escolha uma imagem PNG ou JPEG válida.");
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / (options.inSampleSize * 2) >= MAX_WIDTH
                || bounds.outHeight / (options.inSampleSize * 2) >= MAX_HEIGHT) {
            options.inSampleSize *= 2;
        }
        Bitmap image = BitmapFactory.decodeByteArray(sourceBytes, 0, sourceBytes.length, options);
        if (image == null) throw new IOException("Não foi possível abrir a imagem do rodapé.");
        boolean retained = false;
        try {
            double scale = Math.min((double) MAX_WIDTH / image.getWidth(), (double) MAX_HEIGHT / image.getHeight());
            if (scale < 1) image = resize(image, scale);
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            while (true) {
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, png)) {
                    throw new IOException("Não foi possível preparar a imagem do rodapé.");
                }
                if (png.size() <= MAX_PNG_BYTES) {
                    String encoded = Base64.getEncoder().encodeToString(png.toByteArray());
                    CACHE.put(encoded, image);
                    retained = true;
                    return encoded;
                }
                png.reset();
                image = resize(image, 0.75);
            }
        } finally {
            if (!retained) image.recycle();
        }
    }

    static Bitmap bitmap(String encoded) {
        if (encoded.length() > MAX_BASE64_LENGTH) {
            throw new IllegalArgumentException("A imagem PNG do rodapé deve ter até 96 KB.");
        }
        Bitmap cached = CACHE.get(encoded);
        if (cached != null) return cached;

        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException badEncoding) {
            throw new IllegalArgumentException("Imagem de rodapé com codificação inválida.", badEncoding);
        }
        BitmapFactory.Options bounds = readBounds(bytes);
        if (bytes.length > MAX_PNG_BYTES || !"image/png".equals(bounds.outMimeType)
                || !validBounds(bounds, MAX_WIDTH, MAX_HEIGHT)) {
            throw new IllegalArgumentException("A imagem do rodapé deve ser um PNG de até 1024 × 256 pixels e 96 KB.");
        }
        Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (image == null) throw new IllegalArgumentException("Imagem de rodapé inválida.");
        CACHE.put(encoded, image);
        return image;
    }

    private static BitmapFactory.Options readBounds(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        return bounds;
    }

    private static boolean validBounds(BitmapFactory.Options bounds, int maxWidth, int maxHeight) {
        return bounds.outWidth > 0 && bounds.outWidth <= maxWidth && bounds.outHeight > 0 && bounds.outHeight <= maxHeight;
    }

    private static Bitmap resize(Bitmap image, double scale) {
        Bitmap scaled = Bitmap.createScaledBitmap(image, Math.max(1, (int) (image.getWidth() * scale)),
                Math.max(1, (int) (image.getHeight() * scale)), true);
        if (scaled != image) image.recycle();
        return scaled;
    }
}
