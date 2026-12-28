package br.com.etiquetaagil;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

final class LabelPreview extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF paper = new RectF();
    private final Path outline = new Path();
    private final DashPathEffect guide;
    private Label label;

    LabelPreview(Context context) {
        super(context);
        float density = getResources().getDisplayMetrics().density;
        guide = new DashPathEffect(new float[]{3 * density, 3 * density}, 0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    void setLabel(Label label) {
        this.label = label.copy();
        setContentDescription("Prévia da etiqueta. " + label.product + " " + label.price + " " + label.subtitle);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (label == null) return;
        float density = getResources().getDisplayMetrics().density;
        float spacing = 14 * density;
        paint.setColor(0xFFBFC3B7);
        for (float x = spacing; x < getWidth(); x += spacing) {
            for (float y = spacing; y < getHeight(); y += spacing) {
                canvas.drawCircle(x, y, 0.75f * density, paint);
            }
        }
        float inset = 21 * density;
        float size = (float) Math.min((getWidth() - 2 * inset) / label.widthMm,
                (getHeight() - 2 * inset) / label.heightMm);
        if (size <= 0) return;
        float width = (float) label.widthMm * size;
        float height = (float) label.heightMm * size;
        paper.set((getWidth() - width) / 2, (getHeight() - height) / 2,
                (getWidth() + width) / 2, (getHeight() + height) / 2);
        paint.setColor(0xFFFFFFFF);
        paint.setShadowLayer(7 * density, 0, 4 * density, 0x300F1B14);
        float radius = (float) label.cornerRadiusMm * size;
        canvas.drawRoundRect(paper, radius, radius, paint);
        paint.clearShadowLayer();
        int saved = canvas.save();
        if (radius > 0) {
            outline.rewind();
            outline.addRoundRect(paper, radius, radius, Path.Direction.CW);
            canvas.clipPath(outline);
        }
        LabelRenderer.draw(canvas, label, paper);

        paint.setColor(0x609D370F);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setPathEffect(guide);
        canvas.drawRect(paper.left + (float) label.marginLeftMm * size,
                paper.top + (float) label.marginTopMm * size,
                paper.right - (float) label.marginRightMm * size,
                paper.bottom - (float) label.marginBottomMm * size, paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        canvas.restoreToCount(saved);
    }
}
