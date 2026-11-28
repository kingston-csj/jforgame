package jforgame.commons.persist.container;

import jforgame.commons.persist.Entity;
import jforgame.commons.persist.dlq.DeadLetterQueue;
import jforgame.commons.persist.strategy.PersistOperation;
import jforgame.commons.persist.strategy.SavingStrategy;
import jforgame.commons.thread.NamedThreadFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;

/** Shared scheduling protocol. The monitor protects metadata, never database I/O. */
final class PersistCoordinator {
    private static final Logger LOGGER = LoggerFactory.getLogger(PersistCoordinator.class);
    private final Map<String, PersistSlot> slots = new HashMap<>();
    private final DelayQueue<ReadyKey> readyKeys = new DelayQueue<>();
    private final String name;
    private final SavingStrategy strategy;
    private final DeadLetterQueue deadLetters;
    private final long delayMillis;
    private final boolean cron;
    private final Thread worker;
    private boolean accepting = true;
    private boolean closing;
    private long lastErrorLog;

    PersistCoordinator(String name, SavingStrategy strategy, DeadLetterQueue deadLetters,
                       long delayMillis, boolean cron) {
        this.name = name;
        this.strategy = Objects.requireNonNull(strategy, "savingStrategy");
        this.deadLetters = deadLetters;
        this.delayMillis = delayMillis;
        this.cron = cron;
        worker = new NamedThreadFactory("jforgame-persist-" + name).newThread(this::run);
        worker.start();
    }

    synchronized void receive(Entity<?> entity) {
        if (!accepting || entity == null) {
            return;
        }
        String key = entity.getKey();
        if (!slots.containsKey(key) && deadLetters != null && deadLetters.isDead(key)) {
            deadLetters.updateDeadEntity(key, entity);
            return;
        }
        PersistOperation operation = Objects.requireNonNull(strategy.beforeSave(entity), "operation");
        if (operation == PersistOperation.NONE) {
            return;
        }
        PersistSlot slot = slots.computeIfAbsent(key, ignored -> new PersistSlot());
        // Explicit removal/reset of a dead letter releases the retry barrier on the next submission.
        if (slot.dead && deadLetters != null && !deadLetters.isDead(key)) {
            slot.dead = false;
        }
        // A retained failed INSERT is still a prerequisite, even between retries.
        if (slot.inFlight != null) {
            PersistOperation running = slot.inFlight.operation;
            if (running == PersistOperation.DELETE && operation != PersistOperation.DELETE) {
                throw new IllegalStateException("Cannot resurrect deleted key: " + key);
            }
            if (running == PersistOperation.INSERT && operation == PersistOperation.INSERT) {
                operation = PersistOperation.UPDATE;
            } else if ((running == PersistOperation.UPDATE || running == PersistOperation.SAVE)
                    && operation == PersistOperation.INSERT) {
                throw new IllegalStateException("Cannot insert over an existing lifecycle: " + key);
            }
        }
        PersistTask incoming = new PersistTask(key, entity, operation);
        slot.pending = merge(slot.pending, incoming);
        if (slot.pending == null && slot.inFlight == null) {
            slots.remove(key);
        } else if (!cron) {
            schedule(key, slot, delayMillis);
        }
    }

    private PersistTask merge(PersistTask previous, PersistTask incoming) {
        if (previous == null) {
            return incoming;
        }
        PersistOperation old = previous.operation;
        PersistOperation next = incoming.operation;
        if (old == PersistOperation.DELETE && next != PersistOperation.DELETE) {
            throw new IllegalStateException("Cannot resurrect deleted key: " + incoming.key);
        }
        if ((old == PersistOperation.UPDATE || old == PersistOperation.SAVE) && next == PersistOperation.INSERT) {
            throw new IllegalStateException("Cannot insert over an existing lifecycle: " + incoming.key);
        }
        if (old == PersistOperation.INSERT && next == PersistOperation.DELETE) {
            strategy.afterSave(previous.entity, PersistOperation.DELETE, false);
            if (previous.entity != incoming.entity) {
                strategy.afterSave(incoming.entity, PersistOperation.DELETE, false);
            }
            return null;
        }
        if (old == PersistOperation.INSERT && (next == PersistOperation.UPDATE || next == PersistOperation.SAVE)) {
            return new PersistTask(incoming.key, incoming.entity, PersistOperation.INSERT);
        }
        return incoming;
    }

    synchronized void activate() {
        if (closing) {
            return;
        }
        slots.forEach((key, slot) -> schedule(key, slot, 0));
    }

    private void schedule(String key, PersistSlot slot, long delay) {
        if (!slot.executing && !slot.queued && !slot.dead
                && (slot.inFlight != null || slot.pending != null)) {
            slot.queued = true;
            readyKeys.offer(new ReadyKey(key, slot, delay));
        }
    }

