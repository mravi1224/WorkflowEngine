package com.engine.engine_server.role;

import com.engine.engine_server.api.WorkflowApiController;
import com.engine.engine_server.api.WorkflowService;
import com.engine.engine_server.worker.TaskExecutionScheduler;
import com.engine.engine_server.worker.TaskExecutor;
import com.engine.engine_server.worker.WorkerIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = "engine.executor.enabled=false")
@ActiveProfiles("api")
class ApiRoleWiringTest {
    @Autowired
    ApplicationContext context;

    @Test
    void containsOnlyApiBeans() {
        context.getBean(WorkflowApiController.class);
        context.getBean(WorkflowService.class);
        assertThrows(NoSuchBeanDefinitionException.class,
                () -> context.getBean(TaskExecutor.class));
        assertThrows(NoSuchBeanDefinitionException.class,
                () -> context.getBean(TaskExecutionScheduler.class));
        assertThrows(NoSuchBeanDefinitionException.class,
                () -> context.getBean(WorkerIdentity.class));
    }
}
