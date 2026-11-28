package jforgame.commons.persist.container;

import jforgame.commons.persist.Entity;
import jforgame.commons.persist.dlq.DeadLetter;
import jforgame.commons.persist.dlq.DeadLetterListener;
import jforgame.commons.persist.dlq.DeadLetterQueue;
import jforgame.commons.persist.strategy.PersistOperation;
import jforgame.commons.persist.strategy.SavingStrategy;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static jforgame.commons.persist.strategy.PersistOperation.*;
import static org.junit.Assert.*;

/** Controlled interleavings, with no sleeps or dependence on scheduler timing. */
public class PersistCoordinatorTest {
    @Test
    public void saveDuringSaveGetsItsOwnAcknowledgement() throws Exception {
        runDuringExecution(SAVE, SAVE, Arrays.asList(SAVE, SAVE));
    }

    @Test
    public void deleteDuringSaveExecutesAfterSave() throws Exception {
        runDuringExecution(SAVE, DELETE, Arrays.asList(SAVE, DELETE));
    }

    @Test
    public void unclaimedSaveThenDeleteMustExecuteDelete() {
        RecordingStrategy strategy = new RecordingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("save-delete", strategy, null, 0, true);
        TestEntity entity = new TestEntity(1, SAVE);
        try {
            coordinator.receive(entity);
            entity.operation = DELETE;
            coordinator.receive(entity);
            entity.operation = SAVE;
            assertThrows(IllegalStateException.class, () -> coordinator.receive(entity));
            coordinator.shutdown();
            assertEquals(Arrays.asList(DELETE), strategy.operations);
        } finally {
            coordinator.shutdown();
        }
    }

    @Test
    public void failedSaveIsRetriedBeforePendingDelete() throws Exception {
        BlockingStrategy strategy = new BlockingStrategy();
        strategy.failFirst = true;
        PersistCoordinator coordinator = new PersistCoordinator("save-retry", strategy, null, 0, false);
        TestEntity entity = new TestEntity(1, SAVE);
        try {
            coordinator.receive(entity);
            await(strategy.started);
            entity.operation = DELETE;
            coordinator.receive(entity);
            strategy.release.countDown();
            await(strategy.secondAcknowledgement);
            coordinator.shutdown();
            assertEquals(Arrays.asList(SAVE, SAVE, DELETE), strategy.operations);
            assertEquals(Arrays.asList(SAVE, DELETE), strategy.acknowledged);
        } finally {
            strategy.release.countDown();
            coordinator.shutdown();
        }
    }

    @Test
    public void updateDuringUpdateGetsItsOwnAcknowledgement() throws Exception {
        runDuringExecution(UPDATE, UPDATE, Arrays.asList(UPDATE, UPDATE));
    }

    @Test
    public void deleteDuringUpdateIsNotAcknowledgedAsAlreadyDeleted() throws Exception {
        runDuringExecution(UPDATE, DELETE, Arrays.asList(UPDATE, DELETE));
    }

    @Test
    public void insertDuringInsertBecomesUpdate() throws Exception {
        runDuringExecution(INSERT, INSERT, Arrays.asList(INSERT, UPDATE));
    }

    @Test
    public void deleteDuringInsertMustExecuteAfterInsert() throws Exception {
        runDuringExecution(INSERT, DELETE, Arrays.asList(INSERT, DELETE));
    }

    private void runDuringExecution(PersistOperation first, PersistOperation second,
                                    List<PersistOperation> expected) throws Exception {
        BlockingStrategy strategy = new BlockingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("interleaving", strategy, null, 0, false);
        TestEntity entity = new TestEntity(1, first);
        try {
            coordinator.receive(entity);
            await(strategy.started);
            entity.operation = second;
            coordinator.receive(entity);
            strategy.release.countDown();
            coordinator.shutdown();
            assertEquals(expected, strategy.operations);
            assertEquals(Arrays.asList(true, false), strategy.pendingAtAck);
            assertEquals(0, coordinator.size());
        } finally {
            strategy.release.countDown();
            coordinator.shutdown();
        }
    }

    @Test
    public void equalEntitiesCannotRemoveNewInstanceRequest() throws Exception {
        BlockingStrategy strategy = new BlockingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("instances", strategy, null, 0, false);
        TestEntity old = new TestEntity(1, UPDATE);
        TestEntity replacement = new TestEntity(1, DELETE);
        try {
            coordinator.receive(old);
            await(strategy.started);
            coordinator.receive(replacement);
            strategy.release.countDown();
            coordinator.shutdown();
            assertEquals(Arrays.asList(UPDATE, DELETE), strategy.operations);
            assertSame(old, strategy.entities.get(0));
            assertSame(replacement, strategy.entities.get(1));
        } finally {
            strategy.release.countDown();
            coordinator.shutdown();
        }
    }

