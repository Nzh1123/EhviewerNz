package com.hippo.ehviewer.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;
import com.hippo.android.resource.AttrResources;
import com.hippo.ehviewer.EhApplication;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.download.DownloadManager;
import com.hippo.ehviewer.download.GalleryDownloadRangeStore;
import com.hippo.ehviewer.download.GalleryPageRange;
import com.hippo.ehviewer.spider.SpiderQueen;
import com.hippo.ehviewer.widget.PageRangeBar;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Edits which pages of a gallery are downloaded. The entered pages are the whole download. */
public final class RangeDownloadDialog {
    private final Context context;
    private final GalleryInfo gallery;
    private final DownloadManager manager;
    private final int total;
    /** Pages which are already part of the download, or null when there are none. */
    @Nullable private final GalleryPageRange current;
    @Nullable private final Runnable onSubmitted;
    private AlertDialog dialog;
    private PageRangeBar bar;
    /** Continues from the reading page, above which it is placed. */
    private MaterialButton from;
    private EditText input;
    private View reset;
    /** The entered pages and the ones to be deleted, one bubble per part which is changed alike. */
    private ChipGroup bubbles;
    private View stats;
    private TextView added, removed, invalid, totals;
    /** Pages of the present input, or null while it is empty or invalid. */
    @Nullable private GalleryPageRange pages;

    private RangeDownloadDialog(Context context, GalleryInfo gallery, DownloadManager manager,
                                int total, @Nullable GalleryPageRange current, @Nullable Runnable onSubmitted) {
        this.context = context;
        this.gallery = gallery;
        this.manager = manager;
        this.total = total;
        this.current = current;
        this.onSubmitted = onSubmitted;
    }

    public static void show(Context context, GalleryInfo gallery, DownloadManager manager) {
        show(context, gallery, manager, "", null);
    }

    /** Enters the given pages besides the downloaded ones. The callback runs once they were submitted. */
    public static void show(Context context, GalleryInfo gallery, DownloadManager manager, String pages,
                            @Nullable Runnable onSubmitted) {
        GalleryDownloadRangeStore.get(context);
        GalleryDownloadRangeStore.Entry existing = GalleryDownloadRangeStore.peek(gallery.gid);
        int total = gallery.pages > 0 ? gallery.pages : existing != null ? existing.range().totalPages
                : SpiderQueen.peekPageCount(gallery.gid);
        if (total <= 0) {
            Toast.makeText(context, R.string.range_download_missing_pages, Toast.LENGTH_SHORT).show();
            return;
        }
        GalleryPageRange current = existing != null ? existing.range()
                : manager.containDownloadInfo(gallery.gid) ? GalleryPageRange.all(total) : null;
        new RangeDownloadDialog(context, gallery, manager, total, current, onSubmitted).show(pages);
    }

