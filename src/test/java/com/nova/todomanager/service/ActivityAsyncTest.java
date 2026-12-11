package com.nova.todomanager.service;

import com.nova.todomanager.config.ThreadingConfig;
import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.ActivityLog;
import com.nova.todomanager.model.AppUser;
import com.nova.todomanager.model.Role;
import com.nova.todomanager.repository.ActivityRepository;
import com.nova.todomanager.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Multithreading tests: the activity pool really runs on its own threads. */
class ActivityAsyncTest {

    @Test
    void activityExecutorRunsWorkOnActivityThreads() throws Exception {
        ThreadPoolTaskExecutor executor =
                (ThreadPoolTaskExecutor) new ThreadingConfig().activityExecutor();
        try {
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<String> threadName = new AtomicReference<>();
            executor.execute(() -> {
                threadName.set(Thread.currentThread().getName());
                done.countDown();
            });
            assertTrue(done.await(5, TimeUnit.SECONDS), "pool task did not finish");
            assertTrue(threadName.get().startsWith("activity-"),
                    "expected an activity-* thread but got " + threadName.get());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void schedulerPoolUsesReminderThreads() {
        var scheduler = new ThreadingConfig().taskScheduler();
        assertEquals("reminder-",
                ((org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler) scheduler)
                        .getThreadNamePrefix());
    }

    @Test
    void asyncLogDelegatesThroughSelfAndSaves() {
        ActivityRepository activityRepository = mock(ActivityRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        AppUser actor = new AppUser("rahi", "hash", "Rahi", Role.USER);
        setId(actor, 7L);
        when(userRepository.findById(7L)).thenReturn(Optional.of(actor));

        // Self provider returns the instance itself: without a Spring
        // proxy @Async is inert, which is exactly what lets this test
        // verify the delegation + save logic synchronously.
        ActivityServiceImpl[] holder = new ActivityServiceImpl[1];
        ObjectProvider<ActivityServiceImpl> self = new ObjectProvider<>() {
            @Override public ActivityServiceImpl getObject(Object... args) { return holder[0]; }
            @Override public ActivityServiceImpl getObject() { return holder[0]; }
            @Override public ActivityServiceImpl getIfAvailable() { return holder[0]; }
            @Override public ActivityServiceImpl getIfUnique() { return holder[0]; }
        };
        holder[0] = new ActivityServiceImpl(activityRepository, userRepository, self, true);

        holder[0].log(actor, ActivityAction.REMINDER_FIRED, "Reminder: Test");

        verify(activityRepository).save(any(ActivityLog.class));
    }

    @Test
    void syncConstructorWritesInline() {
        ActivityRepository activityRepository = mock(ActivityRepository.class);
        ActivityServiceImpl service = new ActivityServiceImpl(activityRepository);
        AppUser actor = new AppUser("rahi", "hash", "Rahi", Role.USER);
        setId(actor, 7L);

        service.log(actor, ActivityAction.TASK_CREATED, "Created task 'X'");

        verify(activityRepository).save(any(ActivityLog.class));
    }

    private void setId(Object entity, Long id) {
        try {
            var field = com.nova.todomanager.model.BaseEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
