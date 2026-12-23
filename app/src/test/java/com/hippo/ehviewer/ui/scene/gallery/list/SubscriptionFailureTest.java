package com.hippo.ehviewer.ui.scene.gallery.list;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Looper;

import com.hippo.ehviewer.EhApplication;
import com.hippo.ehviewer.EhDB;
import com.hippo.ehviewer.Settings;
import com.hippo.ehviewer.client.EhClient;
import com.hippo.ehviewer.client.EhConfig;
import com.hippo.ehviewer.client.EhRequest;
import com.hippo.ehviewer.client.EhUtils;
import com.hippo.ehviewer.client.GalleryRequestBudget;
import com.hippo.ehviewer.client.SearchUpdateStore;
import com.hippo.ehviewer.client.SubscriptionSearchContext;
import com.hippo.ehviewer.client.SubscriptionUpdateManager;
import com.hippo.ehviewer.client.data.GalleryInfo;
import com.hippo.ehviewer.client.data.ListUrlBuilder;
import com.hippo.ehviewer.client.exception.EhException;
import com.hippo.ehviewer.client.exception.RateLimitedException;
import com.hippo.ehviewer.client.parser.GalleryListParser;
import com.hippo.ehviewer.dao.QuickSearch;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;

/** How checks and lists behave when some of their sources cannot be loaded. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 28, shadows = {
        SubscriptionFailureTest.AppShadow.class, SubscriptionFailureTest.ClientShadow.class,
        SubscriptionFailureTest.ContextShadow.class, SubscriptionFailureTest.DbShadow.class})
public class SubscriptionFailureTest {
    private static final List<EhRequest> requests = new ArrayList<>();
    private static final List<QuickSearch> bookmarks = new ArrayList<>();
    private static EhClient client;
    private final List<String> events = new ArrayList<>();
    private final List<SubscriptionUpdateManager.CheckResult> results = new ArrayList<>();
    private SubscriptionUpdateManager manager;

    @Before public void setUp() throws Exception {
        flushResultWrites();
        requests.clear();
        bookmarks.clear();
        Context context = RuntimeEnvironment.getApplication();
        context.deleteFile("subscription-results-v1.json");
        SearchUpdateStore.deleteDatabase(context);
        var preferences = context.getSharedPreferences("failure-test", Context.MODE_PRIVATE);
        preferences.edit().clear().commit();
        ReflectionHelpers.setStaticField(Settings.class, "sSettingsPre", preferences);
        ReflectionHelpers.setStaticField(Settings.class, "sEhConfig", new EhConfig());
        Settings.putBoolean(Settings.KEY_AUTO_SUBSCRIPTION_UPDATES_EH, false);
        client = Shadow.newInstanceOf(EhClient.class);
        createManager();
    }

    @After public void flushResultWrites() throws Exception {
        ExecutorService io = ReflectionHelpers.getStaticField(
                Class.forName("com.hippo.ehviewer.client.SubscriptionResultStore"), "IO");
        io.submit(() -> { }).get();
    }

    private void createManager() {
        manager = new SubscriptionUpdateManager(RuntimeEnvironment.getApplication());
        manager.setListener(new SubscriptionUpdateManager.Listener() {
            @Override public void onSubscriptionUpdateStateChanged() { }
            @Override public void onSubscriptionUpdateCheckFinished(SubscriptionUpdateManager.CheckResult result) {
                results.add(result);
            }
        });
    }

    private static void addBookmarks(int count) {
        for (int i = 0; i < count; i++) {
            QuickSearch bookmark = new QuickSearch();
            bookmark.id = bookmarks.size() + 1L;
            bookmark.name = "bookmark " + bookmark.id;
            bookmark.subscribed = true;
            bookmark.mode = ListUrlBuilder.MODE_NORMAL;
            bookmark.category = EhUtils.NONE;
            bookmark.advanceSearch = bookmark.minRating = bookmark.pageFrom = bookmark.pageTo = -1;
            bookmark.keyword = "keyword" + bookmark.id;
            bookmarks.add(bookmark);
        }
    }

    private void check(boolean manual) {
        assertTrue(manager.checkForUpdates(manual));
        idle();
    }

    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    private static GalleryListParser.Result page(String next, long... gids) {
        GalleryListParser.Result result = new GalleryListParser.Result();
        result.pages = result.nextPage = -1;
        result.nextHref = next;
        for (long gid : gids) {
            GalleryInfo gallery = new GalleryInfo();
            gallery.gid = gid;
            gallery.title = "gallery";
            // Later identifiers are published later, one minute apart.
            gallery.posted = java.time.LocalDateTime.of(2026, 9, 20, 0, 0).plusMinutes(gid)
                    .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm"));
            result.galleryInfoList.add(gallery);
            result.rawTailPosted = gallery.posted;
            result.rawTailGid = gid;
            result.rawResultCount++;
        }
        return result;
    }

    @SuppressWarnings("unchecked") private static void succeed(int index, GalleryListParser.Result page) {
        requests.get(index).getCallback().onSuccess(page);
        idle();
    }

    private static void fail(int index, Exception error) {
        requests.get(index).getCallback().onFailure(error);
        idle();
    }

    private static RateLimitedException banned() { return new RateLimitedException("banned", 30 * 60_000L); }

    private BookmarkSubscriptionCoordinator coordinator() {
        return new BookmarkSubscriptionCoordinator(client, new BookmarkSubscriptionCoordinator.Listener() {
            @Override public void onBookmarkSubscriptionBatch(int task, List<GalleryInfo> data, boolean more,
                    boolean refresh, boolean empty, boolean partial) {
                events.add(data.stream().map(g -> g.gid).toList() + (more ? " more" : "") + (partial ? " partial" : ""));
            }
            @Override public void onBookmarkSubscriptionFailure(int task, Exception error) {
                events.add("failed: " + error.getMessage());
            }
        });
    }

    @Test public void limitStopsTheCheckAndHoldsBackAutomaticOnes() {
        addBookmarks(40);
        check(false);
        assertEquals(GalleryRequestBudget.MAX_BACKGROUND, requests.size());
        long now = System.currentTimeMillis();
        fail(0, banned());
        assertTrue("Responses already on their way are still used", manager.isChecking());
        succeed(1, page(null, 100));
        for (int i = 2; i < GalleryRequestBudget.MAX_BACKGROUND; i++) fail(i, banned());
        assertFalse(manager.isChecking());
        assertEquals("No source may be requested after the limit", GalleryRequestBudget.MAX_BACKGROUND, requests.size());
        assertEquals("banned", results.get(0).rateLimit.getMessage());
        assertTrue(results.get(0).failed);

        // A short interval must not send automatic checks into the announced ban.
        Settings.putString(Settings.KEY_AUTO_SUBSCRIPTION_UPDATE_INTERVAL, "1");
        assertTrue(manager.getNextAutomaticCheckTime() >= now + 30 * 60_000L);
        assertFalse(manager.checkForUpdates(false));
        manager.onSubscriptionOpened(ListUrlBuilder.MODE_SUBSCRIPTION); // Opening is not yet a loaded page.
        assertFalse(manager.checkForUpdates(false));

        // The user may always try again, and a working site ends the wait.
        int before = requests.size();
        while (bookmarks.size() > 1) bookmarks.remove(1);
        check(true);
        succeed(before, page(null, 100));
        assertFalse(manager.isChecking());
        assertNull(results.get(1).rateLimit);
        assertTrue(manager.getNextAutomaticCheckTime() <= System.currentTimeMillis() + 60_000L);
    }

    /** Every automatic retry of the source fails as well. */
    private static void failOffline(int index) {
        for (int attempt = 0; attempt < 3; attempt++) {
            fail(attempt == 0 ? index : requests.size() - 1, new IOException("offline"));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6));
        }
    }

    private long minutesToNextCheck() {
        return Math.round((manager.getNextAutomaticCheckTime() - System.currentTimeMillis()) / 60_000.0);
    }

    @Test public void connectionFailureRetriesSoonerThanTheInterval() {
        addBookmarks(1);
        for (long expected : new long[]{3, 6, 12}) {
            check(true);
            failOffline(requests.size() - 1);
            assertFalse(manager.isChecking());
            assertEquals(expected, minutesToNextCheck());
            assertFalse(manager.checkForUpdates(false));
        }
        check(true);
        succeed(requests.size() - 1, page(null, 100));
        assertEquals(60, minutesToNextCheck());
        // A failure right after a success does not check earlier than planned anyway.
        check(true);
        failOffline(requests.size() - 1);
        assertEquals(60, minutesToNextCheck());
    }

    @Test public void rejectedQueryKeepsTheOrdinaryInterval() {
        addBookmarks(1);
        check(false);
        fail(0, new EhException("parse error"));
        assertFalse(manager.isChecking());
        assertEquals(60, minutesToNextCheck());
    }

    @Test public void limitStopsTheRemainingSourcesOfAList() {
        addBookmarks(20);
        var coordinator = coordinator();
        coordinator.refresh(1, bookmarks, false, null);
        idle();
        assertEquals(GalleryRequestBudget.MAX_CONCURRENT, requests.size());
        fail(0, banned());
        succeed(1, page(null, 100));
        for (int i = 2; i < GalleryRequestBudget.MAX_CONCURRENT; i++) succeed(i, page(null));
        assertEquals(GalleryRequestBudget.MAX_CONCURRENT, requests.size());
        assertNotNull(coordinator.getRateLimit());
        assertEquals(1, events.size());
        assertTrue(events.get(0), events.get(0).startsWith("[100]") && events.get(0).endsWith("partial"));
        coordinator.cancel();
    }

    private SubscriptionUpdateManager.RecentCheckResult saved() {
        return manager.getReusableCheckResult(ListUrlBuilder.MODE_BOOKMARK_SUBSCRIPTION);
    }

    @Test public void oneFailedSourceDoesNotHideTheOthersFromAWaitingList() {
        addBookmarks(3);
        check(false);
        List<SubscriptionUpdateManager.RecentCheckResult> delivered = new ArrayList<>();
        assertTrue(manager.awaitCurrentCheck(delivered::add));
        succeed(0, page(null, 100));
        succeed(1, page(null, 99));
        failOffline(2);
        assertFalse(manager.isChecking());
        assertEquals(1, delivered.size());
        assertNull("A connection problem must not become the saved list", saved());

        var coordinator = coordinator();
        int before = requests.size();
        coordinator.refresh(1, bookmarks, false, delivered.get(0), 0, true);
        idle();
        assertEquals(before, requests.size());
        assertEquals(List.of("[100] more partial"), events);
        coordinator.loadMore(2, 0);
        idle();
        assertEquals("[99] more", events.get(1));
        assertEquals("Only the missing source is requested", before + 1, requests.size());
        succeed(before, page(null, 98));
        coordinator.loadMore(3, 0);
        idle();
        assertEquals("[98]", events.get(2));
        coordinator.cancel();
    }

    @Test public void rejectedBookmarkDoesNotKeepTheSavedListFromUpdating() throws Exception {
        addBookmarks(2);
        check(true);
        succeed(0, page(null, 100));
        succeed(1, page(null, 99));
        assertFalse(saved().displaySnapshot(ListUrlBuilder.MODE_BOOKMARK_SUBSCRIPTION).hasFailedSources());
        check(true);
        succeed(2, page(null, 200, 100));
        fail(3, new EhException("parse error"));
        flushResultWrites();
        createManager();
        var snapshot = saved().displaySnapshot(ListUrlBuilder.MODE_BOOKMARK_SUBSCRIPTION);
        assertTrue(snapshot.hasFailedSources());
        assertEquals(2, snapshot.cursors.size());

        // The reopened list says that a source is missing and requests only that one again.
        var coordinator = coordinator();
        coordinator.refresh(1, List.of(), false, saved());
        assertEquals(List.of("[200, 100] more partial"), events);
        assertEquals(4, requests.size());
        coordinator.loadMore(2, 0);
        idle();
        assertEquals(5, requests.size());
        assertEquals(requests.get(3).getArgs()[0], requests.get(4).getArgs()[0]);
        succeed(4, page(null, 99));
        assertEquals("[99]", events.get(1));
        coordinator.cancel();
    }

    @Test public void failedEhSubscriptionDoesNotKeepTheBookmarkListFromUpdating() {
        Settings.putBoolean(Settings.KEY_AUTO_SUBSCRIPTION_UPDATES_EH, true);
        addBookmarks(1);
        check(true);
        failOffline(0);
        succeed(1, page(null, 100));
        assertFalse(manager.isChecking());
        assertNotNull(saved());
        assertNull(manager.getReusableCheckResult(ListUrlBuilder.MODE_GLOBAL_SUBSCRIPTION));
    }

    /** Page n of a long history: two galleries, newest first, and a cursor to the next page. */
    private static GalleryListParser.Result history(long newest) {
        return page("https://e-hentai.org/?f_search=keyword1&next=" + (newest - 1), newest, newest - 1);
    }

    private static long cursor(int index) {
        String url = (String) requests.get(index).getArgs()[0];
        int next = url.indexOf("next=");
        return next < 0 ? 0 : Long.parseLong(url.substring(next + 5));
    }

    /** Serves pages in order from wherever the check asks, until it stops or the limit is reached. */
    private void serve(int from, long newest, int pages) {
        for (int i = from; manager.isChecking() && i < from + pages; i++) {
            succeed(i, history(cursor(i) == 0 ? newest : cursor(i) - 1));
        }
    }

    private Set<Long> unread() { return manager.getUnreadGalleryGids(ListUrlBuilder.MODE_BOOKMARK_SUBSCRIPTION); }

    private static Set<Long> range(long from, long to) {
        return java.util.stream.LongStream.rangeClosed(from, to).boxed().collect(java.util.stream.Collectors.toSet());
    }

    @Test public void longAbsenceIsCaughtUpInSeveralRounds() {
        addBookmarks(1);
        check(true);
        succeed(0, page(null, 100, 99));
        // 80 newer pages have been published since.
        check(true);
        serve(1, 260, 1000);
        assertEquals(1 + SubscriptionUpdateManager.MAX_PAGES_PER_CHECK, requests.size());
        assertFalse(results.get(1).failed);
        assertEquals("The newest page can be shown right away", 260L,
                saved().displaySnapshot(ListUrlBuilder.MODE_BOOKMARK_SUBSCRIPTION).galleries.get(0).gid);
        assertEquals(range(211, 260), unread());

        int before = requests.size();
        check(true);
        serve(before, 262, 1000);
        // New arrivals and an overlap with the last round, then straight to where it stopped.
        assertEquals(259, cursor(before + 2));
        assertEquals(211, cursor(before + 3));
        assertEquals(before + SubscriptionUpdateManager.MAX_PAGES_PER_CHECK, requests.size());
        assertEquals(range(167, 262), unread());

        for (int round = 0; round < 2; round++) {
            before = requests.size();
            check(true);
            serve(before, 262, 1000);
        }
        assertEquals("Everything up to the old checkpoint is unread", range(101, 262), unread());
        before = requests.size();
        check(true);
        serve(before, 262, 1000);
        assertEquals("A caught-up source only reads its overlap again", before + 2, requests.size());
    }

    @Test public void catchingUpContinuesBeforeTheOrdinaryInterval() {
        addBookmarks(1);
        check(false);
        succeed(0, page(null, 100, 99));
        assertEquals(60, minutesToNextCheck());
        Settings.putLong("subscription_updates_last_check_time", System.currentTimeMillis() - 61 * 60_000L);
        check(false);
        serve(1, 260, 1000);
        assertEquals(10, minutesToNextCheck());
    }

    @Test public void failedPageIsWhereTheNextCheckContinues() {
        addBookmarks(1);
        check(true);
        succeed(0, page(null, 100, 99));
        check(true);
        serve(1, 140, 8);
        assertTrue(manager.isChecking());
        failOffline(requests.size() - 1);
        assertFalse(manager.isChecking());
        assertTrue(results.get(1).failed);
        assertEquals("Loaded pages count although the round failed", range(125, 140), unread());
        assertEquals(16, results.get(1).newBookmarkCount);
        int before = requests.size();
        check(true);
        serve(before, 140, 1000);
        assertEquals(125, cursor(before + 2));
        assertEquals(range(101, 140), unread());
    }

    @Test public void processDeathLosesAtMostTheUnsavedPages() {
        addBookmarks(1);
        check(true);
        succeed(0, page(null, 100, 99));
        check(true);
        serve(1, 140, 8);
        assertTrue(manager.isChecking());
        createManager(); // The process ended without cancelling or finishing the check.
        int before = requests.size();
        check(true);
        serve(before, 140, 1000);
        assertEquals("Five pages had been saved", 131, cursor(before + 2));
        assertEquals(range(101, 140), unread());
    }

    @Test public void resultNamesEveryFailedSource() {
        Settings.putBoolean(Settings.KEY_AUTO_SUBSCRIPTION_UPDATES_EH, true);
        addBookmarks(3);
        bookmarks.get(1).name = null;
        check(true);
        fail(0, new EhException("eh"));
        succeed(1, page(null, 100));
        fail(2, new EhException("second"));
        fail(3, new EhException("third"));
        var failures = results.get(0).failures;
        assertEquals(List.of(List.of(), List.of("keyword2"), List.of("bookmark 3")),
                failures.stream().map(SubscriptionUpdateManager.SourceFailure::bookmarks).toList());
        assertEquals("eh", failures.get(0).error().getMessage());
    }

    @Test public void roundWithoutAnyLoadedSourceSavesNothing() {
        addBookmarks(2);
        check(true);
        List<SubscriptionUpdateManager.RecentCheckResult> delivered = new ArrayList<>();
        assertTrue(manager.awaitCurrentCheck(delivered::add));
        fail(0, new EhException("parse error"));
        fail(1, new EhException("parse error"));
        assertEquals(java.util.Collections.singletonList(null), delivered);
        assertNull(saved());
    }

    @Test public void failedFirstPageJoinsTheListWithTheNextLoad() {
        addBookmarks(3);
        var coordinator = coordinator();
        coordinator.refresh(1, bookmarks, false, null);
        idle();
        succeed(0, page("https://e-hentai.org/?next=99", 100, 99));
        succeed(1, page(null, 98));
        failOffline(2);
        assertEquals(List.of("[100, 99] more partial"), events);

        int before = requests.size();
        coordinator.loadMore(2, 0);
        idle();
        // Only the failed page and the next page of the first source are requested.
        assertEquals(before + 2, requests.size());
        assertEquals(requests.get(2).getArgs()[0], requests.get(before).getArgs()[0]);
        succeed(before, page("https://e-hentai.org/?next=90", 101, 90));
        assertEquals("The first source still has to load its next page", 1, events.size());
        succeed(before + 1, page(null, 80));
        assertEquals("[101, 98] more", events.get(1));
        coordinator.loadMore(3, 0);
        idle();
        succeed(before + 2, page(null, 70));
        assertEquals("[90, 80] more", events.get(2));
        coordinator.loadMore(4, 0);
        idle();
        assertEquals("[70]", events.get(3));
        coordinator.cancel();
    }

    @Test public void slowRetryDoesNotHoldBackLoadedSources() {
        addBookmarks(2);
        var coordinator = coordinator();
        coordinator.refresh(1, bookmarks, false, null);
        idle();
        succeed(0, page("https://e-hentai.org/?next=100", 100));
        failOffline(1);
        assertEquals(List.of("[100] more partial"), events);
        int before = requests.size();
        coordinator.loadMore(2, 0);
        idle();
        assertEquals(before + 2, requests.size());
        succeed(before + 1, page("https://e-hentai.org/?next=99", 99));
        assertEquals("[99] more", events.get(1));
        succeed(before, page(null, 101)); // Arrives afterwards and waits for the next load.
        assertEquals(2, events.size());
        coordinator.loadMore(3, 0);
        idle();
        assertEquals("[101] more", events.get(2));
        coordinator.cancel();
    }

    @Test public void rejectedFirstPageIsGivenUpAfterTwoMoreAttempts() {
        addBookmarks(2);
        var coordinator = coordinator();
        coordinator.refresh(1, bookmarks, false, null);
        idle();
        succeed(0, page(null, 100));
        fail(1, new EhException("parse error"));
        assertEquals(List.of("[100] more partial"), events);
        for (int attempt = 0; attempt < 2; attempt++) {
            coordinator.loadMore(2 + attempt, 0);
            idle();
            assertEquals(3 + attempt, requests.size());
            fail(2 + attempt, new EhException("parse error"));
            assertEquals("failed: parse error", events.get(1 + attempt));
        }
        coordinator.loadMore(4, 0);
        idle();
        assertEquals(4, requests.size());
        assertEquals("[]", events.get(3));
        coordinator.cancel();
    }

    @Test public void refreshWithoutAnyLoadedSourceStillShowsTheError() {
        addBookmarks(2);
        var coordinator = coordinator();
        coordinator.refresh(1, bookmarks, false, null);
        idle();
        failOffline(0);
        failOffline(1);
        assertEquals(List.of("failed: offline"), events);
        coordinator.cancel();
    }

    @Test public void limitDuringPagingKeepsEveryNextPageForLater() {
        addBookmarks(2);
        var coordinator = coordinator();
        coordinator.refresh(1, bookmarks, false, null);
        idle();
        succeed(0, page("https://e-hentai.org/?next=100", 100));
        succeed(1, page("https://e-hentai.org/?next=99", 99));
        assertEquals(List.of("[100] more"), events);
        coordinator.loadMore(2, 0);
        idle();
        assertEquals(3, requests.size());
        fail(2, banned());
        assertEquals("failed: banned", events.get(1));
        assertEquals(3, requests.size());
        coordinator.loadMore(3, 0);
        idle();
        assertEquals(requests.get(2).getArgs()[0], requests.get(3).getArgs()[0]);
        assertNull(coordinator.getRateLimit());
        succeed(3, page(null, 98));
        assertEquals("[99] more", events.get(2));
        coordinator.cancel();
    }

    @Implements(EhApplication.class) public static class AppShadow {
        @Implementation protected static EhClient getEhClient(Context context) { return client; }
        @Implementation protected static Executor getSearchHistoryExecutor() { return Runnable::run; }
    }

    @Implements(EhClient.class) public static class ClientShadow {
        @Implementation protected void execute(EhRequest request) { requests.add(request); }
    }

    @Implements(SubscriptionSearchContext.class) public static class ContextShadow {
        @Implementation protected static String key() { return "account"; }
    }

    @Implements(EhDB.class) public static class DbShadow {
        @Implementation protected static List<QuickSearch> getSubscribedQuickSearch() { return bookmarks; }
        @Implementation protected static long getQuickSearchRevision() { return bookmarks.size(); }
    }
}
