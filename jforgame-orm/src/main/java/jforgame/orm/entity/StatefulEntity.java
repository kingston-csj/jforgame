package jforgame.orm.entity;

import jforgame.orm.core.DbStatus;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Database entity object with various db states.
 */
public abstract class StatefulEntity extends Stateful {

    /**
     * Current db status of the entity object - using AtomicReference instead of volatile.
     */
    protected AtomicReference<DbStatus> statusRef = new AtomicReference<>(DbStatus.NORMAL);

    @Override
    public final DbStatus getStatus() {
        return this.statusRef.get();
    }

    @Override
    public final boolean isNormal() {
        return this.statusRef.get() == DbStatus.NORMAL;
    }

    @Override
    public final boolean isNew() {
        return this.statusRef.get() == DbStatus.INSERT;
    }

    @Override
    public final boolean isModified() {
        return this.statusRef.get() == DbStatus.UPDATE;
    }

    @Override
    public final boolean isSoftDeleted() {
        return this.statusRef.get() == DbStatus.DELETE;
    }

    @Override
    public synchronized void markAsNew() {
        // A pending or completed deletion must not be resurrected.
        this.statusRef.updateAndGet(currentStatus ->
                currentStatus == DbStatus.DELETE || currentStatus == DbStatus.DELETED
                        ? currentStatus : DbStatus.INSERT);
    }

    @Override
    public final synchronized void markAsModified() {
        // Only NORMAL state can change to UPDATE
        this.statusRef.compareAndSet(DbStatus.NORMAL, DbStatus.UPDATE);
    }

    @Override
    public final synchronized void markAsSoftDeleted() {
        // The container decides whether an unclaimed INSERT can be cancelled.
        this.statusRef.updateAndGet(currentStatus ->
                currentStatus == DbStatus.DELETED ? currentStatus : DbStatus.DELETE);
    }

    /**
     * Schedule a save without testing row existence. Explicit operations and deletions survive.
     */
    public final synchronized void markForSave() {
        this.statusRef.compareAndSet(DbStatus.NORMAL, DbStatus.SAVE);
    }

}
