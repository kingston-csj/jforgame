package jforgame.commons.persist.container;

import jforgame.commons.persist.Entity;
import jforgame.commons.persist.dlq.DeadLetterQueue;
import jforgame.commons.persist.strategy.SavingStrategy;

/** Immediate asynchronous persistence, serialized by entity key. */
public class QueueContainer extends BasePersistContainer {
    private final PersistCoordinator coordinator;

    public QueueContainer(String name, SavingStrategy savingStrategy) {
        this(name, savingStrategy, null);
    }

    public QueueContainer(String name, SavingStrategy savingStrategy, DeadLetterQueue deadLetterQueue) {
        this.name = name;
        this.savingStrategy = savingStrategy;
        this.deadLetterQueue = deadLetterQueue;
        coordinator = new PersistCoordinator(name, savingStrategy, deadLetterQueue, 0, false);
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

    @Override
    public String toString() {
        return String.format("QueueContainer{name='%s', pendingKeys=%d}", name, size());
    }
}
