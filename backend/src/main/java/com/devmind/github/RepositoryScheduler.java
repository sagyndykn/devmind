package com.devmind.github;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration("repositorySchedulingConfiguration")
class RepositoryScheduler {
  @Bean
  ThreadPoolTaskScheduler repositoryScheduler() {
    var scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(2);
    scheduler.setThreadNamePrefix("repository-worker-");
    return scheduler;
  }
}
