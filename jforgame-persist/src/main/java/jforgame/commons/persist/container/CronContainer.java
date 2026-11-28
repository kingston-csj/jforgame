package jforgame.commons.persist.container;

import jforgame.commons.persist.Entity;
import jforgame.commons.persist.dlq.DeadLetterQueue;
import jforgame.commons.persist.strategy.SavingStrategy;
import org.quartz.CronScheduleBuilder;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.impl.StdSchedulerFactory;

import java.util.Properties;

/** Cron decides when keys become ready; persistence uses the shared task protocol. */
public class CronContainer extends BasePersistContainer {
    private static final String KEY_IN_SCHEDULER = "cronContainer";
    private final PersistCoordinator coordinator;
    private final Scheduler scheduler;

    public CronContainer(String name, String cronExpression, SavingStrategy savingStrategy) {
        this(name, cronExpression, savingStrategy, null);
    }

    public CronContainer(String name, String cronExpression, SavingStrategy savingStrategy, DeadLetterQueue deadLetterQueue) {
        // Validate before starting any background resource.
        CronScheduleBuilder schedule = CronScheduleBuilder.cronSchedule(cronExpression);
        this.name = name;
        this.savingStrategy = savingStrategy;
        this.deadLetterQueue = deadLetterQueue;
        coordinator = new PersistCoordinator(name, savingStrategy, deadLetterQueue, 0, true);
        Scheduler created = null;
        try {
            created = getStdSchedulerFactory(name).getScheduler();
            JobDetail job = JobBuilder.newJob(CronPersistJob.class).withIdentity("cronPersistJob", name).build();
            job.getJobDataMap().put(KEY_IN_SCHEDULER, this);
            Trigger trigger = TriggerBuilder.newTrigger().withIdentity("cronTrigger", name).withSchedule(schedule).build();
            created.scheduleJob(job, trigger);
            created.start();
            scheduler = created;
        } catch (SchedulerException e) {
            coordinator.shutdown();
            if (created != null) {
                try {
                    created.shutdown(true);
                } catch (SchedulerException cleanup) {
                    e.addSuppressed(cleanup);
                }
            }
            throw new IllegalStateException("Failed to initialize scheduler", e);
        }
    }

    private static StdSchedulerFactory getStdSchedulerFactory(String name) throws SchedulerException {
        Properties props = new Properties();
        props.put("org.quartz.scheduler.instanceName", "jforgame-cron-container-" + name);
        props.put("org.quartz.threadPool.class", "org.quartz.simpl.SimpleThreadPool");
        props.put("org.quartz.threadPool.threadCount", "1");
        props.put("org.quartz.threadPool.threadPriority", "5");
        props.put("org.quartz.jobStore.class", "org.quartz.simpl.RAMJobStore");
        StdSchedulerFactory factory = new StdSchedulerFactory();
        factory.initialize(props);
        return factory;
    }

    @Override
    public void receive(Entity<?> entity) {
        coordinator.receive(entity);
    }

    @Override
    protected void saveAllBeforeShutdown() {
        coordinator.stopAccepting();
        try {
            scheduler.shutdown(true);
        } catch (SchedulerException e) {
            logger.error("Failed to shutdown scheduler for CronContainer [{}]", name, e);
        } finally {
            coordinator.shutdown();
        }
    }

    @Override
    public int size() {
        return coordinator.size();
    }

    public DeadLetterQueue getDeadLetterQueue() {
        return deadLetterQueue;
    }

    // Quartz requires a public Job class with a public no-arg constructor.
    public static class CronPersistJob implements Job {
        @Override
        public void execute(JobExecutionContext context) {
            CronContainer container = (CronContainer) context.getMergedJobDataMap().get(KEY_IN_SCHEDULER);
            if (container != null) {
                container.coordinator.activate();
            }
        }
    }
}
