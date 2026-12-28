package br.com.etiquetaagil;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Encodes a monochrome raster in rows of eight pixels per byte, MSB first. */
final class ThermalRaster {
    private static final byte[] HEX = "0123456789ABCDEF".getBytes(StandardCharsets.US_ASCII);
    private static final int ZPL_MAX_FIELD_BYTES = 99_999;

    private ThermalRaster() {}

    static int rowBytes(int width) {
        return (width + 7) / 8;
    }

    static byte[] zpl(byte[] bitmap, int width, int height, int copies) {
        int stride = rowBytes(width);
        ByteArrayOutputStream job = new ByteArrayOutputStream(bitmap.length * 2 + 256);
        ascii(job, "^XA^MUD^PON^PMN^LH0,0^PW" + width + "^LL" + height + "\n");
        int rowsPerField = ZPL_MAX_FIELD_BYTES / stride;
        for (int y = 0; y < height; y += rowsPerField) {
            int count = Math.min(rowsPerField, height - y) * stride;
            ascii(job, "^FO0," + y + "^GFA," + count + "," + count + "," + stride + ",");
            for (int i = y * stride, end = i + count; i < end; i++) {
                int pixel = bitmap[i] & 0xff;
                job.write(HEX[pixel >>> 4]);
                job.write(HEX[pixel & 0xf]);
            }
            ascii(job, "^FS\n");
        }
        ascii(job, "^PQ" + copies + "^XZ\n");
        return job.toByteArray();
    }

    static byte[] tspl(byte[] bitmap, int width, int height, double widthMm, double heightMm,
                       double gapMm, int copies) {
        ByteArrayOutputStream job = new ByteArrayOutputStream(bitmap.length + 128);
        String setup = String.format(Locale.ROOT, "SIZE %.2f mm,%.2f mm\r\nGAP %.2f mm,0 mm\r\n",
                widthMm, heightMm, gapMm);
        ascii(job, setup + "DIRECTION 1,0\r\nREFERENCE 0,0\r\nCLS\r\nBITMAP 0,0,"
                + rowBytes(width) + "," + height + ",0,");
        // The TSPL bitmap command uses 0 for a heated dot, the inverse of ZPL.
        for (byte pixel : bitmap) {
            job.write(~pixel);
        }
        ascii(job, "\r\nPRINT 1," + copies + "\r\n");
        return job.toByteArray();
    }

    private static void ascii(ByteArrayOutputStream output, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
        output.write(bytes, 0, bytes.length);
    }
}
