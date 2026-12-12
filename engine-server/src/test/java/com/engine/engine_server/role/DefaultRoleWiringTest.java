package com.engine.engine_server.role;

import com.engine.engine_server.api.WorkflowApiController;
import com.engine.engine_server.api.WorkflowService;
import com.engine.engine_server.worker.TaskExecutor;
import com.engine.engine_server.worker.WorkerIdentity;
import com.engine.engine_server.handler.HandlerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

@SpringBootTest(properties = "engine.executor.enabled=false")
class DefaultRoleWiringTest {
    @Autowired
    ApplicationContext context;

    @Test
    void containsApiAndWorkerBeans() {
        context.getBean(WorkflowApiController.class);
        context.getBean(WorkflowService.class);
        context.getBean(TaskExecutor.class);
        context.getBean(WorkerIdentity.class);
        context.getBean(HandlerRegistry.class);
    }
}
