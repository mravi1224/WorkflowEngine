package com.engine.engine_server;

import com.engine.engine_server.worker.WorkerIdentity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoleWiringTest {
    @Test
    void workerIdentityHasExpectedShapeAndUniqueIds() {
        WorkerIdentity first = new WorkerIdentity();
        WorkerIdentity second = new WorkerIdentity();
        assertTrue(first.id().matches(
                "^[A-Za-z0-9._-]+-[0-9]+-[0-9a-f]{6}$"));
        assertNotEquals(first.id(), second.id());
    }
}
