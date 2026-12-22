package com.hippo.ehviewer.ui;

import android.content.Context;
import android.graphics.Paint;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.widget.NestedScrollView;
import com.google.android.material.chip.ChipGroup;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.download.DownloadManager;
import com.hippo.ehviewer.download.GalleryDownloadRangeStore;
import com.hippo.ehviewer.download.GalleryPageRange;
import com.hippo.ehviewer.spider.SpiderQueen;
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
    private AppCompatEditText input;
    private View reset;
    /** The entered pages, one bubble per contiguous part, with downloaded and new ones apart. */
    private ChipGroup bubbles;
    private TextView preview;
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
        int padding = Math.round(24 * themed.getResources().getDisplayMetrics().density);
        LinearLayout content = new LinearLayout(themed);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padding, 0, padding, 0);
        TextView summary = new TextView(themed);
        summary.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Small);
        summary.setText(themed.getString(R.string.range_download_summary, total));
        content.addView(summary, new LinearLayout.LayoutParams(-1, -2));
        input = new AppCompatEditText(themed);
        input.setHint(R.string.range_download_input_hint);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        bubbles = new ChipGroup(themed);
        bubbles.setChipSpacing(padding / 4);
        bubbles.setPadding(0, padding / 6, 0, padding / 6);
        // Many scattered pages must not push the buttons off the screen.
        int maxHeight = padding * 5;
        NestedScrollView bubbleScroll = new NestedScrollView(themed) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
            }
        };
        bubbleScroll.addView(bubbles, new ViewGroup.LayoutParams(-1, -2));
        content.addView(bubbleScroll, new LinearLayout.LayoutParams(-1, -2));
        ChipGroup options = new ChipGroup(themed);
        options.setChipSpacingHorizontal(padding / 3);
        addOptions(options);
        if (options.getChildCount() > 0) content.addView(options, new LinearLayout.LayoutParams(-1, -2));
        preview = new TextView(themed);
        preview.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Small);
        preview.setPadding(0, padding / 2, 0, padding / 2);
        content.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) { update(); }
        });
        dialog = builder.setCustomTitle(title).setView(content).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        GalleryPageRange added = GalleryPageRange.parseValidParts(addedPages, total);
        enter(added != null ? added.union(current) : current);
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> submit());
            update();
        });
        dialog.show();
    }

    private void addOptions(ViewGroup options) {
        if (current == null) addOption(options, context.getString(R.string.range_download_option_all),
                () -> enter(GalleryPageRange.all(total)));
        int reading = readingPage();
        if (reading > 0 && reading < total && (current == null || !current.isFull())) addOption(options,
                context.getString(R.string.range_download_option_from, reading + 1),
                () -> enter(GalleryPageRange.parse((reading + 1) + "-", total).union(enteredPages())));
    }

    private void addOption(ViewGroup options, String label, Runnable action) {
        TextView option = (TextView) LayoutInflater.from(options.getContext())
                .inflate(R.layout.item_range_download_option, options, false);
        option.setText(label);
        option.setOnClickListener(view -> action.run());
        options.addView(option);
    }

    private void enter(@Nullable GalleryPageRange range) {
        input.setText(range != null ? range.toString() : "");
        input.setSelection(input.length());
    }

    /** Parts which are still being typed do not take the finished ones away. */
    @Nullable private GalleryPageRange enteredPages() {
        return GalleryPageRange.parseValidParts(input.getText().toString(), total);
    }

    private int readingPage() {
        GalleryDownloadRangeStore.Entry entry = GalleryDownloadRangeStore.peek(gallery.gid);
        if (entry != null && entry.readingPage() > 0) return entry.readingPage();
        Integer page = SpiderQueen.peekStartPage(gallery.gid);
        return page != null ? page : 0;
    }

    private void update() {
        String text = input.getText().toString();
        try {
            pages = GalleryPageRange.parse(text, total);
        } catch (IllegalArgumentException e) {
            pages = null;
        }
        showBubbles(enteredPages());
        reset.setEnabled(!text.equals(current != null ? current.toString() : ""));
        reset.setAlpha(reset.isEnabled() ? 1f : 0.38f);
        int added = pages != null ? pages.countMissingFrom(current) : 0, removed = removedPages();
        if (pages == null) {
            preview.setText(text.trim().isEmpty() ? null
                    : context.getString(R.string.range_download_invalid, total));
        } else if (removed > 0) {
            preview.setText(added > 0
                    ? context.getString(R.string.range_download_change_both, removed, added, pages.size())
                    : context.getString(R.string.range_download_change_remove, removed, pages.size()));
        } else {
            preview.setText(added > 0 ? context.getString(R.string.range_download_change_add, added, pages.size())
                    : context.getString(R.string.range_download_change_none, pages.size()));
        }
        Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        // The range of a removed download record can be downloaded again as it is.
        if (submit != null) submit.setEnabled(pages != null
                && (added > 0 || removed > 0 || !manager.containDownloadInfo(gallery.gid)));
    }

    /** Pages which are already part of the download keep their own, underlined bubbles. */
    private void showBubbles(@Nullable GalleryPageRange range) {
        List<GalleryPageRange.Part> parts = range != null ? range.partsAgainst(current) : List.of();
        int count = parts.size();
        if (bubbles.getChildCount() > count) bubbles.removeViews(count, bubbles.getChildCount() - count);
        for (int i = 0; i < count; i++) {
            if (i == bubbles.getChildCount()) LayoutInflater.from(bubbles.getContext())
                    .inflate(R.layout.item_range_download_bubble, bubbles);
            TextView bubble = (TextView) bubbles.getChildAt(i);
            bubble.setText(parts.get(i).toString());
            int flags = bubble.getPaintFlags();
            bubble.setPaintFlags(parts.get(i).shared() ? flags | Paint.UNDERLINE_TEXT_FLAG
                    : flags & ~Paint.UNDERLINE_TEXT_FLAG);
        }
        ((ViewGroup) bubbles.getParent()).setVisibility(count > 0 ? View.VISIBLE : View.GONE);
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
