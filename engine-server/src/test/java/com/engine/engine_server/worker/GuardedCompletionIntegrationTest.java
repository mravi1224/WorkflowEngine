package com.engine.engine_server.worker;

import com.engine.engine_server.api.WorkflowService;
import com.engine.engine_server.engine.EventType;
import com.engine.engine_server.engine.RunStatus;
import com.engine.engine_server.engine.TaskStatus;
import com.engine.engine_server.engine.WorkflowDefinition;
import com.engine.engine_server.engine.WorkflowStep;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import com.engine.engine_server.worker.TaskClaimRepository.ClaimedTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "engine.executor.enabled=false")
@TestPropertySource(properties = "engine.handlers.sleep-millis=50")
class GuardedCompletionIntegrationTest {
    @Autowired private TaskExecutor taskExecutor;
    @Autowired private WorkflowService workflowService;
    @Autowired private TaskRunRepository taskRunRepository;
    @Autowired private WorkflowRunRepository runRepository;
    @Autowired private TaskEventRepository eventRepository;
    @Autowired private NamedParameterJdbcTemplate jdbcTemplate;

    @BeforeEach
    void drainLeftoverReadyTasks() {
        while (taskExecutor.executeNextTask("guard-cleanup")) {
        }
    }

    @Test
    void wrongAttemptAndWrongOwnerAreRejectedAndOwnerCanComplete() {
        UUID runId = createRun("guard-a-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log")));
        ClaimedTask a = taskExecutor.claimNext("worker-a");

        jdbcTemplate.update("update task_run set attempt = 2, lease_owner = 'worker-b' where id = :id",
                Map.of("id", a.taskId()));
        assertThat(taskExecutor.completeSuccess(a, Map.of("bad", true))).isFalse();
        assertThat(task(a.taskId()).getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(successEvents(runId)).isZero();

        jdbcTemplate.update("update task_run set attempt = :attempt, lease_owner = :owner where id = :id",
                Map.of("attempt", a.attempt(), "owner", a.leaseOwner(), "id", a.taskId()));
        assertThat(taskExecutor.completeSuccess(a, Map.of("ok", true))).isTrue();
        assertThat(task(a.taskId()).getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
    }

    @Test
    void sameAttemptWrongOwnerIsRejected() {
        UUID runId = createRun("guard-owner-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log")));
        ClaimedTask a = taskExecutor.claimNext("worker-a");
        jdbcTemplate.update("update task_run set lease_owner = 'worker-b' where id = :id",
                Map.of("id", a.taskId()));
        assertThat(taskExecutor.completeSuccess(a, Map.of())).isFalse();
        assertThat(task(a.taskId()).getLeaseOwner()).isEqualTo("worker-b");
        assertThat(successEvents(runId)).isZero();
    }

    @Test
    void duplicateSuccessWritesOneSuccessAndPromotesChildOnce() {
        UUID runId = createRun("guard-duplicate-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log"),
                new WorkflowStep("b", "log", List.of("a"))));
        ClaimedTask a = taskExecutor.claimNext("worker-a");
        assertThat(taskExecutor.completeSuccess(a, Map.of())).isTrue();
        assertThat(taskExecutor.completeSuccess(a, Map.of())).isFalse();

        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .filter(event -> event.getType() == EventType.TASK_SUCCEEDED).count()).isEqualTo(1);
        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .filter(event -> event.getTaskId() != null
                        && event.getTaskId().equals(task(runId, "b").getId())
                        && event.getType() == EventType.TASK_READY).count()).isEqualTo(1);
    }

    @Test
    void staleFailureDoesNotFailRunOrWriteEvents() {
        UUID runId = createRun("guard-failure-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log"),
                new WorkflowStep("b", "log", List.of("a"))));
        ClaimedTask a = taskExecutor.claimNext("worker-a");
        jdbcTemplate.update("update task_run set attempt = attempt + 1, lease_owner = 'worker-b' where id = :id",
                Map.of("id", a.taskId()));

        assertThat(taskExecutor.completeFailure(a, new IllegalStateException("stale"))).isFalse();
        assertThat(run(runId).getStatus()).isEqualTo(RunStatus.RUNNING);
        assertThat(task(a.taskId()).getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .filter(event -> event.getType() == EventType.TASK_FAILED
                        || event.getType() == EventType.TASK_DEAD
                        || event.getType() == EventType.RUN_FAILED).count()).isZero();
    }

    @Test
    void validSuccessAndFailureBehaveAsBefore() {
        UUID successRun = createRun("guard-valid-success-" + UUID.randomUUID(),
                List.of(new WorkflowStep("a", "log"),
                        new WorkflowStep("b", "log", List.of("a"))));
        ClaimedTask success = taskExecutor.claimNext("success-worker");
        assertThat(taskExecutor.completeSuccess(success, Map.of("ok", true))).isTrue();
        assertThat(task(successRun, "b").getStatus()).isEqualTo(TaskStatus.READY);
        ClaimedTask promoted = taskExecutor.claimNext("success-worker");
        assertThat(promoted).isNotNull();
        assertThat(taskExecutor.completeSuccess(promoted, Map.of("ok", true))).isTrue();

        UUID failureRun = createRun("guard-valid-failure-" + UUID.randomUUID(),
                List.of(new WorkflowStep("a", "log", List.of(), 1),
                        new WorkflowStep("b", "log", List.of("a"))));
        ClaimedTask failure = taskExecutor.claimNext("failure-worker");
        assertThat(taskExecutor.completeFailure(failure, new IllegalStateException("expected"))).isTrue();
        assertThat(task(failureRun, "a").getStatus()).isEqualTo(TaskStatus.DEAD);
        assertThat(task(failureRun, "b").getStatus()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(run(failureRun).getStatus()).isEqualTo(RunStatus.FAILED);
    }

    private UUID createRun(String name, List<WorkflowStep> steps) {
        UUID definitionId = workflowService.createDefinition(new WorkflowDefinition(name, steps));
        return workflowService.createRun(definitionId);
    }

    private TaskRunEntity task(UUID runId, String step) {
        return taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(runId).stream()
                .filter(task -> task.getStepKey().equals(step)).findFirst().orElseThrow();
    }

    private TaskRunEntity task(UUID taskId) {
        return taskRunRepository.findById(taskId).orElseThrow();
    }

    private com.engine.engine_server.persistence.WorkflowRunEntity run(UUID runId) {
        return runRepository.findById(runId).orElseThrow();
    }

    private long successEvents(UUID runId) {
        return eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .filter(event -> event.getType() == EventType.TASK_SUCCEEDED).count();
    }
}
