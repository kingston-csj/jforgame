package jforgame.demo.framework.db;

import jforgame.commons.persist.container.DelayContainer;
import jforgame.commons.persist.container.QueueContainer;
import jforgame.orm.core.DbStatus;
import jforgame.orm.core.OrmTemplate;
import jforgame.orm.entity.BaseEntity;
import jforgame.orm.entity.StatefulEntity;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class OrmDbStrategyConcurrencyTest {
    private Field templateField;
    private Object previousTemplate;
    private BlockingTemplate template;

    @Before
    public void setUp() throws Exception {
        templateField = DbUtils.class.getDeclaredField("userOrmTemplate");
        templateField.setAccessible(true);
        previousTemplate = templateField.get(null);
        template = new BlockingTemplate();
        templateField.set(null, template);
    }

    @After
    public void tearDown() throws Exception {
        template.release.countDown();
        templateField.set(null, previousTemplate);
    }

    @Test
    public void loadedSaveInProgressCannotConfirmLaterDelete() throws Exception {
        assertInFlightSequence(true, true, DbStatus.SAVE, DbStatus.DELETE);
    }

    @Test
    public void newSaveInProgressCannotCancelLaterDelete() throws Exception {
        assertInFlightSequence(false, true, DbStatus.SAVE, DbStatus.DELETE);
    }

    @Test
    public void saveDuringSaveGetsAnotherExecution() throws Exception {
        assertInFlightSequence(false, false, DbStatus.SAVE, DbStatus.SAVE);
    }

    @Test
    public void repeatedLoadedSaveGetsAnotherSqlExecution() throws Exception {
        assertInFlightSequence(true, false, DbStatus.SAVE, DbStatus.SAVE);
    }

    private void assertInFlightSequence(boolean loaded, boolean delete,
                                        DbStatus first, DbStatus second) throws Exception {
        TestEntity entity = new TestEntity();
        if (loaded) {
            entity.afterLoad();
        }
        QueueContainer container = new QueueContainer("orm-concurrency", new OrmDbStrategy());
        try {
            container.receive(entity);
            assertTrue(template.started.await(5, TimeUnit.SECONDS));
            if (delete) {
                entity.markAsSoftDeleted();
                assertTrue(entity.isSoftDeleted());
            }
            container.receive(entity);
            template.release.countDown();
            container.shutdownGraceful();
            assertEquals(Arrays.asList(first, second), template.operations);
            assertEquals(delete ? DbStatus.DELETED : DbStatus.NORMAL, entity.getStatus());
            assertEquals(0, container.size());
        } finally {
            template.release.countDown();
            container.shutdownGraceful();
        }
    }

    @Test
    public void unclaimedSaveThenDeleteStillExecutesDelete() {
        TestEntity entity = new TestEntity();
        DelayContainer container = new DelayContainer("orm-cancel", 60, new OrmDbStrategy());
        try {
            container.receive(entity);
            entity.markAsSoftDeleted();
            container.receive(entity);
            template.release.countDown();
            container.shutdownGraceful();
            assertEquals(Arrays.asList(DbStatus.DELETE), template.operations);
            assertTrue(entity.isDeleted());
            assertEquals(0, container.size());
        } finally {
            container.shutdownGraceful();
        }
    }

    private static final class TestEntity extends BaseEntity<Long> {
        @Override
        public Long getId() { return 1L; }
    }

    private static final class BlockingTemplate extends OrmTemplate {
        private final List<DbStatus> operations = new CopyOnWriteArrayList<>();
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private BlockingTemplate() { super(null); }
        private int execute(DbStatus operation) throws SQLException {
            operations.add(operation);
            if (operations.size() == 1) {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new SQLException("Test did not release I/O");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException(e);
                }
            }
            return 1;
        }
        @Override
        public int executeUpsert(StatefulEntity entity) throws SQLException { return execute(DbStatus.SAVE); }
        @Override
        public int executeInsert(StatefulEntity entity) throws SQLException { return execute(DbStatus.INSERT); }
        @Override
        public int executeUpdate(StatefulEntity entity) throws SQLException { return execute(DbStatus.UPDATE); }
        @Override
        public int executeDelete(StatefulEntity entity) throws SQLException { return execute(DbStatus.DELETE); }
    }
}
