package jforgame.cache;

import com.googlecode.concurrentlinkedhashmap.ConcurrentLinkedHashMap;
import com.googlecode.concurrentlinkedhashmap.Weighers;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.SoftReference;
import java.util.Map;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.function.LongSupplier;

class LruSoftCache<K, V> {

    private static final int SOFT_CAPACITY_FACTOR = 2;

    private final int hardMaxSize;
    private final long expireAfterAccessMillis;
    private final long expireAfterWriteMillis;
    private final LongSupplier clock;

    /** 一级：强引用 LRU 热点缓存 */
    private final ConcurrentLinkedHashMap<K, HardEntry<V>> hardCache;
    /** 二级：软引用下沉池 */
    private final ConcurrentMap<K, SoftEntry<V>> softMap;
    private final ReferenceQueue<V> collected = new ReferenceQueue<>();

    public LruSoftCache(int hardMaxSize, long expireAfterAccessMillis, long expireAfterWriteMillis) {
        this(hardMaxSize, expireAfterAccessMillis, expireAfterWriteMillis, System::currentTimeMillis);
    }

    LruSoftCache(int hardMaxSize, long expireAfterAccessMillis, long expireAfterWriteMillis, LongSupplier clock) {
        this.hardMaxSize = hardMaxSize;
        this.expireAfterAccessMillis = expireAfterAccessMillis;
        this.expireAfterWriteMillis = expireAfterWriteMillis;
        this.clock = clock;
        this.softMap = new ConcurrentLinkedHashMap.Builder<K, SoftEntry<V>>()
                .maximumWeightedCapacity((long) hardMaxSize * SOFT_CAPACITY_FACTOR)
                .weigher(Weighers.singleton())
                .build();

        // 并发读也可能执行库的驱逐回调。由持锁的写入操作按 LRU 顺序主动下沉。
        this.hardCache = new ConcurrentLinkedHashMap.Builder<K, HardEntry<V>>()
                .maximumWeightedCapacity(Long.MAX_VALUE)
                .weigher(Weighers.singleton())
                .build();
    }

    public synchronized V put(K k, V v) {
        if (v == null || hardMaxSize == 0) {
            return null;
        }
        SoftEntry<V> oldSoft = softMap.remove(k);
        V oldSoftValue = oldSoft == null ? null : oldSoft.get();
        long now = clock.getAsLong();
        HardEntry<V> oldHard = putHard(k, new HardEntry<>(v, new Meta(now)), now);
        return oldHard == null ? oldSoftValue : liveHardValue(oldHard, now);
    }

    public V get(K k) {
        HardEntry<V> entry = hardCache.get(k);
        if (entry != null && (expireAfterAccessMillis <= 0 || entry.meta.tryRecordAccess(clock.getAsLong()))) {
            return entry.value;
        }

        synchronized (this) {
            // 等待锁期间，其他线程可能已经写入或晋升了该条目。
            entry = hardCache.get(k);
            long now = clock.getAsLong();
            if (entry != null) {
                recordAccess(entry.meta, now);
                return entry.value;
            }
            SoftEntry<V> soft = softMap.get(k);
            V value = soft == null ? null : soft.get();
            if (value == null) {
                if (soft != null) {
                    softMap.remove(k, soft);
                }
                return null;
            }
            recordAccess(soft.meta, now);
            // 写入时间随条目迁移。已超过强引用层写入期限的活对象继续留在软引用层。
            if (!isHardWriteExpired(soft.meta, now)) {
                softMap.remove(k, soft);
                putHard(k, new HardEntry<>(value, soft.meta), now);
            }
            return value;
        }
    }

    /** 在实例锁内调用，确保下沉完成后再插入新条目。 */
    private HardEntry<V> putHard(K key, HardEntry<V> entry, long now) {
        if (hardCache.size() == hardMaxSize && !hardCache.containsKey(key)) {
            evictOldest(now);
        }
        return hardCache.put(key, entry);
    }

    private void evictOldest(long now) {
        // 快照每次只处理一批内部写入记录，可能暂时包含已经删除的条目。
        for (;;) {
            for (Map.Entry<K, HardEntry<V>> oldest : hardCache.ascendingMapWithLimit(1).entrySet()) {
                HardEntry<V> entry = oldest.getValue();
                if (hardCache.remove(oldest.getKey(), entry)) {
                    if (!expireHard(entry.meta, now)) {
                        // 即使关闭定时扫描，持续下沉也不会让回收队列无限积压。
                        markCollected(collected.poll());
                        softMap.put(oldest.getKey(), new SoftEntry<>(entry.value, entry.meta, collected));
                    }
                    return;
                }
            }
        }
    }

    private boolean hasExpiration() {
        return expireAfterAccessMillis > 0 || expireAfterWriteMillis > 0;
    }

