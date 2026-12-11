package com.engine.engine_server.handler;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HandlerRegistryAndHandlerTests {

    @Test
    void logHandlerReturnsExpectedMessage() {
        UUID runId = UUID.randomUUID();
        LogHandler handler = new LogHandler();
        TaskContext context = new TaskContext(UUID.randomUUID(), runId, "stock", 1);

        assertEquals(
                "Run " + runId + " task stock attempt 1",
                handler.execute(context).get("message"));
    }

    @Test
    void sleepHandlerReturnsConfiguredMillis() throws Exception {
        SleepHandler handler = new SleepHandler(25);
        assertEquals(25L, handler.execute(new TaskContext(
                UUID.randomUUID(), UUID.randomUUID(), "payment", 1)).get("sleptMillis"));
    }

    @Test
    void registryFindsHandlersAndDuplicateNamesFail() {
        HandlerRegistry registry = new HandlerRegistry(List.of(new LogHandler(), new SleepHandler(1)));
        assertTrue(registry.contains("log"));
        assertTrue(registry.find("sleep").isPresent());
        assertEquals(2, registry.names().size());

        assertThrows(IllegalStateException.class, () ->
                new HandlerRegistry(List.of(new LogHandler(), new LogHandler())));
    }
}
