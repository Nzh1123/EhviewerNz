package com.hippo.lib.glview.image;

import android.app.Application;
import android.graphics.Bitmap;
import android.os.SystemClock;

import com.hippo.lib.image.Image;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Platform-decoded animations are drawn once per due frame, not on a fixed fast timer. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class ImageTextureFrameAnimationTest {
    @Test public void finishedAnimationIsNotRedrawn() throws Exception {
        FrameImage image = new FrameImage(false, -1L);
        play(image, () -> {
            await(() -> image.renders.get() == 1);
            Thread.sleep(600);
            assertEquals(1, image.renders.get());
        });
    }

    @Test public void frameIsNotRedrawnBeforeItIsDue() throws Exception {
        FrameImage image = new FrameImage(true, TimeUnit.MINUTES.toMillis(1));
        play(image, () -> {
            await(() -> image.renders.get() == 1);
            Thread.sleep(600);
            assertEquals(1, image.renders.get());
        });
    }

    @Test public void dueFramesAreDrawnAgain() throws Exception {
        FrameImage image = new FrameImage(true, 0L);
        play(image, () -> await(() -> image.renders.get() >= 5));
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void play(FrameImage image, Body body) throws Exception {
        assertTrue(image.obtain());
        ImageTexture texture = new ImageTexture(image);
        try {
            texture.start();
            body.run();
        } finally {
            texture.stop();
            texture.recycle();
        }
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(1);
        assertTrue("Timed out waiting for the animation worker", condition.getAsBoolean());
    }

    private static class FrameImage extends ImageWrapper {
        final AtomicInteger renders = new AtomicInteger();
        private final boolean running;
        // Offset of the next frame from now; negative when the drawable schedules none.
        private final long nextFrameOffset;

        FrameImage(boolean running, long nextFrameOffset) {
            super(Image.create(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)));
            this.running = running;
            this.nextFrameOffset = nextFrameOffset;
        }

        @Override public Boolean getAnimated() { return true; }
        @Override public boolean isControllableAnimation() { return false; }
        @Override public boolean isAnimationRunning() { return running; }

        @Override public long renderAnimationFrame() {
            renders.incrementAndGet();
            return nextFrameOffset < 0 ? 0L : SystemClock.uptimeMillis() + nextFrameOffset;
        }
    }
}
