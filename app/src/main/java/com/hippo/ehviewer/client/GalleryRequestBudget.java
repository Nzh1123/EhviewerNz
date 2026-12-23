package com.hippo.ehviewer.client;

import com.hippo.ehviewer.client.exception.CancelledException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** List HTML and gdata share eight task slots, including initial subscription loads. */
public final class GalleryRequestBudget {
    public static final int MAX_CONCURRENT = 8;
    /** Background checks always leave slots free, so opening a list never waits for one of theirs. */
    public static final int MAX_BACKGROUND = 6;
    static final GalleryRequestBudget SHARED = new GalleryRequestBudget(MAX_CONCURRENT, MAX_BACKGROUND);
    private final Semaphore slots;
    private final Semaphore backgroundSlots;

    GalleryRequestBudget(int limit) { this(limit, limit); }

    GalleryRequestBudget(int limit, int backgroundLimit) {
        slots = new Semaphore(limit, true);
        backgroundSlots = new Semaphore(backgroundLimit, true);
    }

    static boolean appliesTo(int method) {
        return method == EhClient.METHOD_GET_GALLERY_LIST
                || method == EhClient.METHOD_GET_GALLERY_LIST_HTML
                || method == EhClient.METHOD_PREPARE_GALLERY_LIST
                || method == EhClient.METHOD_PREPARE_SUBSCRIPTION_LIST
                || method == EhClient.METHOD_GET_DISPLAY_METADATA;
    }

    void acquire(BooleanSupplier cancelled) throws CancelledException { acquire(cancelled, false); }

    void acquire(BooleanSupplier cancelled, boolean background) throws CancelledException {
        if (!background) {
            acquire(slots, cancelled);
            return;
        }
        acquire(backgroundSlots, cancelled);
        try {
            acquire(slots, cancelled);
        } catch (CancelledException error) {
            backgroundSlots.release();
            throw error;
        }
    }

    private static void acquire(Semaphore slots, BooleanSupplier cancelled) throws CancelledException {
        try {
            while (!cancelled.getAsBoolean()) {
                if (slots.tryAcquire(100, TimeUnit.MILLISECONDS)) {
                    if (!cancelled.getAsBoolean()) return;
                    slots.release();
                    break;
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
        throw new CancelledException();
    }

    void release() { release(false); }

    void release(boolean background) {
        slots.release();
        if (background) backgroundSlots.release();
    }
}
