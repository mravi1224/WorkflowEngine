package com.engine.engine_server.handler;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class SleepHandler implements TaskHandler {
    private final long sleepMillis;

    public SleepHandler(@Value("${engine.handlers.sleep-millis:2000}") long sleepMillis) {
        this.sleepMillis = sleepMillis;
    }

    @Override
    public String name() {
        return "sleep";
    }

    @Override
    public Map<String, Object> execute(TaskContext context) throws Exception {
        try {
            Thread.sleep(sleepMillis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw exception;
        }
        return Map.of("sleptMillis", sleepMillis);
    }
}
