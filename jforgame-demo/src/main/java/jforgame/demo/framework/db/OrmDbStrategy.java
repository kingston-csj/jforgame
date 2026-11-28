package jforgame.demo.framework.db;

import jforgame.commons.persist.Entity;
import jforgame.commons.persist.strategy.SavingStrategy;
import jforgame.commons.persist.strategy.PersistOperation;
import jforgame.orm.core.DbStatus;
import jforgame.orm.entity.BaseEntity;

/**
 * 异步保存策略
 */
public class OrmDbStrategy implements SavingStrategy {

    @Override
    public PersistOperation beforeSave(Entity<?> entity) {
        BaseEntity<?> baseEntity = (BaseEntity<?>) entity;
        synchronized (baseEntity) {
            baseEntity.beforeSave();
            switch (baseEntity.getStatus()) {
                case SAVE: return PersistOperation.SAVE;
                case INSERT: return PersistOperation.INSERT;
                case UPDATE: return PersistOperation.UPDATE;
                case DELETE: return PersistOperation.DELETE;
                default: return PersistOperation.NONE;
            }
        }
    }

    @Override
    public void doSave(Entity<?> entity, PersistOperation operation) throws Exception {
        BaseEntity<?> baseEntity = (BaseEntity<?>) entity;
        switch (operation) {
            case SAVE: DbUtils.executeUpsert(baseEntity); break;
            case INSERT: DbUtils.executePreparedInsert(baseEntity); break;
            case UPDATE: DbUtils.executePreparedUpdate(baseEntity); break;
            case DELETE: DbUtils.executeDelete(baseEntity); break;
            case NONE: break;
            default: throw new IllegalArgumentException("Unsupported operation: " + operation);
        }
    }

    @Override
    public void afterSave(Entity<?> entity, PersistOperation operation, boolean hasPending) {
        if (operation != PersistOperation.NONE) {
            ((BaseEntity<?>) entity).afterSave(DbStatus.valueOf(operation.name()), hasPending);
        }
    }
}
