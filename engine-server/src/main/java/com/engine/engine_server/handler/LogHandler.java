package com.engine.engine_server.handler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class LogHandler implements TaskHandler {
    private static final Logger log = LoggerFactory.getLogger(LogHandler.class);

    @Override
    public String name() {
        return "log";
    }

    @Override
    public Map<String, Object> execute(TaskContext context) {
        String message = "Run " + context.runId() + " task " + context.stepKey()
                + " attempt " + context.attempt();
        log.info(message);
        return Map.of("message", message);
    }
}
