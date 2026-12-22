package com.hippo.ehviewer.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.Nullable;
import com.hippo.android.resource.AttrResources;
import com.hippo.ehviewer.download.GalleryPageRange;
import java.util.List;

/**
 * Shows where the pages of an edited range and the reading progress are within the gallery. The
 * only child, if visible, is placed above the page which is being read.
 */
public final class PageRangeBar extends ViewGroup {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp = getResources().getDisplayMetrics().density;
    private final int trackColor, keptColor, addedColor, removedColor, textColor, tickColor;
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
        setWillNotDraw(false);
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

    private boolean isReading() { return readingPage > 0 && getChildAt(0).getVisibility() != GONE; }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = getDefaultSize(getSuggestedMinimumWidth(), widthSpec), markerHeight = 0;
        if (isReading()) {
            getChildAt(0).measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            markerHeight = getChildAt(0).getMeasuredHeight();
        }
        int height = markerHeight + (int) Math.ceil(12 * dp + textHeight());
        setMeasuredDimension(width, resolveSize(height, heightSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (!isReading()) return;
        View marker = getChildAt(0);
        int width = marker.getMeasuredWidth();
        int left = Math.max(0, Math.min(Math.round(readingCenter() - width / 2f), getWidth() - width));
        marker.layout(left, 0, left + width, marker.getMeasuredHeight());
    }

    private float readingCenter() { return getWidth() * (readingPage - 0.5f) / total; }

    @Override protected void onDraw(Canvas canvas) {
        float width = getWidth(), top = isReading() ? getChildAt(0).getHeight() : 0, bottom = top + 10 * dp;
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
        if (!isReading()) return;
        paint.setColor(tickColor);
        float tick = Math.max(0, Math.min(readingCenter() - dp, width - 2 * dp));
        canvas.drawRect(tick, top - 4 * dp, tick + 2 * dp, bottom, paint);
    }
}
