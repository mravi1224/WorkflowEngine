package com.engine.engine_server.role;

import com.engine.engine_server.api.ApiExceptionHandler;
import com.engine.engine_server.api.WorkflowApiController;
import com.engine.engine_server.api.WorkflowService;
import com.engine.engine_server.engine.TaskExecutor;
import com.engine.engine_server.engine.WorkerIdentity;
import com.engine.engine_server.handler.HandlerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(
        properties = "engine.executor.enabled=false",
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("worker")
class WorkerRoleWiringTest {
    @Autowired
    ApplicationContext context;

    @Test
    void containsOnlyWorkerBeans() {
        context.getBean(TaskExecutor.class);
        context.getBean(WorkerIdentity.class);
        context.getBean(HandlerRegistry.class);
        assertThrows(NoSuchBeanDefinitionException.class,
                () -> context.getBean(WorkflowApiController.class));
        assertThrows(NoSuchBeanDefinitionException.class,
                () -> context.getBean(WorkflowService.class));
        assertThrows(NoSuchBeanDefinitionException.class,
                () -> context.getBean(ApiExceptionHandler.class));
    }
}
