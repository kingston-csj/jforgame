package jforgame.cache;

import com.googlecode.concurrentlinkedhashmap.ConcurrentLinkedHashMap;
import com.googlecode.concurrentlinkedhashmap.Weighers;

import java.lang.ref.SoftReference;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

class LruSoftCache<K, V> {

    private static final int SOFT_CAPACITY_FACTOR = 2;

    private final long expireAfterAccessMillis;
    private final long expireAfterWriteMillis;

    private final ConcurrentMap<K, SoftReference<V>> softMap;
    private final ConcurrentMap<K, Meta> metaMap;

    public LruSoftCache(int maxSize, long expireAfterAccessMillis, long expireAfterWriteMillis) {
        this.expireAfterAccessMillis = expireAfterAccessMillis;
        this.expireAfterWriteMillis = expireAfterWriteMillis;

        this.metaMap = new ConcurrentHashMap<>();

        this.softMap = new ConcurrentLinkedHashMap.Builder<K, SoftReference<V>>()
                .maximumWeightedCapacity((long) maxSize * SOFT_CAPACITY_FACTOR)
                .weigher(Weighers.singleton())
                .listener((key, ref) -> metaMap.remove(key))
                .build();
    }

    public V put(K k, V v) {
        if (v == null) {
            return null;
        }

        long now = System.currentTimeMillis();
        Meta newMeta = new Meta(now, now);
        SoftReference<V> newRef = new SoftReference<>(v);

        // 先写soft，再写meta，减少meta孤儿
        SoftReference<V> oldRef = softMap.put(k, newRef);
        metaMap.put(k, newMeta);

        return (oldRef != null) ? oldRef.get() : null;
    }

    public V get(K k) {
        SoftReference<V> ref = softMap.get(k);
        if (ref == null) {
            return null;
        }

        V val = ref.get();
        if (val == null) {
            // 懒删：两边一起清，避免soft残留壳
            softMap.remove(k, ref);
            metaMap.remove(k);
            return null;
        }

        Meta meta = metaMap.get(k);
        if (meta != null) {
            meta.lastAccess = System.currentTimeMillis();
        }
        return val;
    }

    public V remove(K k) {
        metaMap.remove(k);
        SoftReference<V> ref = softMap.remove(k);
        return (ref != null) ? ref.get() : null;
    }

    public void clear() {
        metaMap.clear();
        softMap.clear();
    }

    void cleanUpExpiredEntries() {
        long now = System.currentTimeMillis();

        metaMap.entrySet().removeIf(entry -> {
            K key = entry.getKey();
            Meta meta = entry.getValue();
            SoftReference<V> ref = softMap.get(key);

            // soft条目已经不存在，清理孤儿meta
            if (ref == null) {
                return true;
            }
            V val = ref.get();
            // 对象还活着，无论TTL，保留，不淘汰
            if (val != null) {
                return false;
            }

            // 对象已经被GC，才判断过期
            boolean accessExpired = expireAfterAccessMillis > 0 && now - meta.lastAccess > expireAfterAccessMillis;
            boolean writeExpired = expireAfterWriteMillis > 0 && now - meta.lastWrite > expireAfterWriteMillis;
            if (accessExpired || writeExpired) {
                softMap.remove(key, ref);
                return true;
            }
            // 对象GC了，但还没到过期时间，继续保留
            return false;
        });
    }

    private static class Meta {
        volatile long lastAccess;
        volatile long lastWrite;

        Meta(long lastAccess, long lastWrite) {
            this.lastAccess = lastAccess;
            this.lastWrite = lastWrite;
        }
    }
}
