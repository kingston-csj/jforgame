package jforgame.cache;

import jforgame.commons.util.TimeUtil;

import java.util.Objects;

/**
 * Cache configuration shared by the {@link CacheStore} implementations.
 *
 * <p>An immutable set of store defaults or resolved entity options. Entity-level
 * overrides are declared with {@link Cached} and resolved against store defaults.
 */
public class CacheOption {

    private final static int DEFAULT_INITIAL_CAPACITY = 512;
    private final static int DEFAULT_MAXIMUM_SIZE = 1024;
    private final static int DEFAULT_EXPIRE_AFTER_ACCESS_SECONDS = (int) (5 * TimeUtil.MILLIS_PER_HOUR / TimeUtil.MILLIS_PER_SECOND);
    private final static int DEFAULT_EXPIRE_AFTER_WRITE_SECONDS = (int) (5 * TimeUtil.MILLIS_PER_HOUR / TimeUtil.MILLIS_PER_SECOND);
    private final static int DEFAULT_CLEANUP_INTERVAL_SECONDS = 60;

    public final int initialCapacity;
    public final int maximumSize;

    /**
     * Maximum idle time in seconds before an entry is considered expired.
     * Zero uses the default value; a negative value means entries never expire.
     */
    public final int expireAfterAccessSeconds;

    /**
     * Maximum time in seconds after a write before an entry is considered expired.
     * Zero uses the default value; a negative value means entries never expire.
     */
    public final int expireAfterWriteSeconds;

    /**
     * Interval in seconds between background expiration scans.
     * Only used by local cache stores, which run the scan on a dedicated thread.
     */
    public final int cleanupIntervalSeconds;

    private CacheOption(int initialCapacity, int maximumSize, int expireAfterAccessSeconds,
                         int expireAfterWriteSeconds, int cleanupIntervalSeconds) {
        this.initialCapacity = initialCapacity;
        this.maximumSize = maximumSize;
        this.expireAfterAccessSeconds = expireAfterAccessSeconds;
        this.expireAfterWriteSeconds = expireAfterWriteSeconds;
        this.cleanupIntervalSeconds = cleanupIntervalSeconds;
    }

    /**
     * Merges annotation overrides with these defaults. Zero inherits this instance's
     * value; negative expiration values disable expiration. The scan interval is store-wide.
     */
    public CacheOption resolve(Cached cached) {
        if (cached == null) {
            return this;
        }
        if (cached.initialCapacity() < 0 || cached.maximumSize() < 0) {
            throw new IllegalArgumentException("Cached capacities must not be negative");
        }
        return new CacheOption(
                cached.initialCapacity() != 0 ? cached.initialCapacity() : initialCapacity,
                cached.maximumSize() != 0 ? cached.maximumSize() : maximumSize,
                cached.expireAfterAccessSeconds() != 0 ? cached.expireAfterAccessSeconds() : expireAfterAccessSeconds,
                cached.expireAfterWriteSeconds() != 0 ? cached.expireAfterWriteSeconds() : expireAfterWriteSeconds,
                cleanupIntervalSeconds);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof CacheOption)) {
            return false;
        }
        CacheOption other = (CacheOption) obj;
        return initialCapacity == other.initialCapacity && maximumSize == other.maximumSize
                && expireAfterAccessSeconds == other.expireAfterAccessSeconds
                && expireAfterWriteSeconds == other.expireAfterWriteSeconds
                && cleanupIntervalSeconds == other.cleanupIntervalSeconds;
    }

    @Override
    public int hashCode() {
        return Objects.hash(initialCapacity, maximumSize, expireAfterAccessSeconds,
                expireAfterWriteSeconds, cleanupIntervalSeconds);
    }

    public static CacheOption defaultCacheOption() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {

        private int initialCapacity;
        private int maximumSize;
        private int expireAfterAccessSeconds;
        private int expireAfterWriteSeconds;
        private int cleanupIntervalSeconds;

        private Builder() {

        }

        public Builder setInitialCapacity(int initialCapacity) {
            this.initialCapacity = initialCapacity;
            return this;
        }

        public Builder setMaximumSize(int maximumSize) {
            this.maximumSize = maximumSize;
            return this;
        }

        public Builder setExpireAfterAccessSeconds(int expireAfterAccessSeconds) {
            this.expireAfterAccessSeconds = expireAfterAccessSeconds;
            return this;
        }

        public Builder setExpireAfterWriteSeconds(int expireAfterWriteSeconds) {
            this.expireAfterWriteSeconds = expireAfterWriteSeconds;
            return this;
        }

        public Builder setCleanupIntervalSeconds(int cleanupIntervalSeconds) {
            this.cleanupIntervalSeconds = cleanupIntervalSeconds;
            return this;
        }

        public CacheOption build() {
            return new CacheOption(
                    initialCapacity > 0 ? initialCapacity : DEFAULT_INITIAL_CAPACITY,
                    maximumSize > 0 ? maximumSize : DEFAULT_MAXIMUM_SIZE,
                    expireAfterAccessSeconds != 0 ? expireAfterAccessSeconds : DEFAULT_EXPIRE_AFTER_ACCESS_SECONDS,
                    expireAfterWriteSeconds != 0 ? expireAfterWriteSeconds : DEFAULT_EXPIRE_AFTER_WRITE_SECONDS,
                    cleanupIntervalSeconds > 0 ? cleanupIntervalSeconds : DEFAULT_CLEANUP_INTERVAL_SECONDS);
        }
    }

}
