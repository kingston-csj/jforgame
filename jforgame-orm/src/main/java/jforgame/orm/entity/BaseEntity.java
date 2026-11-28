package jforgame.orm.entity;

import jforgame.commons.persist.Entity;
import jforgame.orm.core.DbStatus;

import java.io.Serializable;

/**
 * Base entity class.
 * All entity classes that need to be persisted should inherit from this class.
 * Special attention to the following hook methods that must be properly integrated. The best way is to encapsulate them in the underlying layer, not guaranteed by business code.
 * 1. {@link #afterLoad()} Invokes the business initialization hook after loading.
 * 2. {@link #beforeSave()} Prepares a MySQL upsert unless an explicit operation is pending.
 * 3. {@link #afterSave()} After successful persistence, resets inserts/updates to normal and completes pending deletions.
 */
public abstract class BaseEntity<Id extends Comparable<Id> & Serializable> extends StatefulEntity
        implements Entity<Id> {

    /**
     * The primary key property of the entity. Cannot be a primitive type, can only be a wrapper type or String type.
     * entity id
     *
     * @return entity id
     */
    public abstract Id getId();

    /**
     * Hook after loading from database.
     * When an entity is loaded from the database, this method should be called.
     */
    public final void afterLoad() {
        onAfterLoad();
    }

    /**
     * Hook for subclass use after loading.
     */
    protected void onAfterLoad() {

    }

    /**
     * Before an entity is persisted, this method should be called.
     */
    public final synchronized void beforeSave() {
        if (isDeleted()) {
            return;
        }
        markForSave();
        this.onBeforeSave();
    }

    /**
     * Hook for subclass use before persisting.
     */
    protected void onBeforeSave() {
    }

    /**
     * Call only after successful persistence. Failed deletions must remain pending for retry.
     */
    public final synchronized void afterSave() {
        if (isDeleted()) {
            return;
        }
        afterSave(getStatus(), false);
    }

    /**
     * Confirm the operation actually executed. Later DELETE intent must survive
     * a SAVE/INSERT/UPDATE acknowledgement.
     */
    public final synchronized void afterSave(DbStatus executed, boolean hasPending) {
        if (executed != DbStatus.SAVE && executed != DbStatus.INSERT
                && executed != DbStatus.UPDATE && executed != DbStatus.DELETE) {
            return;
        }
        this.statusRef.updateAndGet(currentStatus -> {
            if (executed == DbStatus.DELETE) {
                return DbStatus.DELETED;
            }
            if (currentStatus == DbStatus.DELETE || currentStatus == DbStatus.DELETED) {
                return currentStatus;
            }
            return hasPending ? currentStatus : DbStatus.NORMAL;
        });
        onAfterSave();
    }

    /**
     * Hook for subclass use after persisting.
     */
    protected void onAfterSave() {

    }

    @Override
    public int hashCode() {
        Id id = getId();
        return id != null ? id.hashCode() : System.identityHashCode(this);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null) {
            return false;
        }
        if (getClass() != obj.getClass()) {
            return false;
        }
        BaseEntity other = (BaseEntity) obj;
        Id id = getId();
        Object otherId = other.getId();
        if (id == null || otherId == null) {
            return false;
        }
        return id.equals(otherId);
    }

}
