package com.hippo.ehviewer.ui;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Toast;
import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.snackbar.Snackbar;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.dao.DownloadInfo;
import com.hippo.ehviewer.download.DownloadManager;
import com.hippo.ehviewer.download.DownloadService;
import com.hippo.ehviewer.download.GalleryDownloadRangeStore;
import com.hippo.ehviewer.gallery.RangeGalleryProvider;
import java.util.LinkedList;
import java.util.List;

/** Offers a way on when a reader of a downloaded range meets a missing page or the end of the range. */
@MainThread
final class RangeReaderAssistant implements DownloadManager.DownloadInfoListener {
    /** An edited range is briefly idle before its download starts again. */
    private static final long IDLE_DELAY = 500L;

    private final GalleryActivity activity;
    private final RangeGalleryProvider provider;
    private final GalleryInfo gallery;
    private final DownloadManager manager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable markIdle;
    @Nullable private Snackbar endPrompt;
    private boolean endPrompted;

    RangeReaderAssistant(GalleryActivity activity, RangeGalleryProvider provider, GalleryInfo gallery,
                         DownloadManager manager) {
        this.activity = activity;
        this.provider = provider;
        this.gallery = gallery;
        this.manager = manager;
        markIdle = () -> provider.setDownloading(isDownloading());
        provider.setDownloading(isDownloading());
        manager.addDownloadInfoListener(this);
    }

    void close() {
        manager.removeDownloadInfoListener(this);
        handler.removeCallbacksAndMessages(null);
        if (endPrompt != null) endPrompt.dismiss();
        endPrompt = null;
    }

    private boolean isDownloading() {
        return GalleryDownloadRangeStore.isEditing(gallery.gid) || manager.isDownloadActive(gallery.gid);
    }

    private void refresh() {
        handler.removeCallbacks(markIdle);
        if (isDownloading()) provider.setDownloading(true);
        else handler.postDelayed(markIdle, IDLE_DELAY);
    }

    /** Returns false if the page has a local image, so its error has another cause. */
    boolean onTapError(int page) {
        if (!provider.isMissing(page)) return false;
        int source = provider.getSourcePage(page);
        choose(activity.getString(R.string.range_page_missing_title, source + 1),
                activity.getString(R.string.range_resume_download), this::resumeDownload, source);
        return true;
    }

    void onPageChanged(int page) {
        if (page >= provider.size() - 1) return;
        endPrompted = false;
        if (endPrompt != null) endPrompt.dismiss();
        endPrompt = null;
    }

    /** The reader tried to move past the last selected page. */
    void onReachEnd() {
        int next = provider.getSourcePage(provider.size() - 1) + 1, total = provider.getSourcePageCount();
        View root = activity.findViewById(R.id.main);
        if (endPrompted || provider.size() <= 0 || next >= total || root == null) return;
        endPrompted = true;
        endPrompt = Snackbar.make(root, activity.getString(R.string.range_end_prompt, next), Snackbar.LENGTH_LONG)
                .setAction(R.string.range_end_action, view -> choose(
                        activity.getString(R.string.range_end_prompt, next),
                        activity.getString(R.string.range_download_following),
                        () -> RangeDownloadDialog.show(activity, gallery, manager, (next + 1) + "-" + total, null), next));
        endPrompt.show();
    }

    private void choose(String title, String downloadLabel, Runnable download, int sourcePage) {
        new AlertDialog.Builder(activity).setTitle(title).setItems(new CharSequence[]{downloadLabel,
                activity.getString(R.string.range_read_online_from, sourcePage + 1)}, (dialog, which) -> {
            if (which == 0) download.run();
            else activity.readFullGallery(sourcePage);
        }).show();
    }

    private void resumeDownload() {
        DownloadInfo info = manager.getDownloadInfo(gallery.gid);
        GalleryDownloadRangeStore.Entry entry = GalleryDownloadRangeStore.peek(gallery.gid);
        if (info != null) {
            // Also fetches images which were deleted outside the app after the download finished.
            activity.startService(new Intent(activity, DownloadService.class)
                    .setAction(DownloadService.ACTION_START)
                    .putExtra(DownloadService.KEY_GALLERY_INFO, info)
                    .putExtra(DownloadService.KEY_LABEL, info.label));
        } else if (entry != null) {
            CommonOperations.selectDownloadLabel(activity, manager, false,
                    label -> manager.changePageRange(gallery, entry.range(), label,
                            error -> Toast.makeText(activity, error, Toast.LENGTH_LONG).show(), null));
        }
    }

    @Override public void onAdd(@NonNull DownloadInfo info, @NonNull List<DownloadInfo> list, int position) { refresh(); }
    @Override public void onReplace(@NonNull DownloadInfo newInfo, @NonNull DownloadInfo oldInfo) { }
    @Override public void onUpdate(@NonNull DownloadInfo info, @NonNull List<DownloadInfo> list,
                                   LinkedList<DownloadInfo> waiting) { if (info.gid == gallery.gid) refresh(); }
    @Override public void onUpdateAll() { refresh(); }
    @Override public void onReload() { refresh(); }
    @Override public void onChange() { }
    @Override public void onRenameLabel(String from, String to) { }
    @Override public void onRemove(@NonNull DownloadInfo info, @NonNull List<DownloadInfo> list, int position) { refresh(); }
    @Override public void onUpdateLabels() { }
}