    @Test
    public void onlyUnclaimedRequestsAreMerged() {
        RecordingStrategy strategy = new RecordingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("merge", strategy, null, 0, true);
        TestEntity entity = new TestEntity(1, INSERT);
        try {
            coordinator.receive(entity);
            entity.operation = UPDATE;
            coordinator.receive(entity);
            coordinator.shutdown();
            assertEquals(Arrays.asList(INSERT), strategy.operations);
        } finally {
            coordinator.shutdown();
        }
    }

    @Test
    public void unclaimedInsertThenDeleteCancelsWithoutSql() {
        RecordingStrategy strategy = new RecordingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("cancel", strategy, null, 0, true);
        TestEntity entity = new TestEntity(1, INSERT);
        try {
            coordinator.receive(entity);
            entity.operation = DELETE;
            coordinator.receive(entity);
            coordinator.shutdown();
            assertTrue(strategy.operations.isEmpty());
            assertEquals(Arrays.asList(DELETE), strategy.acknowledged);
            assertEquals(0, coordinator.size());
        } finally {
            coordinator.shutdown();
        }
    }

    @Test
    public void updateThenDeleteCoalescesAndCannotResurrect() {
        RecordingStrategy strategy = new RecordingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("terminal", strategy, null, 0, true);
        TestEntity entity = new TestEntity(1, UPDATE);
        try {
            coordinator.receive(entity);
            entity.operation = DELETE;
            coordinator.receive(entity);
            entity.operation = UPDATE;
            assertThrows(IllegalStateException.class, () -> coordinator.receive(entity));
            coordinator.shutdown();
            assertEquals(Arrays.asList(DELETE), strategy.operations);
        } finally {
            coordinator.shutdown();
        }
    }

    @Test
    public void failedInsertIsRetriedBeforePendingUpdate() throws Exception {
        BlockingStrategy strategy = new BlockingStrategy();
        strategy.failFirst = true;
        PersistCoordinator coordinator = new PersistCoordinator("retry", strategy, null, 0, false);
        TestEntity entity = new TestEntity(1, INSERT);
        try {
            coordinator.receive(entity);
            await(strategy.started);
            entity.operation = UPDATE;
            coordinator.receive(entity);
            strategy.release.countDown();
            await(strategy.secondAcknowledgement);
            coordinator.shutdown();
            assertEquals(Arrays.asList(INSERT, INSERT, UPDATE), strategy.operations);
            assertEquals(Arrays.asList(INSERT, UPDATE), strategy.acknowledged);
        } finally {
            strategy.release.countDown();
            coordinator.shutdown();
        }
    }

    @Test
    public void deadLetterRetainsFailedTaskAndPendingRequest() throws Exception {
        BlockingStrategy strategy = new BlockingStrategy();
        strategy.failFirst = true;
        DeadLetterQueue dlq = new DeadLetterQueue(1);
        CountDownLatch dead = new CountDownLatch(1);
        dlq.addListener(new DeadLetterListener() {
            @Override
            public void onDeadLetter(DeadLetter letter) { dead.countDown(); }
            @Override
            public void onDeadLetterReprocessed(DeadLetter letter, boolean success) { }
        });
        PersistCoordinator coordinator = new PersistCoordinator("dead", strategy, dlq, 0, false);
        TestEntity original = new TestEntity(1, INSERT);
        TestEntity replacement = new TestEntity(1, DELETE);
        try {
            coordinator.receive(original);
            await(strategy.started);
            coordinator.receive(replacement);
            strategy.release.countDown();
            await(dead);
            // Taking the coordinator monitor also waits for failure bookkeeping.
            assertEquals(1, coordinator.size());
            assertSame(original, dlq.getDeadLetters().get(0).getEntity());
            coordinator.receive(replacement);
            assertEquals(1, strategy.operations.size());
            assertTrue(dlq.reprocess(original.getKey(), (ignored, operation) -> fail("Must replay captured operation")));
            coordinator.shutdown();
            assertEquals(Arrays.asList(INSERT, INSERT, DELETE), strategy.operations);
            assertEquals(0, dlq.getDeadLetterCount());
            assertEquals(0, coordinator.size());
        } finally {
            strategy.release.countDown();
            coordinator.shutdown();
        }
    }

