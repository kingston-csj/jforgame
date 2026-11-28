package jforgame.cache;

import jforgame.commons.persist.Entity;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.Assert.*;

public class EntityCacheOptionTest {

    @Cached(maximumSize = 7, expireAfterWriteSeconds = -1)
    private static class CustomEntity implements Entity<Long> {
        public Long getId() { return 1L; }
    }

    @Cached
    private static class DefaultEntity implements Entity<Long> {
        public Long getId() { return 1L; }
    }

    @Cached(maximumSize = -1)
    private static class InvalidEntity implements Entity<Long> {
        public Long getId() { return 1L; }
    }

    @Cached(expireAfterWriteSeconds = 1)
    private static class ExpiringEntity implements Entity<Long> {
        public Long getId() { return 1L; }
    }

    private static final DatabaseAccessor DATABASE = new DatabaseAccessor() {
        public <E> E load(Class<E> type, Object id) { return null; }
        public void saveOrUpdate(Entity<?> entity) { }
        public void remove(Entity<?> entity) { }
    };

    @Test
    public void annotationInheritsCustomizedStoreDefaults() {
        CacheOption defaults = CacheOption.builder().setInitialCapacity(3).setMaximumSize(50)
                .setExpireAfterAccessSeconds(90).setExpireAfterWriteSeconds(120)
                .setCleanupIntervalSeconds(10).build();
        CacheOption resolved = defaults.resolve(CustomEntity.class.getAnnotation(Cached.class));
        assertEquals(3, resolved.initialCapacity);
        assertEquals(7, resolved.maximumSize);
        assertEquals(90, resolved.expireAfterAccessSeconds);
        assertEquals(-1, resolved.expireAfterWriteSeconds);
        assertEquals(10, resolved.cleanupIntervalSeconds);
        assertEquals(defaults, defaults.resolve(DefaultEntity.class.getAnnotation(Cached.class)));
        assertSame(defaults, defaults.resolve(null));
    }

    @Test
    public void constructorRegistersResolvedPolicyAndExplicitName() {
        CacheOption defaults = CacheOption.builder().setMaximumSize(50).build();
        CacheOptionRegistry registry = new CacheOptionRegistry(defaults);
        CacheStore store = new LocalCacheStoreAdapter(registry);
        BaseEntityCacheService<CustomEntity> service =
                new BaseEntityCacheService<>(CustomEntity.class, DATABASE, store, "custom-name");
        assertEquals(7, registry.forCache("custom-name").maximumSize);
        assertEquals("custom-name", service.getCacheName());
        CustomEntity entity = new CustomEntity();
        service.putEntity(entity);
        assertSame(entity, store.get("custom-name", 1L));
        assertSame(entity, service.getEntity(1L));
        service.removeEntity(entity);
        assertNull(store.get("custom-name", 1L));
        new BaseEntityCacheService<>(CustomEntity.class, DATABASE, store, "custom-name");
    }

    @Test
    public void conflictingAndLateRegistrationsAreRejectedWithoutLosingData() {
        try (LruSoftCacheStore store = new LruSoftCacheStore()) {
            new BaseEntityCacheService<>(CustomEntity.class, DATABASE, store);
            new BaseEntityCacheService<>(CustomEntity.class, DATABASE, store);
            store.put("already-used", 1L, "value");
            assertThrows(IllegalStateException.class, () ->
                    new BaseEntityCacheService<>(CustomEntity.class, DATABASE, store, "already-used"));
            assertEquals("value", store.get("already-used", 1L));
            assertThrows(IllegalStateException.class, () ->
                    new BaseEntityCacheService<>(DefaultEntity.class, DATABASE, store, "CustomEntity"));
        }
    }

    @Test
    public void unsupportedProvidersRejectOverridesButKeepDefaultBehavior() {
        CacheStore store = new LocalCacheStore();
        new BaseEntityCacheService<>(DefaultEntity.class, DATABASE, store);
        assertThrows(UnsupportedOperationException.class, () ->
                new BaseEntityCacheService<>(CustomEntity.class, DATABASE, store));
        assertThrows(IllegalArgumentException.class, () ->
                new BaseEntityCacheService<>(InvalidEntity.class, DATABASE, store));
    }

    @Test
    public void registeredExpirationIsAppliedByLruStore() throws Exception {
        CacheOption defaults = CacheOption.builder().setExpireAfterAccessSeconds(-1)
                .setExpireAfterWriteSeconds(-1).setCleanupIntervalSeconds(1).build();
        try (LruSoftCacheStore store = new LruSoftCacheStore(defaults)) {
            BaseEntityCacheService<ExpiringEntity> service =
                    new BaseEntityCacheService<>(ExpiringEntity.class, DATABASE, store);
            service.putEntity(new ExpiringEntity());
            store.put("unannotated", 1L, "retained");
            assertNotNull(service.getEntity(1L));
            // LRU expiration is enforced by a background scan, rather than on reads.
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (service.getEntity(1L) != null && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertNull(service.getEntity(1L));
            assertEquals("retained", store.get("unannotated", 1L));
        }
    }

    @Test
    public void concurrentRegistrationAndFirstUseAgreeOnOnePolicy() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CacheOption defaults = CacheOption.defaultCacheOption();
            CacheOption custom = defaults.resolve(CustomEntity.class.getAnnotation(Cached.class));
            for (int i = 0; i < 100; i++) {
                CacheOptionRegistry registry = new CacheOptionRegistry(defaults);
                CountDownLatch start = new CountDownLatch(1);
                Future<Boolean> registration = pool.submit(() -> {
                    start.await();
                    try {
                        registry.register("race", custom);
                        return true;
                    } catch (IllegalStateException expected) {
                        return false;
                    }
                });
                Future<CacheOption> creation = pool.submit(() -> {
                    start.await();
                    return registry.forCache("race");
                });
                start.countDown();
                assertEquals(registration.get() ? custom : defaults, creation.get());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static class LocalCacheStoreAdapter implements CacheStore {
        private final CacheOptionRegistry registry;
        private final LocalCacheStore delegate = new LocalCacheStore();
        LocalCacheStoreAdapter(CacheOptionRegistry registry) { this.registry = registry; }
        public CacheOption getDefaultOption() { return registry.getDefaultOption(); }
        public void register(String name, CacheOption options) { registry.register(name, options); }
        public Object get(String name, Object key) { return delegate.get(name, key); }
        public void put(String name, Object key, Object value) { delegate.put(name, key, value); }
        public void evict(String name, Object key) { delegate.evict(name, key); }
    }
}
