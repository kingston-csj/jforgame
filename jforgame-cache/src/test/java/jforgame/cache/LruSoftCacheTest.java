package jforgame.cache;

import org.junit.Test;

import java.lang.ref.SoftReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LruSoftCacheTest {

    @Test
    public void collectedSoftEntriesAreRemovedExactlyAtEitherTtl() throws Exception {
        checkSoftExpiration(10, 0);
        checkSoftExpiration(0, 10);
    }

    private void checkSoftExpiration(long accessTtl, long writeTtl) throws Exception {
        AtomicLong now = new AtomicLong(100);
        LruSoftCache<Integer, String> cache = new LruSoftCache<>(1, accessTtl, writeTtl, now::get);
        cache.put(1, "collected");
        cache.put(2, "live");
        cache.put(3, "hot");

        Field field = LruSoftCache.class.getDeclaredField("softMap");
        field.setAccessible(true);
        Map<?, ?> entries = (Map<?, ?>) field.get(cache);
        SoftReference<?> collected = (SoftReference<?>) entries.get(1);
        collected.clear();
        assertTrue(collected.enqueue());
        now.set(109);
        cache.cleanUpExpiredEntries();
        assertTrue(entries.containsKey(1));
        now.set(110);
        cache.cleanUpExpiredEntries();
        assertFalse(entries.containsKey(1));
        assertEquals("live", cache.get(2));
    }

    @Test
    public void hardCacheHitCompletesWhileMutationLockIsHeld() throws Exception {
        LruSoftCache<Integer, String> cache = new LruSoftCache<>(2, 1000, 0, () -> 100);
        cache.put(1, "hot");
        ExecutorService reader = Executors.newSingleThreadExecutor();
        try {
            synchronized (cache) {
                assertEquals("hot", reader.submit(() -> cache.get(1)).get(3, TimeUnit.SECONDS));
            }
        } finally {
            reader.shutdownNow();
        }
    }

    @Test
    public void concurrentPromotionAndRemovalKeepEachKeysValue() throws Exception {
        LruSoftCache<Integer, Integer> cache = new LruSoftCache<>(1, 0, 0);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                int key = i;
                results.add(pool.submit(() -> {
                    start.await();
                    for (int n = 0; n < 1000; n++) {
                        Integer value = n;
                        assertNull(cache.put(key, value));
                        assertEquals(value, cache.get(key));
                        assertEquals(value, cache.remove(key));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> result : results) {
                result.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void replacingAndRemovingDemotedEntriesReturnTheirValues() {
        LruSoftCache<Integer, String> cache = new LruSoftCache<>(1, 0, 0);
        cache.put(1, "old");
        cache.put(2, "other");

        assertEquals("old", cache.put(1, "new"));
        assertEquals("other", cache.remove(2));
        assertNull(cache.get(2));
        assertEquals("new", cache.get(1));
    }

    @Test
    public void promotingFromFullSoftCacheKeepsTheDemotedEntry() {
        LruSoftCache<Integer, String> cache = new LruSoftCache<>(1, 0, 0);
        cache.put(1, "first");
        cache.put(2, "second");
        cache.put(3, "third");

        assertEquals("first", cache.get(1));
        assertEquals("second", cache.get(2));
        assertEquals("third", cache.get(3));
    }

    @Test
    public void hardHitsRefreshAccessEvenWhenAnEntryIsDueForCleanup() {
        AtomicLong now = new AtomicLong(100);
        LruSoftCache<Integer, String> cache = new LruSoftCache<>(2, 10, 25, now::get);
        cache.put(1, "active");
        cache.put(2, "idle");

        now.set(110);
        assertEquals("active", cache.get(1));
        cache.cleanUpExpiredEntries();
        assertEquals("active", cache.get(1));
        assertNull(cache.get(2));
        now.set(125);
        assertEquals("active", cache.get(1));
        cache.cleanUpExpiredEntries();
        assertNull(cache.get(1));
    }

    @Test
    public void cleanerRemovesExpiredHardEntriesWithoutWaitingForARead() throws Exception {
        AtomicLong now = new AtomicLong(100);
        LruSoftCache<Integer, String> cache = new LruSoftCache<>(2, 0, 10, now::get);
        cache.put(1, "expired");
        now.set(105);
        cache.put(2, "live");

        now.set(110);
        cache.cleanUpExpiredEntries();

        Field hardCacheField = LruSoftCache.class.getDeclaredField("hardCache");
        hardCacheField.setAccessible(true);
        Map<?, ?> hardEntries = (Map<?, ?>) hardCacheField.get(cache);
        assertFalse(hardEntries.containsKey(1));
        assertEquals("live", cache.get(2));
    }

    @Test
    public void capacityEvictionDropsExpiredHardEntryButKeepsLiveSoftEntryAfterTtl() {
        AtomicLong now = new AtomicLong(100);
        LruSoftCache<Integer, String> cache = new LruSoftCache<>(1, 0, 10, now::get);
        cache.put(1, "expired in hard cache");
        now.set(110);
        cache.put(2, "demoted while live");
        now.set(111);
        cache.put(3, "still hot");

        now.set(120);
        cache.cleanUpExpiredEntries();
        assertNull(cache.get(1));
        assertEquals("demoted while live", cache.get(2));
        assertEquals("demoted while live", cache.get(2));
        assertEquals("still hot", cache.get(3));
    }
}
