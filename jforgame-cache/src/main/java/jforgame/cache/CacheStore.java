package jforgame.cache;

/**
 * Cache storage abstraction used by {@link BaseEntityCacheService}.
 * The core module ships with {@link LocalCacheStore}; integrations (for example
 * Spring Cache) can provide their own implementation.
 */
public interface CacheStore {

    /** Returns the defaults used when resolving entity annotations. */
    default CacheOption getDefaultOption() {
        return CacheOption.defaultCacheOption();
    }

    /**
     * Registers resolved options before first use. Implementations supporting policies
     * must accept identical registrations and reject conflicting ones atomically.
     * The default supports only an unchanged policy: capacity and expiration remain
     * provider-managed (for example LocalCacheStore or Spring CacheManager).
     */
    default void register(String cacheName, CacheOption options) {
        java.util.Objects.requireNonNull(cacheName, "cacheName");
        java.util.Objects.requireNonNull(options, "options");
        if (!getDefaultOption().equals(options)) {
            throw new UnsupportedOperationException(getClass().getSimpleName()
                    + " does not support entity cache options for '" + cacheName
                    + "'; configure the cache provider or use a policy-aware CacheStore");
        }
    }

    /**
     * Gets a value from the named cache.
     *
     * @param cacheName the cache name
     * @param key       the cache key
     * @return the cached value, or null if absent
     */
    Object get(String cacheName, Object key);

    /**
     * Puts a value into the named cache.
     *
     * @param cacheName the cache name
     * @param key       the cache key
     * @param value     the value to cache
     */
    void put(String cacheName, Object key, Object value);

    /**
     * Evicts a value from the named cache.
     *
     * @param cacheName the cache name
     * @param key       the cache key
     */
    void evict(String cacheName, Object key);
}
