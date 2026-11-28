package jforgame.cache;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Thread-safe policy registry shared by policy-aware stores. A policy is fixed by
 * registration or first cache creation, whichever happens first.
 */
public final class CacheOptionRegistry {

    private final CacheOption defaults;
    private final ConcurrentMap<String, CacheOption> options = new ConcurrentHashMap<>();

    public CacheOptionRegistry(CacheOption defaults) {
        this.defaults = Objects.requireNonNull(defaults, "defaults");
    }

    public CacheOption getDefaultOption() {
        return defaults;
    }

    public void register(String cacheName, CacheOption resolved) {
        Objects.requireNonNull(cacheName, "cacheName");
        Objects.requireNonNull(resolved, "options");
        if (resolved.cleanupIntervalSeconds != defaults.cleanupIntervalSeconds) {
            throw new IllegalArgumentException("cleanupIntervalSeconds is store-wide");
        }
        CacheOption existing = options.putIfAbsent(cacheName, resolved);
        if (existing != null && !existing.equals(resolved)) {
            throw new IllegalStateException("Conflicting cache options for '" + cacheName + "'");
        }
    }

    /** Resolves and freezes defaults when a cache is first created without registration. */
    public CacheOption forCache(String cacheName) {
        return options.computeIfAbsent(cacheName, name -> defaults);
    }
}
