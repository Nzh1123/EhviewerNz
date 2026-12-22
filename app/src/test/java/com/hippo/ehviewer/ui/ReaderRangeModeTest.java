package com.hippo.ehviewer.ui;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.hippo.ehviewer.EhApplication;
import com.hippo.ehviewer.R;
import com.hippo.ehviewer.Settings;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.dao.DownloadInfo;
import com.hippo.ehviewer.download.DownloadManager;
import com.hippo.ehviewer.download.GalleryDownloadRangeStore;
import com.hippo.ehviewer.download.GalleryPageRange;
import com.hippo.ehviewer.gallery.DirGalleryProvider;
import com.hippo.ehviewer.gallery.GalleryProvider2;
import com.hippo.ehviewer.gallery.RangeGalleryProvider;
import com.hippo.ehviewer.spider.SpiderDen;
import com.hippo.unifile.UniFile;
import com.hippo.lib.glgallery.GalleryPageView;
import com.hippo.lib.glgallery.GalleryView;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.rules.TemporaryFolder;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application.class, sdk = 28, qualifiers = "zh-rCN", shadows = {
        ReaderRangeModeTest.App.class, ReaderRangeModeTest.Directory.class, ReaderRangeModeTest.Downloads.class})
public class ReaderRangeModeTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private static UniFile directory;
    private static final ArrayDeque<Runnable> work = new ArrayDeque<>();
    private static DownloadInfo info;
    private static GalleryPageRange submitted;
    private static boolean changed;
    private static boolean downloaded;
    private Context context;
    private GalleryDownloadRangeStore store;
    private static final ExecutorService executor = new AbstractExecutorService() {
        @Override public void execute(Runnable command) { work.add(command); }
        @Override public void shutdown() { }
        @Override public List<Runnable> shutdownNow() { return List.of(); }
        @Override public boolean isShutdown() { return false; }
        @Override public boolean isTerminated() { return false; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    };
    @Before public void setup() throws Exception {
        context = RuntimeEnvironment.getApplication();
        ReflectionHelpers.setStaticField(Settings.class, "sSettingsPre", context.getSharedPreferences("range-ui", 0));
        context.getSharedPreferences("download_page_ranges", 0).edit().clear().commit();
        ReflectionHelpers.setStaticField(GalleryDownloadRangeStore.class, "instance", null);
        store = GalleryDownloadRangeStore.get(context);
        directory = UniFile.fromFile(folder.newFolder());
        info = new DownloadInfo(9001); info.token = "token"; info.title = "Test"; info.pages = 30;
        info.state = DownloadInfo.STATE_FINISH;
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+j8XcAAAAASUVORK5CYII=");
        for (int page : new int[]{9, 19, 29}) try (java.io.OutputStream output =
                directory.createFile(SpiderDen.generateImageFilename(page, ".png")).openOutputStream()) { output.write(png); }
        store.apply(info, GalleryPageRange.parse("10,20,30", 30));
        work.clear(); changed = false; submitted = null; downloaded = true;
    }
    @After public void cleanup() {
        ReflectionHelpers.<android.util.LruCache<?, ?>>getStaticField(
                com.hippo.ehviewer.spider.SpiderQueen.class, "sStartPages").evictAll();
        if (ShadowDialog.getLatestDialog() != null) ShadowDialog.getLatestDialog().dismiss();
        work.clear(); Shadows.shadowOf(Looper.getMainLooper()).idle();
        ReflectionHelpers.setStaticField(GalleryDownloadRangeStore.class, "instance", null);
    }
    private TestReader reader(boolean explicitFull) {
        Intent intent = new Intent(context, TestReader.class).setAction(GalleryActivity.ACTION_EH)
                .putExtra(GalleryActivity.KEY_GALLERY_INFO, info);
        if (explicitFull) intent.putExtra(GalleryActivity.KEY_RANGE_READER_MODE, false);
        TestReader reader = Robolectric.buildActivity(TestReader.class, intent).get();
        reader.setTheme(R.style.AppTheme_Gallery);
        ReflectionHelpers.callInstanceMethod(reader, "onInit");
        GalleryProvider2 provider = ReflectionHelpers.getField(reader, "mGalleryProvider");
        if (provider instanceof RangeGalleryProvider range) {
            assertTrue(range.hasSelectedPages()); ReflectionHelpers.setField(provider, "mSize", 3);
        } else ReflectionHelpers.setField(reader, "mGalleryProvider", new DirGalleryProvider(directory) {
            @Override public int size() { return 30; }
        });
        return reader;
    }
    private AlertDialog menu(TestReader reader, int page) {
        ReflectionHelpers.callInstanceMethod(reader, "showPageDialog", ReflectionHelpers.ClassParameter.from(int.class, page));
        return (AlertDialog) ShadowDialog.getLatestDialog();
    }
    @Test public void defaultsToRangeButAnExplicitFullReaderStaysFull() {
        TestReader range = reader(false), full = reader(true);
        assertTrue(ReflectionHelpers.getField(range, "mRangeReaderMode"));
        assertFalse(ReflectionHelpers.getField(full, "mRangeReaderMode"));
        assertEquals("阅读完整画廊", menu(range, 1).getListView().getAdapter().getItem(6));
        assertEquals("仅阅读已下载区间", menu(full, 18).getListView().getAdapter().getItem(6));
    }
    @Test public void incrementalSizeNotificationDoesNotScheduleAReaderJump() throws Exception {
        TestReader reader = reader(false);
        GalleryView view = new GalleryView.Builder(context, new GalleryView.Adapter() {
            @Override public void onBind(GalleryPageView page, int index) { }
            @Override public void onUnbind(GalleryPageView page, int index) { }
            @Override public String getError() { return null; }
            @Override public int size() { return 3; }
        }).build();
        ReflectionHelpers.setField(reader, "mGalleryView", view);
        ReflectionHelpers.setField(reader, "mCurrentIndex", 1);
        ReflectionHelpers.setField(reader, "mPendingUpdateStart", false);
        Class<?> type = Class.forName(GalleryActivity.class.getName() + "$NotifyTask");
        Runnable task = (Runnable) ReflectionHelpers.callConstructor(type,
                ReflectionHelpers.ClassParameter.from(GalleryActivity.class, reader));
        ReflectionHelpers.callInstanceMethod(task, "setData",
                ReflectionHelpers.ClassParameter.from(int.class, ReflectionHelpers.<Integer>getStaticField(type, "KEY_SIZE_RETAINED")),
                ReflectionHelpers.ClassParameter.from(int.class, 3));
        task.run();
        assertEquals(1, (int) ReflectionHelpers.getField(reader, "mCurrentIndex"));
        assertTrue(ReflectionHelpers.<List<?>>getField(view, "mMethodList").isEmpty());
        assertEquals(3, (int) ReflectionHelpers.getField(reader, "mSize"));
    }
    @Test public void incrementalReaderUpdateKeepsSourceAnchorAndAllowsFurtherNavigation() throws Exception {
        SpiderDen.findImageFile(directory, 9).delete();
        RangeGalleryProvider provider = new RangeGalleryProvider(context, info, 19);
        assertTrue(provider.hasSelectedPages());
        provider.putStartPage(1);
        try (java.io.InputStream input = SpiderDen.findImageFile(directory, 19).openInputStream();
                java.io.OutputStream output = directory.createFile(SpiderDen.generateImageFilename(9, ".png")).openOutputStream()) {
            com.hippo.lib.yorozuya.IOUtils.copy(input, output);
        }
        assertTrue(provider.hasSelectedPages());
        assertEquals(1, provider.getStartPage());
        provider.onPageListUpdated(1);
        assertEquals(19, provider.getAnchorSourcePage());
        provider.putStartPage(2);
        assertEquals(29, provider.getAnchorSourcePage());
        assertEquals(29, GalleryDownloadRangeStore.peek(info.gid).readingPage());
        com.hippo.ehviewer.spider.SpiderInfo full = new com.hippo.ehviewer.spider.SpiderInfo();
        full.pages = 30; full.startPage = 0;
        assertEquals(new com.hippo.ehviewer.download.DownloadReadingProgress(3, 3),
                com.hippo.ehviewer.download.DownloadReadingProgress.resolve(info.gid, full));
        assertFalse(work.isEmpty()); // List progress is fresh even before the disk worker executes.
    }

    @Test public void fullToRangeCanOpenBeforeAnySelectedPageHasFinishedDownloading() {
        for (int page : new int[]{9, 19, 29}) SpiderDen.findImageFile(directory, page).delete();
        TestReader reader = reader(true);
        menu(reader, 18).getListView().performItemClick(null, 6, 6);
        while (!work.isEmpty()) work.remove().run();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(reader.switched);
        assertTrue(reader.switched.getBooleanExtra(GalleryActivity.KEY_RANGE_READER_MODE, false));
    }
    @Test public void rangeToFullUsesSourcePageAndRetainsTheSameDownloadRecord() {
        TestReader reader = reader(false);
        menu(reader, 1).getListView().performItemClick(null, 6, 6);
        assertNotNull(reader.switched);
        assertFalse(reader.switched.getBooleanExtra(GalleryActivity.KEY_RANGE_READER_MODE, true));
        assertEquals(19, reader.switched.getIntExtra(GalleryActivity.KEY_PAGE, -1));
        assertTrue(GalleryDownloadRangeStore.isRange(info.gid));
    }
    @Test public void fullToRangeUsesAnExplicitSourceAnchorAfterAsynchronousValidation() {
        TestReader reader = reader(true);
        menu(reader, 18).getListView().performItemClick(null, 6, 6);
        assertNull(reader.switched);
        while (!work.isEmpty()) work.remove().run();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(reader.switched);
        assertTrue(reader.switched.getBooleanExtra(GalleryActivity.KEY_RANGE_READER_MODE, false));
        assertEquals(18, reader.switched.getIntExtra("range_source_page", -1));
        RangeGalleryProvider provider = new RangeGalleryProvider(context, info, 18);
        assertTrue(provider.hasSelectedPages()); assertEquals(1, provider.getStartPage());
        assertEquals(19, provider.getSourcePage(1));
    }
    @Test public void menuTypographyMatchesOriginalAcrossAllReaderThemes() {
        for (int theme : new int[]{R.style.AppTheme_Gallery, R.style.AppTheme_Gallery_Dark, R.style.AppTheme_Gallery_Black}) {
            TestReader reader = reader(false); reader.setTheme(theme);
            AlertDialog original = new AlertDialog.Builder(reader).setItems(new CharSequence[]{"刷新"}, null).show();
            AlertDialog current = menu(reader, 0);
            TextView expected = original.getListView().getAdapter().getView(0, null, original.getListView()).findViewById(android.R.id.text1);
            TextView actual = current.getListView().getAdapter().getView(0, null, current.getListView()).findViewById(android.R.id.text1);
            assertEquals(expected.getTextSize(), actual.getTextSize(), 0f);
            assertEquals(expected.getTypeface(), actual.getTypeface());
            assertEquals(expected.getCurrentTextColor(), actual.getCurrentTextColor());
            assertEquals(expected.getMinHeight(), actual.getMinHeight());
            assertEquals(expected.getPaddingLeft(), actual.getPaddingLeft());
            assertEquals(expected.getPaddingRight(), actual.getPaddingRight());
            original.dismiss(); current.dismiss();
        }
    }
    private AlertDialog rangeDialog(TestReader reader) {
        RangeDownloadDialog.show(reader, info, new DownloadManager(context));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return (AlertDialog) ShadowDialog.getLatestDialog();
    }
    private static boolean shows(View view, String text) {
        if (view instanceof TextView label && label.getText().toString().contains(text)) return true;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++)
            if (shows(group.getChildAt(i), text)) return true;
        return false;
    }
    @Test public void rangeDialogEditsTheDownloadedRangeAndRejectsInvalidInput() {
        AlertDialog dialog = rangeDialog(reader(false));
        View content = dialog.getWindow().getDecorView();
        EditText input = findInput(content); assertNotNull(input);
        android.widget.Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        assertEquals("10,20,30", input.getText().toString());
        assertEquals("3 / 30", stats(content));
        for (int figure : new int[]{R.id.range_download_added, R.id.range_download_removed,
                R.id.range_download_invalid, R.id.range_download_total})
            assertEquals(input.getTextSize() - context.getResources().getDisplayMetrics().scaledDensity,
                    ((TextView) content.findViewById(figure)).getTextSize(), 0.01f);
        assertEquals("共 3 页。 画廊共 30 页", content.findViewById(R.id.range_download_stats).getContentDescription());
        assertFalse("Nothing was changed", submit.isEnabled());
        for (String invalid : new String[]{"0,40", ""}) {
            input.setText(invalid);
            assertFalse(submit.isEnabled());
        }
        input.setText("0,40");
        assertEquals("1-30", stats(content));
        assertTrue(input.isActivated());
        assertEquals("请输入 1 至 30 之间的有效页码。",
                content.findViewById(R.id.range_download_stats).getContentDescription());
        input.setText("8-12");
        assertEquals("+4 −2 5 / 30", stats(content));
        assertFalse(input.isActivated());
        assertEquals("删除 2 页，新增 4 页，共 5 页。 画廊共 30 页",
                content.findViewById(R.id.range_download_stats).getContentDescription());
        input.setText("10,20");
        assertEquals("−1 2 / 30", stats(content));
        input.setText("8-10,20,30");
        assertEquals("+2 5 / 30", stats(content));
        submit.performClick();
        assertTrue(changed); assertEquals("8-10,20,30", submitted.toString()); assertFalse(dialog.isShowing());
    }
    /** The visible figures below the input. */
    private static String stats(View content) {
        StringBuilder result = new StringBuilder();
        for (int id : new int[]{R.id.range_download_added, R.id.range_download_removed,
                R.id.range_download_invalid, R.id.range_download_total}) {
            TextView label = content.findViewById(id);
            if (label.getVisibility() == View.VISIBLE)
                result.append(result.length() > 0 ? " " : "").append(label.getText());
        }
        return result.toString();
    }
    @Test public void quickOptionsFillTheInputAndResetRestoresTheDownload() {
        TestReader reader = reader(false);
        store.saveReadingPage(info.gid, 19);
        AlertDialog dialog = rangeDialog(reader);
        View content = dialog.getWindow().getDecorView();
        EditText input = findInput(content);
        View reset = content.findViewById(R.id.range_download_reset);
        assertEquals("重置", reset.getContentDescription());
        assertFalse(reset.isEnabled());
        TextView from = content.findViewById(R.id.range_download_from);
        assertEquals("20-30", from.getText().toString());
        assertEquals("第 20 页起", from.getContentDescription());
        assertSame(content.findViewById(R.id.range_download_bar), from.getParent());
        from.performClick();
        assertEquals("10,20-30", input.getText().toString());
        assertTrue(reset.isEnabled());
        reset.performClick();
        assertEquals("10,20,30", input.getText().toString());
        assertFalse(reset.isEnabled());
        dialog.dismiss();
        store.remove(info.gid); downloaded = false;
        content = rangeDialog(reader).getWindow().getDecorView();
        assertEquals("", findInput(content).getText().toString());
        assertEquals("0 / 30", stats(content));
        findInput(content).setText("1-30");
        content.findViewById(R.id.range_download_reset).performClick();
        assertEquals("", findInput(content).getText().toString());
    }
    @Test public void deletingPagesNeedsAConfirmation() {
        AlertDialog dialog = rangeDialog(reader(false));
        findInput(dialog.getWindow().getDecorView()).setText("10-12");
        android.widget.Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        submit.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        AlertDialog confirmation = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotSame(dialog, confirmation);
        assertTrue(shows(confirmation.getWindow().getDecorView(), "删除 2 页"));
        confirmation.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse(changed); assertTrue(dialog.isShowing());
        submit.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        ((AlertDialog) ShadowDialog.getLatestDialog()).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(changed); assertEquals("10-12", submitted.toString());
        assertFalse(dialog.isShowing());
    }
    @Test public void aFullDownloadStartsWithEveryPage() {
        TestReader reader = reader(false);
        store.remove(info.gid);
        AlertDialog dialog = rangeDialog(reader);
        View content = dialog.getWindow().getDecorView();
        assertEquals("1-30", findInput(content).getText().toString());
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        findInput(content).setText("1-10");
        assertEquals("−20 10 / 30", stats(content));
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
    }
    @Test public void theTotalLosesItsStartWhenThereIsNoRoom() {
        View content = rangeDialog(reader(false)).getWindow().getDecorView();
        findInput(content).setText("1-9,11-19");
        View stats = content.findViewById(R.id.range_download_stats), added = content.findViewById(R.id.range_download_added);
        View total = content.findViewById(R.id.range_download_total), room = (View) total.getParent();
        int[] widths = new int[2];
        for (int i = 0; i < 2; i++) {
            stats.measure(View.MeasureSpec.makeMeasureSpec(i == 0 ? 1000 : 120, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            stats.layout(0, 0, stats.getMeasuredWidth(), stats.getMeasuredHeight());
            widths[i] = total.getWidth();
            assertEquals("The end stays in place", room.getWidth(), total.getRight());
            assertEquals(((TextView) added).getLayout().getLineMax(0), added.getWidth(), 1f);
        }
        assertEquals("Cut off instead of squeezed", widths[0], widths[1]);
        assertTrue(total.getLeft() < 0);
    }
    @Test public void theFurtherOneOfRangeAndFullProgressIsOffered() {
        TestReader reader = reader(false);
        store.saveReadingPage(info.gid, 19);
        com.hippo.ehviewer.spider.SpiderQueen.recordReadingProgress(info.gid, 24);
        AlertDialog dialog = rangeDialog(reader);
        assertEquals("25-30", ((TextView) dialog.findViewById(R.id.range_download_from)).getText().toString());
        dialog.dismiss();
        com.hippo.ehviewer.spider.SpiderQueen.recordReadingProgress(info.gid, 11);
        dialog = rangeDialog(reader);
        assertEquals("20-30", ((TextView) dialog.findViewById(R.id.range_download_from)).getText().toString());
    }
    @Test public void fullProgressWhichIsNotInMemoryIsLookedUp() {
        TestReader reader = reader(false);
        store.saveReadingPage(info.gid, 9);
        work.clear();
        AlertDialog dialog = rangeDialog(reader);
        TextView from = dialog.findViewById(R.id.range_download_from);
        assertEquals("10-30", from.getText().toString());
        assertEquals(1, work.size());
        com.hippo.ehviewer.spider.SpiderQueen.recordReadingProgress(info.gid, 24);
        work.remove().run();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("25-30", from.getText().toString());
        from.performClick();
        assertEquals("10,20,25-30", findInput(dialog.getWindow().getDecorView()).getText().toString());
    }
    @Test public void aFullDownloadOnlyMarksTheReadingPage() {
        TestReader reader = reader(false);
        store.remove(info.gid);
        com.hippo.ehviewer.spider.SpiderQueen.recordReadingProgress(info.gid, 19);
        TextView marker = rangeDialog(reader).findViewById(R.id.range_download_from);
        assertEquals(View.VISIBLE, marker.getVisibility());
        assertEquals("20", marker.getText().toString());
        assertFalse(marker.isClickable());
    }
    @Test public void theRangeOfARemovedRecordCanBeDownloadedAgainAsItIs() {
        downloaded = false;
        AlertDialog dialog = rangeDialog(reader(false));
        assertEquals("10,20,30", findInput(dialog.getWindow().getDecorView()).getText().toString());
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
    }
    @Test public void rangeDialogUsesAnInlinePlaceholderAcrossAppThemes() {
        for (int theme : new int[]{R.style.AppTheme_Main, R.style.AppTheme_Main_Dark, R.style.AppTheme_Main_Black}) {
            TestReader reader = reader(false); reader.setTheme(theme);
            RangeDownloadDialog.show(reader, info, new DownloadManager(context));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
            EditText input = findInput(dialog.getWindow().getDecorView()); assertNotNull(input);
            assertEquals(androidx.appcompat.widget.AppCompatEditText.class, input.getClass());
            assertTrue(input.getParent() instanceof android.widget.LinearLayout);
            assertEquals(reader.getString(R.string.range_download_input_hint), input.getHint().toString());
            input.setText("");
            input.requestFocus();
            assertTrue(input.getText().toString().isEmpty());
            input.setText("1-30");
            assertEquals("1-30", input.getText().toString());
            input.setText("");
            assertEquals(reader.getString(R.string.range_download_input_hint), input.getHint().toString());
            dialog.dismiss();
        }
    }
    @Test public void fullDownloadActionIsAboveTheThreeOriginalRemovalActionsOnlyForRanges() {
        TestReader reader = reader(false);
        DownloadRemovalDialog.show(reader, info, new DownloadManager(context));
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        View full = dialog.findViewById(R.id.download_full_gallery); assertNotNull(full);
        assertEquals(0, ((ViewGroup) full.getParent()).indexOfChild(full));
        full.performClick(); assertTrue(changed); assertNull(submitted);
        store.remove(info.gid);
        DownloadRemovalDialog.show(reader, info, new DownloadManager(context));
        dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNull(dialog.findViewById(R.id.download_full_gallery));
        View first = dialog.findViewById(R.id.download_remove_record);
        assertEquals(3, ((ViewGroup) first.getParent()).getChildCount());
    }
    private RangeReaderAssistant assistant(TestReader reader) {
        RangeGalleryProvider provider = ReflectionHelpers.getField(reader, "mGalleryProvider");
        ReflectionHelpers.<java.util.concurrent.atomic.AtomicReference<UniFile[]>>getField(provider, "mFileList")
                .set(new UniFile[]{directory, null, directory});
        android.widget.FrameLayout root = new android.widget.FrameLayout(reader);
        root.setId(R.id.main);
        reader.setContentView(root);
        return new RangeReaderAssistant(reader, provider, info, new DownloadManager(context));
    }
    @Test public void aMissingPageOffersToResumeOrToReadOnline() {
        TestReader reader = reader(false);
        RangeReaderAssistant assistant = assistant(reader);
        assertFalse("Another error keeps its normal retry", assistant.onTapError(0));
        assertTrue(assistant.onTapError(1));
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertTrue(shows(dialog.getWindow().getDecorView(), "第 20 页尚未下载"));
        dialog.getListView().performItemClick(null, 0, 0);
        Intent start = Shadows.shadowOf(reader).getNextStartedService();
        assertEquals(com.hippo.ehviewer.download.DownloadService.ACTION_START, start.getAction());
        assertTrue(assistant.onTapError(1));
        ((AlertDialog) ShadowDialog.getLatestDialog()).getListView().performItemClick(null, 1, 1);
        assertFalse(reader.switched.getBooleanExtra(GalleryActivity.KEY_RANGE_READER_MODE, true));
        assertEquals(19, reader.switched.getIntExtra(GalleryActivity.KEY_PAGE, -1));
        assistant.close();
    }
    @Test public void theEndOfAPartialRangeLeadsToTheFollowingPages() throws Exception {
        store.apply(info, GalleryPageRange.parse("5-10,20", 30));
        TestReader reader = reader(false);
        RangeReaderAssistant assistant = assistant(reader);
        ReflectionHelpers.setField(ReflectionHelpers.getField(reader, "mGalleryProvider"), "mSize", 7);
        assistant.onReachEnd();
        com.google.android.material.snackbar.Snackbar prompt = ReflectionHelpers.getField(assistant, "endPrompt");
        assertNotNull(prompt);
        prompt.getView().findViewById(com.google.android.material.R.id.snackbar_action).performClick();
        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals("从第 21 页阅读完整画廊", dialog.getListView().getAdapter().getItem(1));
        dialog.getListView().performItemClick(null, 0, 0);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        AlertDialog range = (AlertDialog) ShadowDialog.getLatestDialog();
        assertEquals("5-10,20-30", findInput(range.getWindow().getDecorView()).getText().toString());
        assertEquals("+10 17 / 30", stats(range.getWindow().getDecorView()));
        assistant.close();
    }
    @Test public void theLastGalleryPageHasNothingToContinueWith() {
        TestReader reader = reader(false);
        RangeReaderAssistant assistant = assistant(reader);
        assistant.onReachEnd();
        assertNull(ReflectionHelpers.getField(assistant, "endPrompt"));
        assistant.close();
    }
    @Test @Config(qualifiers = "zh-rCN-w400dp-h800dp-xhdpi") public void bubblesTellKeptNewAndDeletedPagesApart() throws Exception {
        info.pages = 100;
        store.apply(info, GalleryPageRange.parse("21-30,35", 100));
        TestReader reader = reader(false);
        RangeDownloadDialog.show(reader, info, new DownloadManager(context));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        View content = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        EditText input = findInput(content);
        assertEquals("[✓21-30][✓35]", bubbles(content));
        input.setText("-12,15,17-30,35"); // New pages next to downloaded ones stay apart.
        assertEquals("[+1-12][+15][+17-20][✓21-30][✓35]", bubbles(content));
        input.setText("17-25,29-40");
        assertEquals("[+17-20][✓21-25][−26-28][✓29-30][+31-34][✓35][+36-40]", bubbles(content));
        input.setText("-12,21-30,17-1"); // Still typing "17-19".
        assertEquals("[+1-12][✓21-30]", bubbles(content));
        input.setText("");
        assertEquals("", bubbles(content));
    }
    @Test public void aNewDownloadHasNoBubblesUntilPagesAreEntered() {
        store.remove(info.gid); downloaded = false;
        TestReader reader = reader(true);
        RangeDownloadDialog.show(reader, info, new DownloadManager(context));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        View content = ShadowDialog.getLatestDialog().getWindow().getDecorView();
        assertEquals("", bubbles(content));
        findInput(content).setText("3，5-6");
        assertEquals("[+3][+5-6]", bubbles(content));
    }
    private static String bubbles(View view) {
        if (view.getVisibility() != View.VISIBLE) return "";
        StringBuilder result = new StringBuilder();
        if (view instanceof androidx.core.widget.NestedScrollView scroll
                && scroll.getChildAt(0) instanceof com.google.android.material.chip.ChipGroup group) {
            for (int i = 0; i < group.getChildCount(); i++)
                result.append('[').append(change(group.getChildAt(i)))
                        .append(((TextView) group.getChildAt(i)).getText()).append(']');
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) result.append(bubbles(group.getChildAt(i)));
        }
        return result.toString();
    }
    private static char change(View bubble) {
        String description = bubble.getContentDescription().toString();
        boolean struck = (((TextView) bubble).getPaintFlags() & android.graphics.Paint.STRIKE_THRU_TEXT_FLAG) != 0;
        assertEquals(struck, description.endsWith("将删除"));
        return struck ? '−' : description.endsWith("已下载") ? '✓' : '+';
    }
    private EditText findInput(View view) {
        if (view instanceof EditText input) return input;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            EditText input = findInput(group.getChildAt(i)); if (input != null) return input;
        }
        return null;
    }
    public static class TestReader extends GalleryActivity {
        Intent switched;
        @Override void restartReaderForMode(Intent intent) { switched = intent; }
    }
    @Implements(EhApplication.class) public static class App {
        @Implementation protected static ExecutorService getExecutorService(Context context) { return executor; }
    }
    @Implements(SpiderDen.class) public static class Directory {
        @Implementation protected static UniFile getGalleryDownloadDir(GalleryInfo gallery) { return directory; }
        @Implementation protected static UniFile getExistingGalleryDownloadDir(GalleryInfo gallery) { return directory; }
    }
    @Implements(DownloadManager.class) public static class Downloads {
        @Implementation protected void __constructor__(Context context) { }
        @Implementation protected DownloadInfo getDownloadInfo(long gid) { return info; }
        @Implementation protected boolean isDownloadActive(long gid) { return false; }
        @Implementation protected void addDownloadInfoListener(DownloadManager.DownloadInfoListener listener) { }
        @Implementation protected void removeDownloadInfoListener(DownloadManager.DownloadInfoListener listener) { }
        @Implementation protected boolean containDownloadInfo(long gid) { return downloaded && info != null && info.gid == gid; }
        @Implementation protected void changePageRange(GalleryInfo gallery, GalleryPageRange range, java.util.function.Consumer<String> error) {
            changed = true; submitted = range;
        }
        @Implementation protected void changePageRange(GalleryInfo gallery, GalleryPageRange range, String label,
                java.util.function.Consumer<String> error, Runnable ready) {
            changed = true; submitted = range;
        }
    }
}
