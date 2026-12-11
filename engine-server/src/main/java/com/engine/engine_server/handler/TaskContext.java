package com.engine.engine_server.handler;

import java.util.UUID;

public record TaskContext(UUID taskId, UUID runId, String stepKey, int attempt) {
}
