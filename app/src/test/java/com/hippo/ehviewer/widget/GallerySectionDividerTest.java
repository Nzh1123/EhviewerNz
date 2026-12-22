package com.hippo.ehviewer.widget;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;

import com.hippo.ehviewer.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 34, qualifiers = "600dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GallerySectionDividerTest {
    @Test public void rendersIdenticalLinesWithConfiguredGapAtDeviceDensity() {
        View divider = LayoutInflater.from(new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
                R.style.AppTheme)).inflate(R.layout.item_popular_history_divider, null);
        divider.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertEquals(34, divider.getPaddingTop());
        assertEquals(34, divider.getPaddingBottom());
        assertEquals(92, divider.getMeasuredHeight());
        divider.layout(0, 0, 200, 92);
        Bitmap bitmap = Bitmap.createBitmap(200, 92, Bitmap.Config.ARGB_8888);
        divider.draw(new Canvas(bitmap));
        for (int y = 0; y < 92; y++) {
            if ((y >= 34 && y < 43) || (y >= 49 && y < 58)) assertTrue(Color.alpha(bitmap.getPixel(100, y)) >= 128);
            else assertEquals(0, Color.alpha(bitmap.getPixel(100, y)));
        }
        for (int y = 0; y < 9; y++) {
            for (int x = 0; x < 200; x++) {
                assertEquals(bitmap.getPixel(x, 34 + y), bitmap.getPixel(x, 49 + y));
            }
        }
        // Antialiasing may cover the immediately adjacent pixel at a rounded endpoint.
        assertEquals(0, Color.alpha(bitmap.getPixel(28, 38)));
        assertEquals(0, Color.alpha(bitmap.getPixel(171, 38)));
        assertTrue(Color.alpha(bitmap.getPixel(30, 38)) > 0);
        assertTrue(Color.alpha(bitmap.getPixel(169, 38)) > 0);
        assertTrue(Color.alpha(bitmap.getPixel(30, 34)) < Color.alpha(bitmap.getPixel(38, 34)));
    }

    @Test @Config(qualifiers = "xxhdpi")
    public void strokeAndGapsScaleWithDensity() {
        View divider = LayoutInflater.from(new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
                R.style.AppTheme)).inflate(R.layout.item_popular_history_divider, null);
        divider.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertEquals(7, divider.getResources().getDimensionPixelSize(R.dimen.gallery_section_divider_thickness));
        assertEquals(5, divider.getResources().getDimensionPixelSize(R.dimen.gallery_section_divider_line_gap));
        assertEquals(27, divider.getPaddingTop());
        assertEquals(27, divider.getPaddingBottom());
        assertEquals(73, divider.getMeasuredHeight());
    }
}
