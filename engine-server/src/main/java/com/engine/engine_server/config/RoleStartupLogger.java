package com.engine.engine_server.config;

import com.engine.engine_server.engine.WorkerIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class RoleStartupLogger {
    private static final Logger log = LoggerFactory.getLogger(RoleStartupLogger.class);

    @Component
    @Profile("!worker")
    public static class ApiRoleStartupLogger {
        @EventListener(ApplicationReadyEvent.class)
        public void onReady() {
            log.info("API role started");
        }
    }

    @Component
    @Profile("!api")
    public static class WorkerRoleStartupLogger {
        private final WorkerIdentity workerIdentity;
        private final long pollMillis;

        public WorkerRoleStartupLogger(
                WorkerIdentity workerIdentity,
                @Value("${engine.executor.poll-millis:1000}") long pollMillis) {
            this.workerIdentity = workerIdentity;
            this.pollMillis = pollMillis;
        }

        @EventListener(ApplicationReadyEvent.class)
        public void onReady() {
            log.info("Worker {} started, polling every {} ms",
                    workerIdentity.id(), pollMillis);
        }
    }
}
