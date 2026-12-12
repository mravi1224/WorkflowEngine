package com.engine.engine_server.engine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;

@Component
@Profile("!api")
@ConditionalOnProperty(
        name = "engine.executor.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class TaskExecutionScheduler {
    private static final Logger log = LoggerFactory.getLogger(TaskExecutionScheduler.class);
    private final TaskExecutor taskExecutor;

    public TaskExecutionScheduler(TaskExecutor taskExecutor) {
        this.taskExecutor = taskExecutor;
    }

    @Scheduled(fixedDelayString = "${engine.executor.poll-millis:1000}")
    public void poll() {
        try {
            taskExecutor.drain(20);
        } catch (Exception exception) {
            log.error("Task execution loop failed", exception);
        }
    }
}
