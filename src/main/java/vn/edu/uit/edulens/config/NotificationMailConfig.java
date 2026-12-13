package vn.edu.uit.edulens.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.notifications.email-enabled", havingValue = "true")
class NotificationMailConfig {
    @Bean
    ThreadPoolTaskScheduler notificationMailTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("uniclass-notification-mail-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
}
