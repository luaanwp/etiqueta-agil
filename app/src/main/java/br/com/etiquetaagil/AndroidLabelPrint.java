package br.com.etiquetaagil;

import android.app.Activity;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.util.Log;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Locale;

public final class AndroidLabelPrint {
    private static final double POINTS_PER_MM = 72.0 / 25.4;

    private AndroidLabelPrint() {}

    public static void print(Activity activity, Label label) {
        label.validate();
        PrintManager manager = activity.getSystemService(PrintManager.class);
        if (manager == null) {
            throw new IllegalStateException("Serviço de impressão do Android indisponível.");
        }
        String jobName = label.name.trim().isEmpty() ? "Etiqueta" : label.name;
        String mediaName = String.format(Locale.getDefault(), "Etiqueta %.1f × %.1f mm",
                label.widthMm, label.heightMm);
        PrintAttributes.MediaSize media = new PrintAttributes.MediaSize("ETIQUETA_AGIL_LABEL", mediaName,
                millis(label.widthMm), millis(label.heightMm));
        PrintAttributes defaults = new PrintAttributes.Builder()
                .setMediaSize(media)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .setColorMode(PrintAttributes.COLOR_MODE_MONOCHROME)
                .build();
        manager.print(jobName, new Adapter(label.copy(), jobName), defaults);
    }

    private static int millis(double millimeters) {
        return (int) Math.round(millimeters * 1000 / 25.4);
    }

    private static float points(double millimeters) {
        return (float) (millimeters * POINTS_PER_MM);
    }

    private record PageSize(int width, int height, RectF labelRect) {
        private static PageSize from(PrintAttributes attributes, Label label) {
            PrintAttributes.MediaSize media = attributes.getMediaSize();
            if (media == null) {
                return null;
            }
            int pageWidth = Math.round(media.getWidthMils() * 0.072f);
            int pageHeight = Math.round(media.getHeightMils() * 0.072f);
            float labelWidth = points(label.widthMm);
            float labelHeight = points(label.heightMm);
            if (pageWidth + 0.6f < labelWidth || pageHeight + 0.6f < labelHeight) {
                return null;
            }

            // Keep label size on larger paper; only round to the page boundary at matching sizes.
            labelWidth = Math.min(labelWidth, pageWidth);
            labelHeight = Math.min(labelHeight, pageHeight);
            float left = (pageWidth - labelWidth) / 2;
            float top = (pageHeight - labelHeight) / 2;
            RectF bounds = new RectF(left, top, left + labelWidth, top + labelHeight);
            PrintAttributes.Margins margins = attributes.getMinMargins();
            if (margins != null && !insidePrintableArea(bounds, label, margins, pageWidth, pageHeight)) {
                return null;
            }
            return new PageSize(pageWidth, pageHeight, bounds);
        }

        private static boolean insidePrintableArea(RectF bounds, Label label, PrintAttributes.Margins margins,
                                                   int width, int height) {
            float xScale = bounds.width() / (float) label.widthMm;
            float yScale = bounds.height() / (float) label.heightMm;
            float left = margins.getLeftMils() * 0.072f;
            float top = margins.getTopMils() * 0.072f;
            float right = width - margins.getRightMils() * 0.072f;
            float bottom = height - margins.getBottomMils() * 0.072f;
            return bounds.left + (float) label.marginLeftMm * xScale >= left - 0.6f
                    && bounds.top + (float) label.marginTopMm * yScale >= top - 0.6f
                    && bounds.right - (float) label.marginRightMm * xScale <= right + 0.6f
                    && bounds.bottom - (float) label.marginBottomMm * yScale <= bottom + 0.6f;
        }
    }

    private static final class Adapter extends PrintDocumentAdapter {
        private final Label label;
        private final String jobName;
        private PageSize size;

        private Adapter(Label label, String jobName) {
            this.label = label;
            this.jobName = jobName;
        }

        @Override
        public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                             CancellationSignal cancellation, LayoutResultCallback callback, Bundle extras) {
            if (cancellation.isCanceled()) {
                callback.onLayoutCancelled();
                return;
            }
            size = PageSize.from(newAttributes, label);
            if (size == null) {
                callback.onLayoutFailed("A etiqueta não cabe na área de impressão. Ajuste o papel ou as margens.");
                return;
            }
            PrintDocumentInfo document = new PrintDocumentInfo.Builder(jobName + ".pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(1)
                    .build();
            callback.onLayoutFinished(document, !newAttributes.equals(oldAttributes));
        }

        @Override
        public void onWrite(PageRange[] pages, ParcelFileDescriptor destination, CancellationSignal cancellation,
                            WriteResultCallback callback) {
            PageSize currentSize = size;
            new Thread(() -> write(pages, destination, cancellation, callback, currentSize),
                    "etiqueta-pdf").start();
        }

        private void write(PageRange[] pages, ParcelFileDescriptor destination, CancellationSignal cancellation,
                           WriteResultCallback callback, PageSize currentSize) {
            PageRange[] written = {};
            try (OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(destination)) {
                if (!cancellation.isCanceled() && includesLabel(pages)) {
                    if (currentSize == null) {
                        throw new IOException("Layout da página indisponível.");
                    }
                    writePdf(output, currentSize);
                    written = new PageRange[]{new PageRange(0, 0)};
                }
            } catch (IOException | RuntimeException error) {
                if (cancellation.isCanceled()) {
                    callback.onWriteCancelled();
                } else {
                    Log.w("EtiquetaAgil", "Falha ao gerar PDF para impressão", error);
                    callback.onWriteFailed("Não foi possível preparar a etiqueta para impressão.");
                }
                return;
            }
            if (cancellation.isCanceled() || written.length == 0) {
                callback.onWriteCancelled();
            } else {
                callback.onWriteFinished(written);
            }
        }

        private void writePdf(OutputStream output, PageSize size) throws IOException {
            PdfDocument document = new PdfDocument();
            try {
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(size.width(), size.height(), 0).create();
                PdfDocument.Page page = document.startPage(info);
                try {
                    LabelRenderer.draw(page.getCanvas(), label, size.labelRect());
                } finally {
                    document.finishPage(page);
                }
                document.writeTo(output);
            } finally {
                document.close();
            }
        }

        private boolean includesLabel(PageRange[] pages) {
            for (PageRange range : pages) {
                if (range.getStart() == 0) {
                    return true;
                }
            }
            return false;
        }
    }
}
