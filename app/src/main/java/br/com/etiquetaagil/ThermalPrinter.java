package br.com.etiquetaagil;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.concurrent.TimeUnit;

public final class ThermalPrinter {
    public enum Protocol { ZPL, TSPL }

    private static final int MAX_PIXELS = 12_000_000;
    private static final int MAX_DIMENSION_DOTS = 16_000;

    public record Config(String host, int port, Protocol protocol, int dpi, double gapMm) {
        public Config {
            host = host == null ? "" : host.trim();
            if (host.isEmpty() || host.length() > 253 || host.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException("Informe o endereço IP ou o nome da impressora na rede.");
            }
            if (port < 1 || port > 65535) {
                throw new IllegalArgumentException("Informe uma porta TCP entre 1 e 65535.");
            }
            validateSettings(protocol, dpi, gapMm);
        }
    }

    private ThermalPrinter() {}

    /** Sends one job over TCP. Call on a background thread and use a snapshot of the label. */
    public static void print(Label label, Config config, int copies) throws IOException {
        byte[] job = createJob(label, config.protocol(), config.dpi(), config.gapMm(), copies);
        send(config, job);
    }

    static byte[] createJob(Label label, Protocol protocol, int dpi, double gapMm, int copies) {
        validateSettings(protocol, dpi, gapMm);
        label.validate();
        if (copies < 1 || copies > 999) {
            throw new IllegalArgumentException("Informe uma quantidade entre 1 e 999 etiquetas.");
        }
        // Thermal heads use these nominal dot densities for the three common DPI settings.
        int dotsPerMm = switch (dpi) {
            case 203 -> 8;
            case 300 -> 12;
            case 600 -> 24;
            default -> throw new IllegalArgumentException("Resolução de impressão inválida.");
        };
        int width = dots(label.widthMm, dotsPerMm);
        int height = dots(label.heightMm, dotsPerMm);
        if ((long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException("A etiqueta é grande para essa resolução de impressão.");
        }
        byte[] pixels = rasterize(label, width, height);
        return switch (protocol) {
            case ZPL -> ThermalRaster.zpl(pixels, width, height, copies);
            case TSPL -> ThermalRaster.tspl(pixels, width, height, label.widthMm, label.heightMm,
                    gapMm, copies);
        };
    }

    private static void validateSettings(Protocol protocol, int dpi, double gapMm) {
        if (protocol == null || (dpi != 203 && dpi != 300 && dpi != 600)) {
            throw new IllegalArgumentException("Selecione a linguagem e a resolução da impressora.");
        }
        if (!Double.isFinite(gapMm) || gapMm < 0 || gapMm > 25) {
            throw new IllegalArgumentException("Informe um intervalo entre etiquetas de 0 a 25 mm.");
        }
    }

    private static int dots(double millimeters, int dotsPerMm) {
        long dots = Math.round(millimeters * dotsPerMm);
        if (dots < 1 || dots > MAX_DIMENSION_DOTS) {
            throw new IllegalArgumentException("Tamanho da etiqueta incompatível com a resolução selecionada.");
        }
        return (int) dots;
    }

    private static byte[] rasterize(Label label, int width, int height) {
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            LabelRenderer.draw(new Canvas(image), label, new RectF(0, 0, width, height));
            int stride = ThermalRaster.rowBytes(width);
            byte[] packed = new byte[stride * height];
            int[] row = new int[width];
            for (int y = 0; y < height; y++) {
                image.getPixels(row, 0, width, 0, y, width, 1);
                for (int x = 0; x < width; x++) {
                    int pixel = row[x];
                    int brightness = 299 * (pixel >>> 16 & 0xff) + 587 * (pixel >>> 8 & 0xff) + 114 * (pixel & 0xff);
                    if (brightness < 160_000) {
                        packed[y * stride + x / 8] |= (byte) (0x80 >>> (x % 8));
                    }
                }
            }
            return packed;
        } finally {
            image.recycle();
        }
    }

    private static void send(Config config, byte[] job) throws IOException {
        InetSocketAddress destination = new InetSocketAddress(config.host(), config.port());
        if (destination.isUnresolved()) {
            throw new IOException("Endereço da impressora não encontrado na rede.");
        }
        try (Selector selector = Selector.open(); SocketChannel channel = SocketChannel.open()) {
            channel.configureBlocking(false);
            if (!channel.connect(destination)) {
                channel.register(selector, SelectionKey.OP_CONNECT);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!channel.finishConnect()) {
                    awaitReady(selector, deadline, "Tempo esgotado ao conectar à impressora.");
                }
            }

            channel.register(selector, SelectionKey.OP_WRITE);
            ByteBuffer buffer = ByteBuffer.wrap(job);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (buffer.hasRemaining()) {
                if (channel.write(buffer) == 0) {
                    awaitReady(selector, deadline, "Tempo esgotado ao enviar os dados à impressora.");
                }
            }
        }
    }

    private static void awaitReady(Selector selector, long deadline, String timeout) throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Envio interrompido.");
        }
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
            throw new SocketTimeoutException(timeout);
        }
        selector.select(Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
        selector.selectedKeys().clear();
    }
}