    private synchronized PersistTask claim(ReadyKey ready) {
        PersistSlot slot = slots.get(ready.key);
        if (slot != ready.slot) {
            return null;
        }
        slot.queued = false;
        if (slot.executing || slot.dead) {
            return null;
        }
        if (slot.inFlight == null) {
            slot.inFlight = slot.pending;
            slot.pending = null;
        }
        if (slot.inFlight == null) {
            slots.remove(ready.key);
            return null;
        }
        slot.executing = true;
        return slot.inFlight;
    }

    private void run() {
        try {
            while (true) {
                synchronized (this) {
                    if (closing && readyKeys.isEmpty()
                            && slots.values().stream().noneMatch(slot -> slot.executing)) {
                        return;
                    }
                }
                ReadyKey ready = readyKeys.poll(100, TimeUnit.MILLISECONDS);
                if (ready != null) {
                    PersistTask task = claim(ready);
                    if (task != null) {
                        execute(task, false);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Persistence worker interrupted: {}", name);
        }
    }

    private boolean execute(PersistTask task, boolean replay) {
        Exception failure = null;
        try {
            strategy.doSave(task.entity, task.operation);
        } catch (Exception e) {
            failure = e;
        }
        synchronized (this) {
            PersistSlot slot = slots.get(task.key);
            if (slot == null || slot.inFlight != task) {
                return false;
            }
            if (failure == null) {
                // Callback failure must not leave the slot permanently executing.
                try {
                    strategy.afterSave(task.entity, task.operation, slot.pending != null);
                } catch (Exception e) {
                    failure = e;
                }
            }
            slot.executing = false;
            if (failure == null) {
                slot.inFlight = null;
                slot.dead = false;
                if (deadLetters != null) {
                    deadLetters.onSaveSuccess(task.key);
                }
                if (slot.pending == null) {
                    slots.remove(task.key);
                } else if (closing || !cron) {
                    schedule(task.key, slot, closing ? 0 : delayMillis);
                }
                return true;
            }
            if (!replay && deadLetters != null) {
                // Replay always retains this exact task and the slot's subsequent pending request.
                slot.dead = deadLetters.onSaveFailure(task.key, task.entity, failure, () -> {
                    if (!replay(task.key)) {
                        throw new IllegalStateException("Task replay failed: " + task.key);
                    }
                });
            }
            if (!replay && !closing && !cron) {
                schedule(task.key, slot, Math.max(10, delayMillis));
            }
            long now = System.currentTimeMillis();
            if (now - lastErrorLog >= 5000) {
                lastErrorLog = now;
                LOGGER.error("Persistence failed, container: {}, key: {}, operation: {}",
                        name, task.key, task.operation, failure);
            }
            return false;
        }
    }

    private boolean replay(String key) {
        PersistTask task;
        synchronized (this) {
            PersistSlot slot = slots.get(key);
            if (closing || slot == null || !slot.dead || slot.executing) {
                return false;
            }
            slot.executing = true;
            task = slot.inFlight;
        }
        return execute(task, true);
    }

    synchronized int size() {
        return slots.size();
    }

    synchronized void stopAccepting() {
        accepting = false;
    }

    void shutdown() {
        synchronized (this) {
            accepting = false;
            if (!closing) {
                closing = true;
                readyKeys.clear();
                slots.forEach((key, slot) -> {
                    slot.queued = false;
                    schedule(key, slot, 0);
                });
            }
        }
        if (Thread.currentThread() != worker) {
            try {
                worker.join(TimeUnit.SECONDS.toMillis(30));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (this) {
            if (!slots.isEmpty()) {
                LOGGER.warn("Container {} stopped with {} retained persistence slots", name, slots.size());
            }
        }
    }

    private static final class PersistTask {
        private final String key;
        private final Entity<?> entity;
        private final PersistOperation operation;

        private PersistTask(String key, Entity<?> entity, PersistOperation operation) {
            this.key = key;
            this.entity = entity;
            this.operation = operation;
        }
    }

    private static final class PersistSlot {
        private PersistTask inFlight;
        private PersistTask pending;
        private boolean queued;
        private boolean executing;
        private boolean dead;
    }

    private static final class ReadyKey implements Delayed {
        private final String key;
        private final PersistSlot slot;
        private final long due;

        private ReadyKey(String key, PersistSlot slot, long delayMillis) {
            this.key = key;
            this.slot = slot;
            due = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMillis);
        }

        @Override
        public long getDelay(TimeUnit unit) {
            return unit.convert(due - System.nanoTime(), TimeUnit.NANOSECONDS);
        }

        @Override
        public int compareTo(Delayed other) {
            return Long.compare(due, ((ReadyKey) other).due);
        }
    }
}
