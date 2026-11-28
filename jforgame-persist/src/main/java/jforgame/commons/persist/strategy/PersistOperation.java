package jforgame.commons.persist.strategy;

/**
 * Operation captured at submission, independently of the mutable entity.
 */
public enum PersistOperation {
    /**
     * Skip this submission.
     */
    NONE,
    /**
     * Save using the strategy's persistence mechanism; no database dialect is implied.
     */
    SAVE,
    INSERT,
    UPDATE,
    DELETE,
}
