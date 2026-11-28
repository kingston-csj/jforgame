package jforgame.commons.persist.container;

import jforgame.commons.persist.Entity;
import jforgame.commons.persist.dlq.DeadLetterQueue;
import jforgame.commons.persist.strategy.SavingStrategy;
import java.util.concurrent.TimeUnit;

/** Delayed persistence. Waiting keys retain the first submission's deadline. */
public class DelayContainer extends BasePersistContainer {
    private final PersistCoordinator coordinator;
    private final int delaySeconds;

    public DelayContainer(String name, int delaySeconds, SavingStrategy savingStrategy) {
        this(name, delaySeconds, savingStrategy, null);
    }

    public DelayContainer(String name, int delaySeconds, SavingStrategy savingStrategy, DeadLetterQueue deadLetterQueue) {
        if (delaySeconds < 0) {
            throw new IllegalArgumentException("delaySeconds must not be negative");
        }
        this.name = name;
        this.savingStrategy = savingStrategy;
        this.deadLetterQueue = deadLetterQueue;
        this.delaySeconds = delaySeconds;
        coordinator = new PersistCoordinator(name, savingStrategy, deadLetterQueue,
                TimeUnit.SECONDS.toMillis(delaySeconds), false);
    }

    @Override
    public void receive(Entity<?> entity) {
        coordinator.receive(entity);
    }

    @Override
    protected void saveAllBeforeShutdown() {
        coordinator.shutdown();
    }

    @Override
    public int size() {
        return coordinator.size();
    }

    /** Stop and flush this container; other delay containers are unaffected. */
    public void shutdownScheduler() {
        shutdownGraceful();
    }

    @Override
    public String toString() {
        return String.format("DelayContainer{name='%s', delaySeconds=%d, pendingKeys=%d}", name, delaySeconds, size());
    }
}
