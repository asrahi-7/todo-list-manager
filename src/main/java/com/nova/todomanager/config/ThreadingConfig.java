package com.nova.todomanager.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.Executor;

/**
 * Multithreading setup (OOP course outcome CO1).
 *
 * Two dedicated thread pools run beside the web server's request
 * threads:
 *  - "reminder-*" threads: the TaskScheduler that runs the
 *    ReminderScheduler scan every 30 seconds.
 *  - "activity-*" threads: the ThreadPoolTaskExecutor that writes
 *    activity-log rows asynchronously, so a user request never
 *    waits for its audit entry to be saved.
 */
@Configuration
@EnableScheduling
@EnableAsync
public class ThreadingConfig {

    /** Scheduler pool for @Scheduled jobs (reminder scans). */
    @Bean
    public TaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("reminder-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(10);
        return scheduler;
    }

    /** Worker pool for asynchronous activity-log writes. */
    @Bean("activityExecutor")
    public Executor activityExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("activity-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }
}
