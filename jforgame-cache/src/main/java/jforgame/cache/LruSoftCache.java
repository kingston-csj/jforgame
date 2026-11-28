package jforgame.cache;

import com.googlecode.concurrentlinkedhashmap.ConcurrentLinkedHashMap;
import com.googlecode.concurrentlinkedhashmap.Weighers;

import java.lang.ref.SoftReference;
import java.util.concurrent.ConcurrentMap;

/**
 * A two-level local cache that combines a bounded LRU hard cache with a soft-reference
 * secondary cache. Entries evicted from the hard cache are retained in the soft cache
 * until they are either promoted back or garbage collected.
 *
 * <p>Time-based expiration is enforced by {@link CacheExpirationCleaner}, which scans every
 * named cache on a dedicated background thread. Both idle-time (access based) and
 * write-time expiration are supported.
 *
 * @param <K> the type of keys maintained by this cache
 * @param <V> the type of mapped values
 */
class LruSoftCache<K, V> {

    /**
     * The soft cache capacity is twice the hard cache capacity.
     */
    private static final int SOFT_CAPACITY_FACTOR = 2;

    /**
     * Maximum idle time in milliseconds based on last access time.
     * A value of zero or less means entries never expire by access time.
     */
    private final long expireAfterAccessMillis;

    /**
     * Maximum time in milliseconds after a White before an entry expires.
     * A value of zero or less means entries never expire by write time.
     */
    private final long expireAfterWriteMillis;

    /**
     * The primary cache with a bounded LRU eviction policy.
     */
    private final ConcurrentMap<K, CacheEntry<V>> hardCache;

    /**
     * The secondary cache that holds soft references to evicted entries.
     */
    private final ConcurrentMap<K, SoftReference<CacheEntry<V>>> softCache;

    /**
     * Constructs a new {@code LruSoftCache}.
     *
     * @param maxSize                  the maximum number of entries the hard cache can hold
     * @param expireAfterAccessMillis  maximum idle time in milliseconds; zero or less means no expiration
     * @param expireAfterWriteMillis   maximum time in milliseconds after a write; zero or less means no expiration
     */
    public LruSoftCache(int maxSize, long expireAfterAccessMillis, long expireAfterWriteMillis) {
        this.expireAfterAccessMillis = expireAfterAccessMillis;
        this.expireAfterWriteMillis = expireAfterWriteMillis;

        this.softCache = new ConcurrentLinkedHashMap.Builder<K, SoftReference<CacheEntry<V>>>()
                .maximumWeightedCapacity((long) maxSize * SOFT_CAPACITY_FACTOR)
                .weigher(Weighers.singleton())
                .build();

        this.hardCache = new ConcurrentLinkedHashMap.Builder<K, CacheEntry<V>>()
                .maximumWeightedCapacity(maxSize)
                .weigher(Weighers.singleton())
                .listener((key, entry) -> softCache.put(key, new SoftReference<>(entry)))
                .build();
    }

    /**
     * Associates the specified value with the specified key in this cache.
     *
     * <p>If the cache previously contained a mapping for the key, the old value
     * is replaced and returned. The corresponding soft reference is removed so
     * that the hard cache remains the authoritative source.
     *
     * @param k the key with which the specified value is to be associated
     * @param v the value to be associated with the specified key
     * @return the previous value associated with the key, or {@code null} if there was no mapping
     */
    public V put(K k, V v) {
        if (v == null) {
            return null;
        }

        CacheEntry<V> newEntry = new CacheEntry<>(v);
        newEntry.lastWrittenTime = System.currentTimeMillis();
        CacheEntry<V> oldEntry = hardCache.put(k, newEntry);
        softCache.remove(k);

        return (oldEntry != null) ? oldEntry.value : null;
    }

    /**
     * Returns the value to which the specified key is mapped, or {@code null}
     * if this cache contains no mapping for the key.
     *
     * <p>Expiration is enforced by the background cleaner, so an expired entry may still
     * be visible until the next scan. The last access time is updated so that actively
     * used entries remain alive.
     *
     * <p>If the hard cache does not contain the key, the soft cache is consulted.
     * When a live value is found in the soft cache, it is promoted back into the
     * hard cache so that subsequent accesses can be served directly from it.
     *
     * @param k the key whose associated value is to be returned
     * @return the value associated with the key, or {@code null} if not found
     */
    public V get(K k) {
        CacheEntry<V> entry = hardCache.get(k);
        if (entry != null) {
            entry.lastAccessTime = System.currentTimeMillis();
            return entry.value;
        }
        // empty or lru evict
        SoftReference<CacheEntry<V>> ref = softCache.get(k);
        if (ref == null) {
            return null;
        }
        CacheEntry<V> softEntry = ref.get();
        // soft ref lost
        if (softEntry == null) {
            softCache.remove(k);
            return null;
        }

        softEntry.lastAccessTime = System.currentTimeMillis();
        softCache.remove(k);
        hardCache.put(k, softEntry);

        return softEntry.value;
    }

    /**
     * Removes the mapping for the specified key from both the hard and soft caches.
     *
     * @param k the key whose mapping is to be removed
     * @return the previous value associated with the key, or {@code null} if there was no mapping
     */
    public V remove(K k) {
        softCache.remove(k);
        CacheEntry<V> entry = hardCache.remove(k);
        return (entry != null) ? entry.value : null;
    }

    /**
     * Removes all mappings from both the hard and soft caches.
     */
    public void clear() {
        softCache.clear();
        hardCache.clear();
    }

    /**
     * Removes expired entries and soft references whose referent has been garbage collected.
     *
     * <p>This method is invoked periodically by {@link CacheExpirationCleaner} on its
     * background thread.
     */
    void cleanUpExpiredEntries() {
        long now = System.currentTimeMillis();
        hardCache.entrySet().removeIf(entry -> isExpired(entry.getValue(), now));
        softCache.entrySet().removeIf(entry -> {
            CacheEntry<V> value = entry.getValue().get();
            return value == null || isExpired(value, now);
        });
    }

    private boolean isExpired(CacheEntry<V> entry, long now) {
        if (expireAfterAccessMillis > 0 && now - entry.lastAccessTime > expireAfterAccessMillis) {
            return true;
        }
        return expireAfterWriteMillis > 0 && now - entry.lastWrittenTime > expireAfterWriteMillis;
    }

    /**
     * A cache entry that wraps the stored value and tracks its access and write time.
     *
     * @param <V> the type of the cached value
     */
    private static class CacheEntry<V> {

        /**
         * The cached value.
         */
        final V value;

        /**
         * The last time this entry was read or written, in milliseconds since the epoch.
         */
        volatile long lastAccessTime;

        /**
         * The last time this entry was written, in milliseconds since the epoch.
         */
        volatile long lastWrittenTime;

        /**
         * Constructs a new cache entry with the given value.
         *
         * @param value the cached value
         */
        CacheEntry(V value) {
            this.value = value;
            long now = System.currentTimeMillis();
            this.lastAccessTime = now;
            this.lastWrittenTime = now;
        }
    }
}
