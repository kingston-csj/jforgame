package jforgame.demo.framework.cache;

import jforgame.cache.BaseEntityCacheService;
import jforgame.cache.CacheOption;
import jforgame.cache.Cached;
import jforgame.cache.DatabaseAccessor;
import jforgame.persist.Entity;
import org.junit.Test;

import static org.junit.Assert.*;

import java.io.Serializable;

public class GuavaCacheOptionTest {
    @Cached(maximumSize = 1)
    private static class SmallEntity implements Entity<Long> {
        private final long id;
        SmallEntity(long id) { this.id = id; }
        public Long getId() { return id; }
    }

    @Test
    public void annotationControlsCapacityAndRegistrationDoesNotReplaceCache() {
        GuavaCacheStore store = new GuavaCacheStore(CacheOption.builder().setMaximumSize(10).build());
        DatabaseAccessor database = new DatabaseAccessor() {
            public <E> E load(Class<E> type, Serializable id) { return null; }
            public void saveOrUpdate(Entity<?> entity) { }
            public void remove(Entity<?> entity) { }
        };
        BaseEntityCacheService<SmallEntity> service =
                new BaseEntityCacheService<>(SmallEntity.class, database, store);
        service.putEntity(new SmallEntity(1L));
        service.putEntity(new SmallEntity(2L));
        assertNull(service.getEntity(1L));
        assertNotNull(service.getEntity(2L));
        new BaseEntityCacheService<>(SmallEntity.class, database, store);
        assertNotNull(service.getEntity(2L));
        store.put("already-used", 1L, "retained");
        assertThrows(IllegalStateException.class, () ->
                new BaseEntityCacheService<>(SmallEntity.class, database, store, "already-used"));
        assertEquals("retained", store.get("already-used", 1L));
    }
}