    private boolean expireHard(Meta meta, long now) {
        return isHardWriteExpired(meta, now)
                || (expireAfterAccessMillis > 0 && meta.expireAfterAccess(now, expireAfterAccessMillis));
    }

    private boolean isHardWriteExpired(Meta meta, long now) {
        return expireAfterWriteMillis > 0 && now - meta.lastWrite >= expireAfterWriteMillis;
    }

    private V liveHardValue(HardEntry<V> entry, long now) {
        return expireHard(entry.meta, now) ? null : entry.value;
    }

    private void recordAccess(Meta meta, long now) {
        if (expireAfterAccessMillis > 0) {
            meta.tryRecordAccess(now);
        }
    }

    public synchronized V remove(K k) {
        HardEntry<V> hard = hardCache.remove(k);
        SoftEntry<V> soft = softMap.remove(k);
        return hard != null ? liveHardValue(hard, clock.getAsLong()) : (soft == null ? null : soft.get());
    }

    public synchronized void clear() {
        softMap.clear();
        drainCollected();
        hardCache.clear();
    }

    /** 定时清理过期的强引用条目，以及值已被 GC 且已过期的软引用条目。 */
    void cleanUpExpiredEntries() {
        if (!hasExpiration()) {
            return;
        }
        long now = clock.getAsLong();
        for (Map.Entry<K, HardEntry<V>> entry : hardCache.entrySet()) {
            HardEntry<V> hard = entry.getValue();
            if (isExpired(hard.meta, now)) {
                synchronized (this) {
                    if (hardCache.getQuietly(entry.getKey()) == hard && expireHard(hard.meta, now)) {
                        hardCache.remove(entry.getKey());
                    }
                }
            }
        }
        // 扫描时不调用 SoftReference.get()，避免刷新存活对象的 JVM 访问时间戳。
        drainCollected();
        for (Map.Entry<K, SoftEntry<V>> entry : softMap.entrySet()) {
            SoftEntry<V> soft = entry.getValue();
            if (soft.cleared && isExpired(soft.meta, now)) {
                softMap.remove(entry.getKey(), soft);
            }
        }
    }

    private boolean isExpired(Meta meta, long now) {
        return isHardWriteExpired(meta, now) || meta.isAccessExpired(now, expireAfterAccessMillis);
    }

    private void drainCollected() {
        Reference<? extends V> ref;
        while ((ref = collected.poll()) != null) {
            markCollected(ref);
        }
    }

    private void markCollected(Reference<? extends V> ref) {
        if (ref != null) {
            // 回收可能早于 TTL，标记在原引用上，避免误删同 key 的新值。
            ((SoftEntry<?>) ref).cleared = true;
        }
    }

    private static class HardEntry<V> {
        final V value;
        final Meta meta;

        HardEntry(V value, Meta meta) {
            this.value = value;
            this.meta = meta;
        }
    }

    private static class SoftEntry<V> extends SoftReference<V> {
        final Meta meta;
        volatile boolean cleared;

        SoftEntry(V value, Meta meta, ReferenceQueue<V> queue) {
            super(value, queue);
            this.meta = meta;
        }

        @Override
        public void clear() {
            // 显式 clear() 不会自动入队。
            super.clear();
            cleared = true;
        }
    }

    private static class Meta {
        private static final long EXPIRED = Long.MIN_VALUE;
        private static final AtomicLongFieldUpdater<Meta> LAST_ACCESS =
                AtomicLongFieldUpdater.newUpdater(Meta.class, "lastAccess");

        volatile long lastAccess;
        final long lastWrite;

        Meta(long now) {
            this.lastAccess = now;
            this.lastWrite = now;
        }

        boolean tryRecordAccess(long now) {
            for (;;) {
                long previous = lastAccess;
                if (previous == EXPIRED) {
                    return false;
                }
                if (now <= previous || LAST_ACCESS.compareAndSet(this, previous, now)) {
                    return true;
                }
            }
        }

        boolean isAccessExpired(long now, long ttl) {
            return isAccessExpired(lastAccess, now, ttl);
        }

        boolean expireAfterAccess(long now, long ttl) {
            // 与并发热点读竞争同一个时间戳，避免清理刚刚续期的条目。
            for (;;) {
                long previous = lastAccess;
                if (previous == EXPIRED) {
                    return true;
                }
                if (!isAccessExpired(previous, now, ttl)) {
                    return false;
                }
                if (LAST_ACCESS.compareAndSet(this, previous, EXPIRED)) {
                    return true;
                }
            }
        }

        private static boolean isAccessExpired(long lastAccess, long now, long ttl) {
            return lastAccess == EXPIRED || (ttl > 0 && now - lastAccess >= ttl);
        }
    }
}
