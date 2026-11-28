package jforgame.cache.spring;

import jforgame.cache.CacheOption;
import org.junit.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;

import static org.junit.Assert.*;

public class SpringCacheOptionTest {
    @Test
    public void providerManagedPoliciesAreExplicitAndDefaultOperationsStillWork() {
        SpringCacheStore store = new SpringCacheStore(new ConcurrentMapCacheManager());
        store.register("Player", store.getDefaultOption());
        store.put("Player", 1L, "value");
        assertEquals("value", store.get("Player", 1L));
        assertThrows(UnsupportedOperationException.class, () -> store.register("Player",
                CacheOption.builder().setMaximumSize(7).build()));
        store.evict("Player", 1L);
        assertNull(store.get("Player", 1L));
    }
}
