package com.engine.engine_server.engine;

public enum EventType {
    RUN_STARTED,
    TASK_READY,
    TASK_CLAIMED,
    TASK_SUCCEEDED,
    TASK_FAILED,
    TASK_DEAD,
    TASK_SKIPPED,
    RUN_SUCCEEDED,
    RUN_FAILED
}
