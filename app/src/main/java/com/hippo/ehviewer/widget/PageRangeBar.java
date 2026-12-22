package com.hippo.ehviewer.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import com.hippo.android.resource.AttrResources;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.download.GalleryPageRange;
import java.util.List;

/** Shows where the pages of an edited range and the reading progress are within the gallery. */
public final class PageRangeBar extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp = getResources().getDisplayMetrics().density;
    private final int trackColor, keptColor, addedColor, removedColor, textColor, tickColor;
    private final Drawable readingIcon;
    private int total = 1;
    /** One-based, or 0 when the gallery has not been read. */
    private int readingPage;
    private List<GalleryPageRange.Part> parts = List.of();

    public PageRangeBar(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        addedColor = AttrResources.getAttrColor(context, androidx.appcompat.R.attr.colorPrimary);
        removedColor = AttrResources.getAttrColor(context, androidx.appcompat.R.attr.colorError);
        textColor = AttrResources.getAttrColor(context, android.R.attr.textColorSecondary);
        tickColor = AttrResources.getAttrColor(context, android.R.attr.textColorPrimary);
        trackColor = tickColor & 0xffffff | 0x1f000000;
        keptColor = tickColor & 0xffffff | 0x73000000;
        paint.setTextSize(12 * getResources().getDisplayMetrics().scaledDensity);
        readingIcon = AppCompatResources.getDrawable(context, R.drawable.v_book_open_x16).mutate();
        readingIcon.setTint(addedColor);
    }

    public void setGallery(int total, int readingPage) {
        this.total = total;
        this.readingPage = readingPage;
        requestLayout();
        invalidate();
    }

    public void setParts(List<GalleryPageRange.Part> parts) {
        this.parts = parts;
        invalidate();
    }

    private float textHeight() { return paint.descent() - paint.ascent(); }

    private float markerHeight() {
        return readingPage > 0 ? Math.max(readingIcon.getIntrinsicHeight(), textHeight()) + 4 * dp : 0;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int height = (int) Math.ceil(markerHeight() + 12 * dp + textHeight());
        setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), widthSpec), resolveSize(height, heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        float width = getWidth(), top = markerHeight(), bottom = top + 10 * dp;
        paint.setColor(trackColor);
        canvas.drawRect(0, top, width, bottom, paint);
        for (GalleryPageRange.Part part : parts) {
            paint.setColor(part.change() == GalleryPageRange.Change.KEPT ? keptColor
                    : part.change() == GalleryPageRange.Change.ADDED ? addedColor : removedColor);
            // A single page of a long gallery stays visible.
            float length = Math.max(2 * dp, width * (part.last() - part.first() + 1) / total);
            float left = Math.min(width * part.first() / total, width - length);
            canvas.drawRect(left, top, left + length, bottom, paint);
        }
        paint.setColor(textColor);
        float baseline = bottom + 2 * dp - paint.ascent();
        canvas.drawText("1", 0, baseline, paint);
        String last = Integer.toString(total);
        canvas.drawText(last, width - paint.measureText(last), baseline, paint);
        if (readingPage > 0) drawReadingPage(canvas, width, top, bottom);
    }

    private void drawReadingPage(Canvas canvas, float width, float top, float bottom) {
        float center = width * (readingPage - 0.5f) / total;
        paint.setColor(tickColor);
        float tick = Math.max(0, Math.min(center - dp, width - 2 * dp));
        canvas.drawRect(tick, top - 3 * dp, tick + 2 * dp, bottom, paint);
        String page = Integer.toString(readingPage);
        int icon = readingIcon.getIntrinsicWidth();
        float content = icon + 4 * dp + paint.measureText(page), middle = (top - 4 * dp) / 2;
        int left = Math.round(Math.max(0, Math.min(center - content / 2, width - content)));
        int iconTop = Math.round(middle - icon / 2f);
        readingIcon.setBounds(left, iconTop, left + icon, iconTop + icon);
        readingIcon.draw(canvas);
        paint.setColor(addedColor);
        canvas.drawText(page, left + icon + 4 * dp, middle - (paint.ascent() + paint.descent()) / 2, paint);
    }
}
