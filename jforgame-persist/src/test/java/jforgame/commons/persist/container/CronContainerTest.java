package jforgame.commons.persist.container;

import jforgame.persist.Entity;
import jforgame.persist.container.CronContainer;
import jforgame.persist.strategy.SavingStrategy;
import jforgame.persist.strategy.PersistOperation;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;

import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * Unit tests for {@link CronContainer}
 */
public class CronContainerTest {

    private CronContainer container;
    private TestSavingStrategy savingStrategy;

    @Before
    public void setUp() {
        savingStrategy = new TestSavingStrategy();
        // Cron expression: run every second
        container = new CronContainer("test-cron", "0 * * * * ?", savingStrategy);
    }

    @After
    public void tearDown() {
        if (container != null) {
            container.shutdownGraceful();
        }
    }

    @Test
    public void testReceiveEntity() throws Exception {
        TestEntity entity = new TestEntity(1, "test");
        container.receive(entity);
        assertEquals(1, container.size());
        JobDataMap data = new JobDataMap();
        data.put("cronContainer", container);
        JobExecutionContext context = (JobExecutionContext) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{JobExecutionContext.class},
                (proxy, method, args) -> method.getName().equals("getMergedJobDataMap") ? data : null);
        new CronContainer.CronPersistJob().execute(context);
        assertTrue(savingStrategy.saved.await(5, TimeUnit.SECONDS));
    }

    @Test
    public void testSize() {
        assertEquals(0, container.size());
        container.receive(new TestEntity(1, "test"));
        assertEquals(1, container.size());
    }

    @Test
    public void testShutdown() {
        container.receive(new TestEntity(1, "test"));
        container.shutdownGraceful();
        // After shutdown, size may still be 0 or may have been flushed
    }

    // Test implementation classes
    private static class TestEntity implements Entity<Integer> {
        private final Integer id;

        TestEntity(Integer id, String name) {
            this.id = id;
        }

        @Override
        public Integer getId() {
            return id;
        }
    }

    private static class TestSavingStrategy implements SavingStrategy {
        private final CountDownLatch saved = new CountDownLatch(1);
        @Override
        public void doSave(Entity<?> entity, PersistOperation operation) throws Exception {
            saved.countDown();
        }
    }
}
