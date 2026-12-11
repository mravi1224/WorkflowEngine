package com.engine.engine_server.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import com.engine.engine_server.engine.RunStatus;
import com.engine.engine_server.engine.TaskStatus;
import com.engine.engine_server.engine.EventType;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class PersistenceTest {

    @Autowired
    private WorkflowDefinitionRepository workflowDefinitionRepository;

    @Autowired
    private WorkflowRunRepository workflowRunRepository;

    @Autowired
    private TaskRunRepository taskRunRepository;

    @Autowired
    private TaskDependencyRepository taskDependencyRepository;

    @Autowired
    private TaskEventRepository taskEventRepository;

    @Autowired
    private SideEffectRepository sideEffectRepository;

    @Test
    void savesAndReadsPersistenceEntities() {
        WorkflowDefinitionEntity definition = new WorkflowDefinitionEntity();
        definition.setName("persistence-test");
        definition.setVersion(1);
        definition.setSpec(Map.of("name", "persistence-test"));
        workflowDefinitionRepository.saveAndFlush(definition);

        WorkflowRunEntity run = new WorkflowRunEntity();
        run.setDefinition(definition);
        run.setStatus(RunStatus.RUNNING);
        workflowRunRepository.saveAndFlush(run);

        TaskRunEntity task = new TaskRunEntity();
        task.setRun(run);
        task.setStepKey("step");
        task.setHandler("log");
        task.setInput(Map.of("message", "hello"));
        task.setStatus(TaskStatus.READY);
        taskRunRepository.saveAndFlush(task);

        TaskDependencyEntity dependency = new TaskDependencyEntity();
        dependency.setRun(run);
        dependency.setId(new TaskDependencyId(run.getId(), "payment", "stock"));
        taskDependencyRepository.saveAndFlush(dependency);

        TaskEventEntity event = new TaskEventEntity();
        event.setRunId(run.getId());
        event.setTaskId(task.getId());
        event.setType(EventType.TASK_CLAIMED);
        event.setPayload(Map.of("attempt", 1));
        taskEventRepository.saveAndFlush(event);

        SideEffectEntity sideEffect = new SideEffectEntity();
        sideEffect.setIdempotencyKey(task.getId().toString());
        sideEffect.setResult(Map.of("charged", true));
        sideEffectRepository.saveAndFlush(sideEffect);

        assertThat(workflowDefinitionRepository.findById(definition.getId())).isPresent();
        assertThat(workflowRunRepository.findById(run.getId())).isPresent();
        assertThat(taskRunRepository.findById(task.getId())).isPresent();
        assertThat(taskDependencyRepository.findById(dependency.getId())).isPresent();
        assertThat(taskEventRepository.findById(event.getId())).isPresent();
        assertThat(sideEffectRepository.findById(sideEffect.getIdempotencyKey())).isPresent();
    }
}
