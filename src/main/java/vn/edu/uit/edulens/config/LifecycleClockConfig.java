package vn.edu.uit.edulens.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class LifecycleClockConfig {
    @Bean
    Clock lifecycleClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnProperty(name = "app.lifecycle.scheduler-enabled", havingValue = "true", matchIfMissing = true)
    ThreadPoolTaskScheduler semesterLifecycleTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("uniclass-semester-lifecycle-");
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }

}
