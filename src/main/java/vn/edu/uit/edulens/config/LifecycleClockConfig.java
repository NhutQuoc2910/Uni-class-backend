package vn.edu.uit.edulens.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class LifecycleClockConfig {
    @Bean
    Clock lifecycleClock() {
        return Clock.systemUTC();
    }
}
