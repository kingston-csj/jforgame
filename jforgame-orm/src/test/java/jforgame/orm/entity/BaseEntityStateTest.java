package jforgame.orm.entity;

import jforgame.orm.core.DbStatus;
import org.junit.Test;

import static org.junit.Assert.*;

public class BaseEntityStateTest {
    @Test
    public void explicitInsertAndUpdateRemainAvailable() {
        TestEntity entity = new TestEntity();
        entity.markAsNew();
        entity.beforeSave();
        assertEquals(DbStatus.INSERT, entity.getStatus());
        entity.afterSave(DbStatus.INSERT, false);
        entity.markAsModified();
        entity.beforeSave();
        assertEquals(DbStatus.UPDATE, entity.getStatus());
        entity.afterSave(DbStatus.UPDATE, false);
        assertTrue(entity.isNormal());
    }


    @Test
    public void newAndLoadedEntitiesBothUseSave() {
        TestEntity entity = new TestEntity();
        entity.beforeSave();
        assertEquals(DbStatus.SAVE, entity.getStatus());
        entity.afterSave();
        assertTrue(entity.isNormal());

        entity.afterLoad();
        entity.beforeSave();
        assertEquals(DbStatus.SAVE, entity.getStatus());
        entity.afterSave();
        assertTrue(entity.isNormal());
    }

    @Test
    public void successfulDeletionIsTerminal() {
        TestEntity entity = new TestEntity();
        entity.afterLoad();
        entity.markAsSoftDeleted();
        entity.beforeSave();
        assertTrue(entity.isSoftDeleted());
        entity.afterSave();

        assertTrue(entity.isDeleted());
        entity.markAsNew();
        entity.markAsModified();
        entity.markAsSoftDeleted();
        entity.markForSave();
        entity.beforeSave();
        entity.afterSave();
        assertEquals(DbStatus.DELETED, entity.getStatus());
        assertEquals(1, entity.beforeCount);
        assertEquals(1, entity.afterCount);
    }

    @Test
    public void pendingDeletionSurvivesPreparationForRetry() {
        TestEntity entity = new TestEntity();
        entity.afterLoad();
        entity.markAsSoftDeleted();
        entity.markAsNew();
        entity.beforeSave();
        entity.beforeSave();
        assertTrue(entity.isSoftDeleted());
    }

    @Test
    public void deletionIntentWaitsForAcknowledgement() {
        TestEntity entity = new TestEntity();
        entity.beforeSave();
        entity.markAsSoftDeleted();
        entity.beforeSave();
        assertTrue(entity.isSoftDeleted());
        entity.afterSave(DbStatus.DELETE, false);
        assertTrue(entity.isDeleted());
    }

    @Test
    public void saveAcknowledgementPreservesLaterDeleteIntent() {
        TestEntity entity = new TestEntity();
        entity.afterLoad();
        entity.beforeSave();
        assertEquals(DbStatus.SAVE, entity.getStatus());
        entity.markAsSoftDeleted();
        entity.afterSave(DbStatus.SAVE, true);
        assertTrue(entity.isSoftDeleted());
        entity.afterSave(DbStatus.DELETE, false);
        assertTrue(entity.isDeleted());
    }

    @Test
    public void saveDeletionWaitsForAcknowledgement() {
        TestEntity entity = new TestEntity();
        entity.beforeSave();
        assertEquals(DbStatus.SAVE, entity.getStatus());
        entity.markAsSoftDeleted();
        assertTrue(entity.isSoftDeleted());
        entity.afterSave(DbStatus.SAVE, true);
        assertTrue(entity.isSoftDeleted());
        entity.afterSave(DbStatus.DELETE, false);
        assertTrue(entity.isDeleted());
    }

    @Test
    public void laterSaveRemainsPendingAfterEarlierSaveAcknowledgement() {
        TestEntity entity = new TestEntity();
        entity.afterLoad();
        entity.beforeSave();
        entity.beforeSave();
        entity.afterSave(DbStatus.SAVE, true);
        assertEquals(DbStatus.SAVE, entity.getStatus());
        entity.afterSave(DbStatus.SAVE, false);
        assertTrue(entity.isNormal());
    }

    private static class TestEntity extends BaseEntity<Long> {
        private int beforeCount;
        private int afterCount;

        public Long getId() { return 1L; }

        protected void onBeforeSave() { beforeCount++; }

        protected void onAfterSave() { afterCount++; }
    }
}
