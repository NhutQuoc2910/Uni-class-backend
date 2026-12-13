package vn.edu.uit.edulens.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
public class NotificationSchedulingConfig {
    @Bean(name = "taskScheduler")
    public ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("uniclass-business-");
        return scheduler;
    }

    @Bean
    public ThreadPoolTaskScheduler notificationIntentTaskScheduler() {
        return workerScheduler("uniclass-notification-intent-");
    }

    @Bean
    public ThreadPoolTaskScheduler deadlineReminderTaskScheduler() {
        return workerScheduler("uniclass-deadline-reminder-");
    }

    private ThreadPoolTaskScheduler workerScheduler(String threadNamePrefix) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix(threadNamePrefix);
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