    @Test
    public void shutdownWaitsForInFlightAndFlushesPendingWithoutConcurrentSql() throws Exception {
        BlockingStrategy strategy = new BlockingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("shutdown", strategy, null, 0, false);
        TestEntity entity = new TestEntity(1, UPDATE);
        CountDownLatch stopped = new CountDownLatch(1);
        try {
            coordinator.receive(entity);
            await(strategy.started);
            coordinator.receive(entity);
            Thread shutdown = new Thread(() -> {
                coordinator.stopAccepting();
                stopped.countDown();
                coordinator.shutdown();
            });
            shutdown.start();
            await(stopped);
            coordinator.receive(new TestEntity(2, UPDATE));
            assertTrue(shutdown.isAlive());
            strategy.release.countDown();
            shutdown.join(5000);
            assertFalse(shutdown.isAlive());
            assertEquals(Arrays.asList(UPDATE, UPDATE), strategy.operations);
            assertEquals(1, strategy.maxConcurrent.get());
            assertEquals(0, coordinator.size());
        } finally {
            strategy.release.countDown();
            coordinator.shutdown();
        }
    }

    @Test
    public void shutdownRetainsFailedPrerequisiteAndDoesNotExecutePending() throws Exception {
        BlockingStrategy strategy = new BlockingStrategy();
        strategy.failAlways = true;
        PersistCoordinator coordinator = new PersistCoordinator("shutdown-failure", strategy, null, 0, false);
        TestEntity entity = new TestEntity(1, INSERT);
        try {
            coordinator.receive(entity);
            await(strategy.started);
            entity.operation = DELETE;
            coordinator.receive(entity);
            coordinator.stopAccepting();
            Thread shutdown = new Thread(coordinator::shutdown);
            shutdown.start();
            // Shutdown holds no I/O lock; release and let the final attempt fail.
            strategy.release.countDown();
            shutdown.join(5000);
            assertFalse(shutdown.isAlive());
            assertEquals(1, coordinator.size());
            assertTrue(strategy.operations.stream().allMatch(op -> op == INSERT));
        } finally {
            strategy.release.countDown();
            coordinator.shutdown();
        }
    }

    @Test
    public void cancelledDelayedSlotCannotConsumeItsReplacement() {
        RecordingStrategy strategy = new RecordingStrategy();
        PersistCoordinator coordinator = new PersistCoordinator("delay-cancel", strategy, null, 60000, false);
        TestEntity entity = new TestEntity(1, INSERT);
        try {
            coordinator.receive(entity);
            entity.operation = DELETE;
            coordinator.receive(entity);
            assertEquals(0, coordinator.size());
            coordinator.receive(new TestEntity(1, INSERT));
            coordinator.shutdown();
            assertEquals(Arrays.asList(INSERT), strategy.operations);
            assertEquals(0, coordinator.size());
        } finally {
            coordinator.shutdown();
        }
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertTrue("Timed out waiting for controlled interleaving", latch.await(5, TimeUnit.SECONDS));
    }

    private static final class TestEntity implements Entity<Integer> {
        private final Integer id;
        private volatile PersistOperation operation;
        private TestEntity(Integer id, PersistOperation operation) {
            this.id = id;
            this.operation = operation;
        }
        @Override
        public Integer getId() { return id; }
        @Override
        public boolean equals(Object other) {
            return other instanceof TestEntity && id.equals(((TestEntity) other).id);
        }
        @Override
        public int hashCode() { return id.hashCode(); }
    }

    private static class RecordingStrategy implements SavingStrategy {
        final List<PersistOperation> operations = new CopyOnWriteArrayList<>();
        final List<PersistOperation> acknowledged = new CopyOnWriteArrayList<>();
        final List<Boolean> pendingAtAck = new CopyOnWriteArrayList<>();
        final List<Entity<?>> entities = new CopyOnWriteArrayList<>();
        final CountDownLatch secondAcknowledgement = new CountDownLatch(2);
        @Override
        public PersistOperation beforeSave(Entity<?> entity) { return ((TestEntity) entity).operation; }
        @Override
        public void doSave(Entity<?> entity, PersistOperation operation) throws Exception {
            operations.add(operation);
            entities.add(entity);
        }
        @Override
        public void afterSave(Entity<?> entity, PersistOperation operation, boolean hasPending) {
            acknowledged.add(operation);
            pendingAtAck.add(hasPending);
            secondAcknowledgement.countDown();
        }
    }

    private static final class BlockingStrategy extends RecordingStrategy {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicInteger concurrent = new AtomicInteger();
        private final AtomicInteger maxConcurrent = new AtomicInteger();
        private volatile boolean failFirst;
        private volatile boolean failAlways;
        @Override
        public void doSave(Entity<?> entity, PersistOperation operation) throws Exception {
            int active = concurrent.incrementAndGet();
            maxConcurrent.accumulateAndGet(active, Math::max);
            try {
                super.doSave(entity, operation);
                if (operations.size() == 1) {
                    started.countDown();
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Test did not release I/O");
                    }
                    if (failFirst) {
                        throw new IllegalStateException("Simulated database failure");
                    }
                }
                if (failAlways) {
                    throw new IllegalStateException("Database remains unavailable");
                }
            } finally {
                concurrent.decrementAndGet();
            }
        }
    }
}
