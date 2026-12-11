package com.engine.engine_server.handler;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class HandlerRegistry {
    private final Map<String, TaskHandler> handlers;

    public HandlerRegistry(List<TaskHandler> handlers) {
        Map<String, TaskHandler> map = new LinkedHashMap<>();
        for (TaskHandler handler : handlers) {
            if (map.putIfAbsent(handler.name(), handler) != null) {
                throw new IllegalStateException("Duplicate handler name: " + handler.name());
            }
        }
        this.handlers = Collections.unmodifiableMap(map);
    }

    public Optional<TaskHandler> find(String name) {
        return Optional.ofNullable(handlers.get(name));
    }

    public boolean contains(String name) {
        return handlers.containsKey(name);
    }

    public Set<String> names() {
        return handlers.keySet();
    }
}
