package com.hippo.ehviewer.ui;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.AppCompatEditText;
import com.google.android.material.chip.ChipGroup;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.download.DownloadManager;
import com.hippo.ehviewer.download.GalleryDownloadRangeStore;
import com.hippo.ehviewer.download.GalleryPageRange;
import com.hippo.ehviewer.spider.SpiderQueen;
import java.util.function.Consumer;

/** Adds pages to a gallery's download. Removing pages is a separate, confirmed action. */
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

    /** Opens with the given pages already entered. The callback runs once they were submitted. */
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

    private void show(String initialPages) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context).setTitle(R.string.range_download);
        Context themed = builder.getContext();
        int padding = Math.round(24 * themed.getResources().getDisplayMetrics().density);
        LinearLayout content = new LinearLayout(themed);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padding, padding / 2, padding, 0);
        TextView summary = new TextView(themed);
        summary.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Small);
        summary.setText(current == null ? themed.getString(R.string.range_download_summary, total)
                : current.isFull() ? themed.getString(R.string.range_download_summary_full, total)
                : themed.getString(R.string.range_download_summary_range, total, current.toString()));
        content.addView(summary, new LinearLayout.LayoutParams(-1, -2));
        input = new AppCompatEditText(themed);
        input.setHint(R.string.range_download_input_hint);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        content.addView(input, new LinearLayout.LayoutParams(-1, -2));
        ChipGroup options = new ChipGroup(themed);
        options.setChipSpacingHorizontal(padding / 3);
        addOptions(options);
        content.addView(options, new LinearLayout.LayoutParams(-1, -2));
        preview = new TextView(themed);
        preview.setTextAppearance(androidx.appcompat.R.style.TextAppearance_AppCompat_Small);
        preview.setPadding(0, padding / 2, 0, padding / 2);
        content.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) { update(); }
        });
        builder.setView(content).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.download, null);
        if (current != null) builder.setNeutralButton(R.string.range_download_keep, null);
        dialog = builder.create();
        input.setText(initialPages);
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> download());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> confirmKeep());
            update();
        });
        dialog.show();
    }

    private void addOptions(ViewGroup options) {
        GalleryPageRange remaining = current != null ? current.complement() : GalleryPageRange.all(total);
        if (remaining != null) addOption(options, current == null ? context.getString(R.string.range_download_option_all)
                : context.getString(R.string.range_download_option_remaining, remaining.size()), remaining.toString());
        int reading = readingPage();
        if (reading > 0 && reading < total) addOption(options,
                context.getString(R.string.range_download_option_from, reading + 1), (reading + 1) + "-" + total);
        // A starting point for keeping only a part of them.
        if (current != null && !current.isFull()) addOption(options,
                context.getString(R.string.range_download_option_selected), current.toString());
    }

    private void addOption(ViewGroup options, String label, String value) {
        TextView option = (TextView) LayoutInflater.from(options.getContext())
                .inflate(R.layout.item_range_download_option, options, false);
        option.setText(label);
        option.setOnClickListener(view -> {
            input.setText(value);
            input.setSelection(input.length());
        });
        options.addView(option);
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
        int added = pages != null ? pages.countMissingFrom(current) : 0;
        if (pages == null) {
            preview.setText(text.trim().isEmpty() ? null
                    : context.getString(R.string.range_download_invalid, total));
        } else if (added == 0) {
            preview.setText(R.string.range_download_nothing_new);
        } else {
            GalleryPageRange result = pages.union(current);
            preview.setText(result.isFull() ? context.getString(R.string.range_download_add_full, added)
                    : context.getString(R.string.range_download_add_preview, added, result.size()));
        }
        Button download = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (download == null) return;
        download.setEnabled(added > 0);
        download.setText(added > 0 ? context.getString(R.string.range_download_action, added)
                : context.getString(R.string.download));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(pages != null && removedPages() > 0);
    }

    private int removedPages() { return current != null ? current.countMissingFrom(pages) : 0; }

    private void download() {
        GalleryPageRange added = pages;
        if (added == null) return;
        withLabel(label -> manager.addPages(gallery, added, label, this::showError));
        finish();
    }

    private void confirmKeep() {
        GalleryPageRange kept = pages;
        if (kept == null) return;
        int removed = removedPages(), added = kept.countMissingFrom(current);
        String message = context.getString(R.string.range_download_keep_message, kept.toString(), removed);
        if (added > 0) message += "\n\n" + context.getString(R.string.range_download_keep_new, added);
        new AlertDialog.Builder(context).setTitle(R.string.range_download_keep).setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(context.getString(R.string.range_download_keep_action, removed), (confirmation, which) -> {
                    withLabel(label -> manager.changePageRange(gallery, kept, label, this::showError, null));
                    finish();
                }).show();
    }

    private void finish() {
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
