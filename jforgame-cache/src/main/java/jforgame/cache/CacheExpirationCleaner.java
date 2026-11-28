package jforgame.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Removes expired entries from every named {@link LruSoftCache} on a dedicated daemon thread.
 *
 * <p>A single thread performs the scan for the whole store, so the number of caches has no
 * impact on the number of threads. Each cache applies its own table-level time-to-live when
 * scanning, therefore the same thread can serve caches with different expiration policies.
 */
class CacheExpirationCleaner implements AutoCloseable {

    private static final Logger logger = LoggerFactory.getLogger(CacheExpirationCleaner.class);

    private static final long MIN_INTERVAL_SECONDS = 1;

    private final Map<String, LruSoftCache<Object, Object>> caches;

    private final ScheduledExecutorService scheduler;

    /**
     * @param caches                 the live view of all named caches
     * @param cleanupIntervalSeconds interval between scans; values below one second fall back
     *                               to one second
     */
    CacheExpirationCleaner(Map<String, LruSoftCache<Object, Object>> caches, long cleanupIntervalSeconds) {
        this.caches = caches;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "jforgame-cache-cleaner");
            thread.setDaemon(true);
            return thread;
        });
        long interval = Math.max(MIN_INTERVAL_SECONDS, cleanupIntervalSeconds);
        this.scheduler.scheduleWithFixedDelay(this::cleanUp, interval, interval, TimeUnit.SECONDS);
    }

    private void cleanUp() {
        try {
            for (LruSoftCache<Object, Object> cache : caches.values()) {
                cache.cleanUpExpiredEntries();
            }
        } catch (Exception e) {
            // A failing scan must never cancel the scheduled task.
            logger.warn("Failed to clean up expired cache entries", e);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
