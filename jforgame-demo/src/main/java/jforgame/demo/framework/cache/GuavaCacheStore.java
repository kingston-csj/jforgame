package jforgame.demo.framework.cache;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import jforgame.cache.CacheOption;
import jforgame.cache.CacheOptionRegistry;
import jforgame.cache.CacheStore;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;

/**
 * 基于 Guava Cache 的命名缓存实现，每个实体类型使用独立的缓存。
 * 具体的容量与过期时间通过实体注解注册，未指定的参数继承 Store 的默认配置，
 * 因此不同实体可以拥有独立的缓存策略。
 */
public final class GuavaCacheStore implements CacheStore {

    private final CacheOptionRegistry options;

    private final ConcurrentMap<String, Cache<Object, Object>> caches = new ConcurrentHashMap<>();

    public GuavaCacheStore() {
        this(CacheOption.defaultCacheOption());
    }

    public GuavaCacheStore(CacheOption options) {
        this.options = new CacheOptionRegistry(options);
    }

    @Override
    public CacheOption getDefaultOption() {
        return options.getDefaultOption();
    }

    @Override
    public void register(String cacheName, CacheOption resolved) {
        options.register(cacheName, resolved);
    }

    @Override
    public Object get(String cacheName, Object key) {
        Cache<Object, Object> cache = caches.get(cacheName);
        return cache == null ? null : cache.getIfPresent(key);
    }

    @Override
    public void put(String cacheName, Object key, Object value) {
        caches.computeIfAbsent(cacheName, this::createCache).put(key, value);
    }

    @Override
    public void evict(String cacheName, Object key) {
        Cache<Object, Object> cache = caches.get(cacheName);
        if (cache != null) {
            cache.invalidate(key);
        }
    }

    private Cache<Object, Object> createCache(String cacheName) {
        CacheOption cacheOptions = options.forCache(cacheName);
        CacheBuilder<Object, Object> builder = CacheBuilder.newBuilder()
                .initialCapacity(cacheOptions.initialCapacity)
                .maximumSize(cacheOptions.maximumSize);
        if (cacheOptions.expireAfterAccessSeconds > 0) {
            builder.expireAfterAccess(cacheOptions.expireAfterAccessSeconds, TimeUnit.SECONDS);
        }
        if (cacheOptions.expireAfterWriteSeconds > 0) {
            builder.expireAfterWrite(cacheOptions.expireAfterWriteSeconds, TimeUnit.SECONDS);
        }
        return builder.build();
    }
}
