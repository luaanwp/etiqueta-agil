package br.com.etiquetaagil;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;

/** Draws the same label on the preview, thermal bitmap, and PDF canvases. */
public final class LabelRenderer {
    private static final float UNITS_PER_MM = 10f;
    private static final Typeface HEADING = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    private static final Typeface BODY = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface RETAIL_PRODUCT = Typeface.create("sans-serif", Typeface.BOLD);
    private static final Typeface RETAIL_PRICE = Build.VERSION.SDK_INT >= 28
            ? Typeface.create(BODY, 900, false) : Typeface.create("sans-serif-black", Typeface.NORMAL);

    private LabelRenderer() {}

    public static void draw(Canvas canvas, Label label, RectF destination) {
        if (label.widthMm <= 0 || label.heightMm <= 0 || destination.isEmpty()) {
            return;
        }
        float width = units(label.widthMm);
        float height = units(label.heightMm);
        int saved = canvas.save();
        try {
            canvas.translate(destination.left, destination.top);
            canvas.scale(destination.width() / width, destination.height() / height);
            canvas.clipRect(0, 0, width, height);
            canvas.drawColor(Color.WHITE);
            if (label.cornerRadiusMm > 0) {
                float radius = units(label.cornerRadiusMm);
                Path stock = new Path();
                stock.addRoundRect(0, 0, width, height, radius, radius, Path.Direction.CW);
                canvas.clipPath(stock);
            }

            RectF content = new RectF(units(label.marginLeftMm), units(label.marginTopMm),
                    width - units(label.marginRightMm), height - units(label.marginBottomMm));
            if (content.isEmpty()) {
                return;
            }
            canvas.clipRect(content);
            if (label.border) {
                drawBorder(canvas, content);
                float inset = Math.min(units(1.1), Math.min(content.width(), content.height()) / 8);
                content.inset(inset, inset);
            }
            if (!label.footerPngBase64.isEmpty()) {
                float footerTop = Math.max(content.top, content.bottom - units(label.footerHeightMm));
                drawFooter(canvas, label, new RectF(content.left, footerTop, content.right, content.bottom));
                content.bottom = footerTop;
            }
            drawFields(canvas, label, content);
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    private static void drawFooter(Canvas canvas, Label label, RectF area) {
        Bitmap image = FooterArtwork.bitmap(label.footerPngBase64);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        float top = area.top;
        if (label.footerSeparator) {
            float thickness = Math.min(units(0.25), area.height() / 6);
            paint.setColor(Color.BLACK);
            canvas.drawRect(area.left, top, area.right, top + thickness, paint);
            top += thickness;
        }
        float verticalPadding = Math.min(units(0.25), (area.bottom - top) / 8);
        top += verticalPadding;
        float availableHeight = area.bottom - verticalPadding - top;
        float slot = area.width() / label.footerRepeats;
        float horizontalPadding = Math.min(units(0.3), slot / 8);
        float scale = Math.min((slot - 2 * horizontalPadding) / image.getWidth(), availableHeight / image.getHeight());
        float halfWidth = image.getWidth() * scale / 2;
        float halfHeight = image.getHeight() * scale / 2;
        float centerY = top + availableHeight / 2;
        RectF destination = new RectF();
        for (int index = 0; index < label.footerRepeats; index++) {
            float centerX = area.left + (index + 0.5f) * slot;
            destination.set(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight);
            canvas.drawBitmap(image, null, destination, paint);
        }
    }

    private static void drawBorder(Canvas canvas, RectF content) {
        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setColor(Color.BLACK);
        border.setStyle(Paint.Style.STROKE);
        float stroke = Math.min(units(0.25), Math.min(content.width(), content.height()) / 8);
        border.setStrokeWidth(stroke);
        RectF bounds = new RectF(content);
        bounds.inset(stroke / 2, stroke / 2);
        canvas.drawRect(bounds, border);
    }

    private static void drawFields(Canvas canvas, Label label, RectF content) {
        int width = (int) content.width();
        if (width < 1 || content.height() < 1) {
            return;
        }
        Layout.Alignment alignment = switch (label.alignment) {
            case "left" -> Layout.Alignment.ALIGN_NORMAL;
            case "right" -> Layout.Alignment.ALIGN_OPPOSITE;
            default -> Layout.Alignment.ALIGN_CENTER;
        };
        String price = label.price.replace('\n', ' ').replace('\r', ' ');
        Fields fields = layout(label, price, width, alignment, 1f);
        if (!fields.fits(width, content.height())) {
            float low = 0;
            float high = 1;
            Fields best = null;
            for (int i = 0; i < 12; i++) {
                float scale = (low + high) / 2;
                Fields candidate = layout(label, price, width, alignment, scale);
                if (candidate.fits(width, content.height())) {
                    best = candidate;
                    low = scale;
                } else {
                    high = scale;
                }
            }
            if (best == null) {
                return;
            }
            fields = best;
        }

        canvas.clipRect(content);
        canvas.translate(content.left + (content.width() - width) / 2,
                content.centerY() - fields.height() / 2);
        for (StaticLayout line : fields.lines()) {
            if (line != null) {
                line.draw(canvas);
                canvas.translate(0, line.getHeight() + fields.gap());
            }
        }
    }

    private static Fields layout(Label label, String price, int width, Layout.Alignment alignment,
                                 float scale) {
        boolean retail = "retail".equals(label.typeStyle);
        StaticLayout[] lines = {
                layoutLine(label.product, units(label.productSizeMm) * scale,
                        retail ? RETAIL_PRODUCT : HEADING, 1f, width, alignment),
                layoutLine(price, units(label.priceSizeMm) * scale,
                        retail ? RETAIL_PRICE : HEADING, retail ? 1.45f : 1f, width, alignment),
                layoutLine(label.subtitle, units(label.subtitleSizeMm) * scale, BODY, 1f, width, alignment)
        };
        float gap = units(label.contentGapMm) * scale;
        int count = 0;
        float height = 0;
        for (StaticLayout line : lines) {
            if (line != null) {
                count++;
                height += line.getHeight();
            }
        }
        return new Fields(lines, gap, height + Math.max(0, count - 1) * gap);
    }

    private static StaticLayout layoutLine(String text, float size, Typeface typeface, float widthScale, int width,
                                           Layout.Alignment alignment) {
        if (text.trim().isEmpty()) {
            return null;
        }
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTypeface(typeface);
        paint.setTextSize(size);
        paint.setTextScaleX(widthScale);
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(alignment)
                .setTextDirection(TextDirectionHeuristics.LTR)
                .setIncludePad(true)
                .build();
    }

    private static float units(double millimeters) {
        return (float) (millimeters * UNITS_PER_MM);
    }

    private record Fields(StaticLayout[] lines, float gap, float height) {
        private boolean fits(int width, float availableHeight) {
            if (height > availableHeight) {
                return false;
            }
            for (int field = 0; field < lines.length; field++) {
                StaticLayout layout = lines[field];
                if (layout == null) {
                    continue;
                }
                if (field == 1 && layout.getLineCount() > 1) {
                    return false;
                }
                for (int line = 0; line < layout.getLineCount(); line++) {
                    if (layout.getLineMax(line) > width) {
                        return false;
                    }
                }
            }
            return true;
        }
    }
}
