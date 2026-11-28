package jforgame.cache;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

/**
 * A multi-cache store that manages multiple named {@link LruSoftCache} instances.
 *
 * <p>Each cache name maps to an independent LRU + soft-reference cache. Caches are created
 * lazily on the first write, using the {@link CacheOption} resolved for that name. This makes
 * it possible to configure different table-level policies, for example a larger capacity or a
 * shorter time-to-live for a hot entity type.
 *
 * <p>Expired entries are removed by {@link CacheExpirationCleaner}, which scans all named
 * caches on a dedicated daemon thread. The scan interval is taken from
 * {@link CacheOption#cleanupIntervalSeconds}; each cache still applies its own expiration
 * settings, so scanning frequency and time-to-live are independent.
 */
public final class LruSoftCacheStore implements CacheStore, AutoCloseable {

    /**
     * Store defaults and registered entity policies.
     */
    private final CacheOptionRegistry options;

    /**
     * Named caches. A cache is created lazily on the first write to that cache name.
     */
    private final ConcurrentMap<String, LruSoftCache<Object, Object>> caches = new ConcurrentHashMap<>();

    /**
     * Background expiration scanner shared by all named caches.
     */
    private final CacheExpirationCleaner cleaner;

    /**
     * Creates a store using {@link CacheOption#defaultCacheOption()}.
     */
    public LruSoftCacheStore() {
        this(CacheOption.defaultCacheOption());
    }

    /**
     * Creates a store where every named cache holds at most {@code hardMaxSize} entries
     * and uses the default expiration settings.
     *
     * @param hardMaxSize the maximum number of hard-cache entries per cache name, must be positive
     */
    public LruSoftCacheStore(int hardMaxSize) {
        this(CacheOption.builder().setMaximumSize(requirePositive(hardMaxSize)).build());
    }

    /**
     * Creates a store configured by the given defaults. Entity overrides are registered
     * by BaseEntityCacheService before first use.
     *
     * @param options the cache options
     */
    public LruSoftCacheStore(CacheOption options) {
        if (options == null) {
            throw new IllegalArgumentException("options must not be null");
        }
        this.options = new CacheOptionRegistry(options);
        this.cleaner = new CacheExpirationCleaner(caches, options.cleanupIntervalSeconds);
    }

    @Override
    public CacheOption getDefaultOption() {
        return options.getDefaultOption();
    }

    @Override
    public void register(String cacheName, CacheOption resolved) {
        options.register(cacheName, resolved);
    }

    /**
     * Returns the value associated with the given key.
     *
     * <p>The hard cache is consulted first. If the key was previously evicted, the soft
     * cache is checked and a still-live value is promoted back into the hard cache.
     *
     * @param cacheName the cache name
     * @param key       the cache key
     * @return the cached value, or {@code null} if the cache does not exist or the entry
     * is absent / has been garbage collected
     */
    @Override
    public Object get(String cacheName, Object key) {
        LruSoftCache<Object, Object> cache = caches.get(cacheName);
        return cache == null ? null : cache.get(key);
    }

    /**
     * Stores a value in the named cache, creating the cache on first use.
     *
     * <p>{@code null} values are ignored and never cached. The cache is created with the
     * table-level options resolved for {@code cacheName}. If the hard cache exceeds its
     * capacity, the least recently used entry is moved to the soft cache.
     *
     * @param cacheName the cache name
     * @param key       the cache key
     * @param value     the value to cache; {@code null} is ignored
     */
    @Override
    public void put(String cacheName, Object key, Object value) {
        if (value == null) {
            return;
        }
        caches.computeIfAbsent(cacheName, this::createCache).put(key, value);
    }

    /**
     * Removes the entry for the given key from both the hard cache and the soft cache.
     *
     * @param cacheName the cache name
     * @param key       the cache key
     */
    @Override
    public void evict(String cacheName, Object key) {
        LruSoftCache<Object, Object> cache = caches.get(cacheName);
        if (cache != null) {
            cache.remove(key);
        }
    }

    private LruSoftCache<Object, Object> createCache(String cacheName) {
        CacheOption cacheOptions = options.forCache(cacheName);
        return new LruSoftCache<>(cacheOptions.maximumSize,
                toMillis(cacheOptions.expireAfterAccessSeconds),
                toMillis(cacheOptions.expireAfterWriteSeconds));
    }

    private static long toMillis(int seconds) {
        return seconds > 0 ? TimeUnit.SECONDS.toMillis(seconds) : 0L;
    }

    private static int requirePositive(int value) {
        if (value <= 0) {
            throw new IllegalArgumentException("hardMaxSize must be positive");
        }
        return value;
    }

    /**
     * Stops the background expiration thread. Once closed, the store keeps serving cached
     * values but no longer removes expired entries.
     */
    @Override
    public void close() {
        cleaner.close();
    }
}
