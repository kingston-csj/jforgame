package jforgame.demo.framework.db;

import jforgame.demo.framework.cache.JdbcDatabaseAccessor;
import jforgame.persist.container.PersistContainer;
import jforgame.persist.container.QueueContainer;
import jforgame.orm.core.OrmTemplate;
import jforgame.orm.entity.BaseEntity;
import jforgame.orm.entity.StatefulEntity;
import jforgame.persist.strategy.PersistOperation;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class DeletedEntityPersistenceTest {
    private Field templateField;
    private Object previousTemplate;
    private RecordingTemplate template;
    private Field workerField;
    private Object previousWorker;
    private PersistContainer worker;

    @Before
    public void setUp() throws Exception {
        templateField = DbUtils.class.getDeclaredField("userOrmTemplate");
        templateField.setAccessible(true);
        previousTemplate = templateField.get(null);
        template = new RecordingTemplate();
        templateField.set(null, template);
        workerField = AsyncEntityPersister.class.getDeclaredField("commonWorker");
        workerField.setAccessible(true);
        previousWorker = workerField.get(AsyncEntityPersister.getInstance());
        worker = new QueueContainer("delete-test", new OrmDbStrategy());
        workerField.set(AsyncEntityPersister.getInstance(), worker);
    }

    @After
    public void tearDown() throws Exception {
        template.releaseRetry.countDown();
        worker.shutdownGraceful();
        workerField.set(AsyncEntityPersister.getInstance(), previousWorker);
        templateField.set(null, previousTemplate);
    }

    @Test
    public void asyncStrategySkipsRepeatedSaveAndDelete() throws Exception {
        TestEntity entity = loadedEntity();
        OrmDbStrategy strategy = new OrmDbStrategy();
        entity.markAsSoftDeleted();
        persist(strategy, entity);
        assertTrue(entity.isDeleted());
        persist(strategy, entity);
        entity.markAsSoftDeleted();
        persist(strategy, entity);
        assertEquals(1, template.deletes);
        assertEquals(1, entity.afterCount);
    }

    @Test
    public void failedAsyncDeleteRemainsPendingAndCanRetry() throws Exception {
        TestEntity entity = loadedEntity();
        entity.markAsSoftDeleted();
        OrmDbStrategy strategy = new OrmDbStrategy();
        template.failDelete = true;
        assertThrows(SQLException.class, () -> persist(strategy, entity));
        assertTrue(entity.isSoftDeleted());
        assertEquals(0, entity.afterCount);
        template.failDelete = false;
        persist(strategy, entity);
        assertTrue(entity.isDeleted());
        assertEquals(2, template.deletes);
    }

    @Test
    public void jdbcAccessorCompletesDeletionAndSkipsFurtherOperations() throws Exception {
        TestEntity entity = loadedEntity();
        JdbcDatabaseAccessor accessor = new JdbcDatabaseAccessor();
        accessor.remove(entity);
        assertTrue(entity.deleted.await(5, TimeUnit.SECONDS));
        assertTrue(entity.isDeleted());
        accessor.saveOrUpdate(entity);
        accessor.remove(entity);
        worker.shutdownGraceful();
        assertEquals(1, template.deletes);
        assertEquals(1, entity.afterCount);
    }

    @Test
    public void failedJdbcDeleteIsRetriedAsDelete() throws Exception {
        TestEntity entity = loadedEntity();
        JdbcDatabaseAccessor accessor = new JdbcDatabaseAccessor();
        template.failFirstDelete = true;
        accessor.remove(entity);
        assertTrue(template.retryStarted.await(5, TimeUnit.SECONDS));
        assertTrue(entity.isSoftDeleted());
        assertEquals(0, entity.afterCount);
        template.releaseRetry.countDown();
        assertTrue(entity.deleted.await(5, TimeUnit.SECONDS));
        assertTrue(entity.isDeleted());
        accessor.saveOrUpdate(entity);
        worker.shutdownGraceful();
        assertEquals(2, template.deletes);
    }

    private static void persist(OrmDbStrategy strategy, BaseEntity<?> entity) throws Exception {
        PersistOperation operation = strategy.beforeSave(entity);
        strategy.doSave(entity, operation);
        strategy.afterSave(entity, operation, false);
    }

    private TestEntity loadedEntity() {
        TestEntity entity = new TestEntity();
        entity.afterLoad();
        return entity;
    }

    private static class TestEntity extends BaseEntity<Long> {
        private int afterCount;
        private final CountDownLatch deleted = new CountDownLatch(1);
        public Long getId() { return 1L; }
        protected void onAfterSave() {
            afterCount++;
            if (isDeleted()) { deleted.countDown(); }
        }
    }

    private static class RecordingTemplate extends OrmTemplate {
        private int deletes;
        private boolean failDelete;
        private boolean failFirstDelete;
        private final CountDownLatch retryStarted = new CountDownLatch(1);
        private final CountDownLatch releaseRetry = new CountDownLatch(1);

        RecordingTemplate() { super(null); }

        @Override
        public int executeDelete(StatefulEntity entity) throws SQLException {
            deletes++;
            if (failDelete || (failFirstDelete && deletes == 1)) {
                throw new SQLException("simulated failure");
            }
            if (failFirstDelete) {
                retryStarted.countDown();
                try {
                    if (!releaseRetry.await(5, TimeUnit.SECONDS)) {
                        throw new SQLException("Test did not release retry");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException(e);
                }
            }
            return 1;
        }

        @Override
        public int executeUpsert(StatefulEntity entity) {
            throw new AssertionError("Deleted entity must not be saved");
        }

        @Override
        public int executeInsert(StatefulEntity entity) {
            throw new AssertionError("Deleted entity must not be inserted");
        }

        @Override
        public int executeUpdate(StatefulEntity entity) {
            throw new AssertionError("Deleted entity must not be updated");
        }
    }
}
