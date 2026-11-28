package jforgame.orm.core;

/**
 * Database entity status
 */
public enum DbStatus {

    /**
     * No need to persist
     */
    NORMAL,
    /**
     * Save through MySQL upsert, without inferring whether the row exists.
     */
    SAVE,
    /**
     * Needs update
     */
    UPDATE,
    /**
     * Needs insert
     */
    INSERT,
    /**
     * Needs delete. Once an entity is deleted, it cannot be re-inserted into the database.
     */
    DELETE,

    /**
     * Deletion completed (or a pending insert was cancelled). Terminal state.
     */
    DELETED,

    ;
}