    private void show(String addedPages) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        Context themed = builder.getContext();
        View title = LayoutInflater.from(themed).inflate(R.layout.dialog_range_download_title, null);
        reset = title.findViewById(R.id.range_download_reset);
        TooltipCompat.setTooltipText(reset, reset.getContentDescription());
        reset.setOnClickListener(view -> enter(current));
        ViewGroup content = (ViewGroup) LayoutInflater.from(themed).inflate(R.layout.dialog_range_download, null);
        input = content.findViewById(R.id.range_download_input);
        stats = content.findViewById(R.id.range_download_stats);
        added = content.findViewById(R.id.range_download_added);
        removed = content.findViewById(R.id.range_download_removed);
        invalid = content.findViewById(R.id.range_download_invalid);
        invalid.setText(GalleryPageRange.label(0, total - 1));
        totals = content.findViewById(R.id.range_download_total);
        // One step below the input.
        float figureSize = input.getTextSize() - TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1,
                themed.getResources().getDisplayMetrics());
        for (TextView figure : new TextView[]{added, removed, invalid, totals})
            figure.setTextSize(TypedValue.COMPLEX_UNIT_PX, figureSize);
        int spacing = Math.round(4 * themed.getResources().getDisplayMetrics().density);
        bubbles = new ChipGroup(themed);
        bubbles.setChipSpacing(spacing * 3 / 2);
        bubbles.setPadding(0, spacing, 0, spacing);
        // Many scattered pages must not push the buttons off the screen.
        int maxHeight = spacing * 30;
        NestedScrollView bubbleScroll = new NestedScrollView(themed) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
            }
        };
        bubbleScroll.addView(bubbles, new ViewGroup.LayoutParams(-1, -2));
        content.addView(bubbleScroll, content.indexOfChild(input) + 1, new LinearLayout.LayoutParams(-1, -2));
        bar = content.findViewById(R.id.range_download_bar);
        from = content.findViewById(R.id.range_download_from);
        Integer fullPage = SpiderQueen.peekStartPage(gallery.gid);
        showReadingPage(fullPage != null ? fullPage : 0);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) { update(); }
        });
        dialog = builder.setCustomTitle(title).setView(content).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        GalleryPageRange further = GalleryPageRange.parseValidParts(addedPages, total);
        enter(further != null ? further.union(current) : current);
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> submit());
            update();
        });
        dialog.show();
        if (fullPage == null) loadFullReadingPage();
    }

    /** The full gallery's progress is on the disk until something has looked it up. */
    private void loadFullReadingPage() {
        Context application = context.getApplicationContext();
        Handler handler = new Handler(Looper.getMainLooper());
        EhApplication.getExecutorService(application).execute(() -> {
            int page = SpiderQueen.findStartPage(application, gallery.gid);
            handler.post(() -> {
                if (dialog.isShowing()) showReadingPage(page);
            });
        });
    }

    /**
     * The range and the full gallery keep separate progress, both as zero-based pages of the full
     * gallery. The one which got further counts.
     */
    private void showReadingPage(int fullPage) {
        GalleryDownloadRangeStore.Entry entry = GalleryDownloadRangeStore.peek(gallery.gid);
        int reading = Math.max(fullPage, entry != null ? entry.readingPage() : 0);
        boolean started = reading > 0 && reading < total;
        bar.setGallery(total, started ? reading + 1 : 0);
        if (!started) return;
        if (current == null || !current.isFull()) {
            // The button shows the pages, the description says it in words.
            String description = context.getString(R.string.range_download_option_from, reading + 1);
            from.setText(GalleryPageRange.label(reading, total - 1));
            from.setContentDescription(description);
            TooltipCompat.setTooltipText(from, description);
            from.setOnClickListener(view -> enter(
                    GalleryPageRange.parse((reading + 1) + "-", total).union(enteredPages())));
        } else {
            // Nothing is left to download, so this only marks the page.
            from.setText(GalleryPageRange.label(reading, reading));
            from.setStrokeWidth(0);
            from.setClickable(false);
            from.setFocusable(false);
        }
        from.setVisibility(View.VISIBLE);
    }

    private void enter(@Nullable GalleryPageRange range) {
        input.setText(range != null ? range.toString() : "");
        input.setSelection(input.length());
    }

    /** Parts which are still being typed do not take the finished ones away. */
    @Nullable private GalleryPageRange enteredPages() {
        return GalleryPageRange.parseValidParts(input.getText().toString(), total);
    }

    private void update() {
        String text = input.getText().toString();
        try {
            pages = GalleryPageRange.parse(text, total);
        } catch (IllegalArgumentException e) {
            pages = null;
        }
        boolean malformed = pages == null && !text.trim().isEmpty();
        List<GalleryPageRange.Part> parts = new ArrayList<>(GalleryPageRange.changes(current, enteredPages()));
        // Pages are not on their way out just because the input is unfinished.
        if (pages == null) parts.removeIf(part -> part.change() == GalleryPageRange.Change.REMOVED);
        bar.setParts(parts);
        showBubbles(parts);
        input.setActivated(malformed);
        reset.setEnabled(!text.equals(current != null ? current.toString() : ""));
        reset.setAlpha(reset.isEnabled() ? 1f : 0.38f);
        int addedCount = pages != null ? pages.countMissingFrom(current) : 0, removedCount = removedPages();
        showStats(malformed, addedCount, removedCount);
        Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        // The range of a removed download record can be downloaded again as it is.
        if (submit != null) submit.setEnabled(pages != null
                && (addedCount > 0 || removedCount > 0 || !manager.containDownloadInfo(gallery.gid)));
    }

    private void showStats(boolean malformed, int addedCount, int removedCount) {
        int size = pages != null ? pages.size() : 0;
        added.setText("+" + addedCount);
        added.setVisibility(addedCount > 0 ? View.VISIBLE : View.GONE);
        removed.setText("\u2212" + removedCount);
        removed.setVisibility(removedCount > 0 ? View.VISIBLE : View.GONE);
        invalid.setVisibility(malformed ? View.VISIBLE : View.GONE);
        totals.setText(size + " / " + total);
        totals.setVisibility(malformed ? View.GONE : View.VISIBLE);
        String description = context.getString(R.string.range_download_summary, total);
        if (malformed) description = context.getString(R.string.range_download_invalid, total);
        else if (pages != null) description = (removedCount > 0 && addedCount > 0
                ? context.getString(R.string.range_download_change_both, removedCount, addedCount, size)
                : removedCount > 0 ? context.getString(R.string.range_download_change_remove, removedCount, size)
                : addedCount > 0 ? context.getString(R.string.range_download_change_add, addedCount, size)
                : context.getString(R.string.range_download_change_none, size)) + " " + description;
        stats.setContentDescription(description);
    }

    private void showBubbles(List<GalleryPageRange.Part> parts) {
        int count = parts.size();
        if (bubbles.getChildCount() > count) bubbles.removeViews(count, bubbles.getChildCount() - count);
        for (int i = 0; i < count; i++) {
            if (i == bubbles.getChildCount()) LayoutInflater.from(bubbles.getContext())
                    .inflate(R.layout.item_range_download_bubble, bubbles);
            showBubble((TextView) bubbles.getChildAt(i), parts.get(i));
        }
        ((ViewGroup) bubbles.getParent()).setVisibility(count > 0 ? View.VISIBLE : View.GONE);
    }

    private static void showBubble(TextView bubble, GalleryPageRange.Part part) {
        boolean kept = part.change() == GalleryPageRange.Change.KEPT;
        boolean gone = part.change() == GalleryPageRange.Change.REMOVED;
        Context context = bubble.getContext();
        int textColor = AttrResources.getAttrColor(context, android.R.attr.textColorPrimary);
        int color = kept ? textColor : AttrResources.getAttrColor(context, gone
                ? androidx.appcompat.R.attr.colorError : androidx.appcompat.R.attr.colorPrimary);
        bubble.setText(part.toString());
        bubble.setContentDescription(context.getString(kept ? R.string.range_download_kept
                : gone ? R.string.range_download_removed : R.string.range_download_added, part));
        bubble.setTextColor(gone ? color : textColor);
        bubble.setCompoundDrawablesRelativeWithIntrinsicBounds(kept ? R.drawable.v_check_x16
                : gone ? R.drawable.v_minus_x16 : R.drawable.v_plus_x16, 0, 0, 0);
        bubble.setCompoundDrawableTintList(ColorStateList.valueOf(color));
        bubble.setBackgroundTintList(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, kept ? 0x1f : 0x33)));
        int flags = bubble.getPaintFlags();
        bubble.setPaintFlags(gone ? flags | Paint.STRIKE_THRU_TEXT_FLAG : flags & ~Paint.STRIKE_THRU_TEXT_FLAG);
    }

    private int removedPages() { return current != null && pages != null ? current.countMissingFrom(pages) : 0; }

    /** Deleted images may be expensive to get back, so they take a confirmation. */
    private void submit() {
        GalleryPageRange range = pages;
        if (range == null) return;
        int removed = removedPages();
        if (removed == 0) {
            apply(range);
            return;
        }
        new AlertDialog.Builder(context).setMessage(context.getString(R.string.range_download_remove_message, removed))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.range_download_remove_action, (confirmation, which) -> apply(range))
                .show();
    }

    private void apply(GalleryPageRange range) {
        withLabel(label -> manager.changePageRange(gallery, range, label, this::showError, null));
        dialog.dismiss();
        if (onSubmitted != null) onSubmitted.run();
    }

    /** Existing downloads keep their label, so only a new one asks for it. */
    private void withLabel(Consumer<String> action) {
        if (manager.containDownloadInfo(gallery.gid)) action.accept(null);
        else CommonOperations.selectDownloadLabel(context, manager, false, action);
    }

    private void showError(String error) { Toast.makeText(context, error, Toast.LENGTH_LONG).show(); }
}
