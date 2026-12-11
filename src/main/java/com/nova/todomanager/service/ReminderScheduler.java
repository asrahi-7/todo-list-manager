package com.nova.todomanager.service;

import com.nova.todomanager.model.ActivityAction;
import com.nova.todomanager.model.TaskStatus;
import com.nova.todomanager.model.TodoItem;
import com.nova.todomanager.repository.TodoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * Background reminder engine (multithreading).
 *
 * Every 30 seconds a scheduler thread ("reminder-*") wakes up,
 * finds tasks whose reminder moment has arrived, marks them
 * notified and writes a REMINDER_FIRED entry into the owner's
 * activity log. Completed tasks are skipped: finishing a task
 * silences its reminder. The scan runs on its own thread, fully
 * independent of user requests.
 */
@Service
public class ReminderScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReminderScheduler.class);

    // Reminder times are wall-clock times in the app's home zone.
    // The production server clock runs on UTC, so "now" must be
    // taken in Asia/Dhaka or reminders would fire six hours late.
    static final ZoneId APP_ZONE = ZoneId.of("Asia/Dhaka");

    private final TodoRepository todoRepository;
    private final ActivityService activityService;

    public ReminderScheduler(TodoRepository todoRepository, ActivityService activityService) {
        this.todoRepository = todoRepository;
        this.activityService = activityService;
    }

    // initialDelay lets SchemaFixRunner drop the old enum check
    // constraint on the production database before the first scan
    // can insert a REMINDER_FIRED row.
    @Scheduled(initialDelay = 15000, fixedRate = 30000)
    @Transactional
    public void scanDueReminders() {
        List<TodoItem> due = todoRepository
                .findByReminderAtLessThanEqualAndReminderNotifiedFalseAndStatusNot(
                        LocalDateTime.now(APP_ZONE), TaskStatus.COMPLETED);
        for (TodoItem item : due) {
            item.setReminderNotified(true);
            todoRepository.save(item);
            activityService.log(item.getOwner(), ActivityAction.REMINDER_FIRED,
                    "Reminder: " + item.getTitle());
            log.info("Reminder fired for task {} '{}' on thread {}",
                    item.getId(), item.getTitle(), Thread.currentThread().getName());
        }
    }
}
