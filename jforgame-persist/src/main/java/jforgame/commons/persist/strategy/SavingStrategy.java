package jforgame.commons.persist.strategy;

import jforgame.commons.persist.Entity;

/**
 * Persistence strategy
 */
public interface SavingStrategy {

    /**
     * Run pre-save hooks and return the operation when a request is submitted.
     * Must be fast and perform no I/O. Retries reuse the captured operation
     * without calling this method again.
     */
    default PersistOperation beforeSave(Entity<?> entity) {
        return PersistOperation.SAVE;
    }


    /**
     * Execute the captured operation without acknowledging entity state.
     * Implementations may use JDBC, JPA, MyBatis, or another persistence mechanism.
     *
     * @param entity    entity object
     * @param operation operation captured at submission
     * @throws Exception persistence failure; the container retains the task for retry
     */
    void doSave(Entity<?> entity, PersistOperation operation) throws Exception;


    /**
     * Acknowledge the executed operation. Called inside submission coordination;
     * must be fast and perform no I/O. hasPending protects later submissions.
     * Also called with DELETE when a never-started INSERT is cancelled.
     */
    default void afterSave(Entity<?> entity, PersistOperation operation, boolean hasPending) {
    }
}
