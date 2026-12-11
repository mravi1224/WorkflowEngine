package com.engine.engine_server.handler;

import java.util.Map;

public interface TaskHandler {
    String name();
    Map<String, Object> execute(TaskContext context) throws Exception;
}
