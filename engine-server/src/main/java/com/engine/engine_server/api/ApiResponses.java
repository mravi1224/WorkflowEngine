package com.engine.engine_server.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ApiResponses {

    private ApiResponses() {
    }

    public record IdResponse(UUID id) {
    }

    public record RunSummaryResponse(
            UUID id,
            UUID definitionId,
            String status,
            Instant createdAt,
            Instant finishedAt) {
    }

    public record RunDetailsResponse(
            UUID id,
            UUID definitionId,
            String status,
            Instant createdAt,
            Instant finishedAt,
            List<TaskResponse> tasks) {
        public RunDetailsResponse {
            tasks = List.copyOf(tasks);
        }
    }

    public record TaskResponse(
            UUID id,
            String stepKey,
            String handler,
            String status,
            List<String> dependencies,
            int attempt,
            String lastError) {
        public TaskResponse {
            dependencies = List.copyOf(dependencies);
        }
    }
}
