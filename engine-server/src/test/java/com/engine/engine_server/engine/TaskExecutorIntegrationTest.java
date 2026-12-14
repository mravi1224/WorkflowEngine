package com.engine.engine_server.engine;

import com.engine.engine_server.api.WorkflowService;
import com.engine.engine_server.handler.TaskContext;
import com.engine.engine_server.handler.TaskHandler;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.worker.TaskClaimRepository.ClaimedTask;
import com.engine.engine_server.worker.TaskExecutor;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowRunEntity;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = "engine.handlers.sleep-millis=50")
@Import(TaskExecutorIntegrationTest.FailHandlerConfig.class)
class TaskExecutorIntegrationTest {

    @Autowired private TaskExecutor taskExecutor;
    @Autowired private WorkflowService workflowService;
    @Autowired private TaskRunRepository taskRunRepository;
    @Autowired private WorkflowRunRepository runRepository;
    @Autowired private TaskEventRepository eventRepository;

    @BeforeEach
    void drainLeftoverReadyTasks() {
        while (taskExecutor.executeNextTask()) {
        }
    }

    @Test
    void orderWorkflowPromotesEmailAfterBothParents() {
        UUID runId = createRun("order-" + UUID.randomUUID(), List.of(
                new WorkflowStep("stock", "log"),
                new WorkflowStep("payment", "sleep"),
                new WorkflowStep("email", "log", List.of("stock", "payment"))));

        assertThat(taskExecutor.executeNextTask()).isTrue();
        List<TaskRunEntity> afterOne = tasks(runId);
        assertThat(afterOne).filteredOn(task -> task.getStepKey().equals("email"))
                .singleElement().extracting(TaskRunEntity::getStatus)
                .isEqualTo(TaskStatus.PENDING);
        assertThat(run(runId).getStatus()).isEqualTo(RunStatus.RUNNING);

        assertThat(taskExecutor.executeNextTask()).isTrue();
        assertThat(tasks(runId)).filteredOn(task -> task.getStepKey().equals("email"))
                .singleElement().extracting(TaskRunEntity::getStatus)
                .isEqualTo(TaskStatus.READY);

        assertThat(taskExecutor.executeNextTask()).isTrue();
        assertThat(taskExecutor.executeNextTask()).isFalse();
        assertThat(tasks(runId)).allMatch(task -> task.getStatus() == TaskStatus.SUCCEEDED);
        assertThat(run(runId).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run(runId).getFinishedAt()).isNotNull();

        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId))
                .extracting(event -> event.getType())
                .contains(EventType.RUN_STARTED, EventType.TASK_READY,
                        EventType.TASK_CLAIMED, EventType.TASK_SUCCEEDED,
                        EventType.RUN_SUCCEEDED);
    }

    @Test
    void independentTasksFinishInTwoExecutions() {
        UUID runId = createRun("independent-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log"),
                new WorkflowStep("b", "log")));

        assertThat(taskExecutor.executeNextTask()).isTrue();
        assertThat(taskExecutor.executeNextTask()).isTrue();
        assertThat(taskExecutor.executeNextTask()).isFalse();
        assertThat(tasks(runId)).allMatch(task -> task.getStatus() == TaskStatus.SUCCEEDED);
        assertThat(run(runId).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
    }

    @Test
    void failureMarksDeadSkipsChildrenAndFailsRun() {
        UUID runId = createRun("failure-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log"),
                new WorkflowStep("b", "fail", List.of("a"), 1),
                new WorkflowStep("c", "log", List.of("b"))));

        assertThat(taskExecutor.executeNextTask()).isTrue();
        assertThat(taskExecutor.executeNextTask()).isTrue();

        assertThat(tasks(runId)).filteredOn(task -> task.getStepKey().equals("b"))
                .singleElement().satisfies(task -> {
                    assertThat(task.getStatus()).isEqualTo(TaskStatus.DEAD);
                    assertThat(task.getLastError()).contains("clear failure");
                });
        assertThat(tasks(runId)).filteredOn(task -> task.getStepKey().equals("c"))
                .singleElement().extracting(TaskRunEntity::getStatus)
                .isEqualTo(TaskStatus.SKIPPED);
        assertThat(run(runId).getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId))
                .extracting(event -> event.getType())
                .contains(EventType.TASK_FAILED, EventType.TASK_DEAD,
                        EventType.TASK_SKIPPED, EventType.RUN_FAILED);
    }

    @Test
    void staleSuccessIsIgnoredAndOwnedSuccessCompletes() {
        UUID runId = createRun("late-" + UUID.randomUUID(),
                List.of(new WorkflowStep("a", "log")));
        ClaimedTask claimed = taskExecutor.claimNext();
        assertThat(claimed).isNotNull();

        ClaimedTask stale = new ClaimedTask(
                claimed.taskId(), claimed.runId(), claimed.stepKey(), claimed.handler(),
                claimed.attempt() + 1, claimed.leaseOwner());
        assertThat(taskExecutor.completeSuccess(stale, Map.of("late", true))).isFalse();

        assertThat(task(claimed.taskId()).getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId))
                .filteredOn(event -> event.getType() == EventType.TASK_SUCCEEDED)
                .isEmpty();

        assertThat(taskExecutor.completeSuccess(claimed, Map.of("late", false))).isTrue();
        assertThat(task(claimed.taskId()).getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
    }

    private UUID createRun(String name, List<WorkflowStep> steps) {
        UUID definitionId = workflowService.createDefinition(
                new WorkflowDefinition(name, steps));
        return workflowService.createRun(definitionId);
    }

    private List<TaskRunEntity> tasks(UUID runId) {
        return taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(runId);
    }

    private TaskRunEntity task(UUID taskId) {
        return taskRunRepository.findById(taskId).orElseThrow();
    }

    private WorkflowRunEntity run(UUID runId) {
        return runRepository.findById(runId).orElseThrow();
    }

    @TestConfiguration
    static class FailHandlerConfig {
        @Bean
        TaskHandler failHandler() {
            return new TaskHandler() {
                @Override
                public String name() {
                    return "fail";
                }

                @Override
                public Map<String, Object> execute(TaskContext context) {
                    throw new IllegalStateException("clear failure");
                }
            };
        }
    }
}
