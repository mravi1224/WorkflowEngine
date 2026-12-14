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
import com.engine.engine_server.persistence.WorkflowRunEntity;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import com.engine.engine_server.worker.TaskClaimRepository.ClaimedTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "engine.executor.enabled=false")
class RetryAndFailureIntegrationTest {
    @Autowired private TaskExecutor taskExecutor;
    @Autowired private WorkflowService workflowService;
    @Autowired private TaskRunRepository taskRunRepository;
    @Autowired private WorkflowRunRepository runRepository;
    @Autowired private TaskEventRepository eventRepository;
    @Autowired private NamedParameterJdbcTemplate jdbcTemplate;

    @BeforeEach
    void drainLeftoverReadyTasks() {
        while (taskExecutor.executeNextTask("retry-cleanup")) {
        }
    }

    @Test
    void firstFailureRetriesWithDbClockBackoffAndClaimGating() {
        UUID runId = createRun("retry-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log", List.of(), 3)));
        ClaimedTask claimed = taskExecutor.claimNext("retry-worker");

        assertThat(taskExecutor.completeFailure(claimed,
                new IllegalStateException("first failure"))).isTrue();

        TaskRunEntity task = task(runId, "a");
        assertThat(task.getStatus()).isEqualTo(TaskStatus.READY);
        assertThat(task.getAttempt()).isEqualTo(1);
        assertThat(task.getLeaseOwner()).isNull();
        assertThat(task.getLeaseUntil()).isNull();
        assertThat(task.getStartedAt()).isNull();
        assertThat(task.getLastError()).isEqualTo("first failure");
        assertThat(run(runId).getStatus()).isEqualTo(RunStatus.RUNNING);

        Instant dbNow = dbNow();
        Duration ahead = Duration.between(dbNow, task.getNextRunAt());
        assertThat(ahead).isBetween(Duration.ofSeconds(5), Duration.ofSeconds(7));
        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId)).anySatisfy(event -> {
            assertThat(event.getType()).isIn(EventType.TASK_FAILED);
            assertThat(event.getAttempt()).isEqualTo(1);
        });

        assertThat(taskExecutor.claimNext("too-early")).isNull();

        jdbcTemplate.update("update task_run set next_run_at = now() - interval '1 second' where id = :id",
                Map.of("id", task.getId()));
        ClaimedTask secondAttempt = taskExecutor.claimNext("retry-worker-2");
        assertThat(secondAttempt).isNotNull();
        assertThat(secondAttempt.attempt()).isEqualTo(2);

        assertThat(taskExecutor.completeSuccess(secondAttempt, Map.of("ok", true))).isTrue();
        assertThat(task(secondAttempt.taskId()).getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
        assertThat(run(runId).getStatus()).isEqualTo(RunStatus.SUCCEEDED);
    }

    @Test
    void exhaustedFailureDeadSkipsReadyAndPendingAndFailsRun() {
        UUID runId = createRun("cascade-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "log", List.of(), 2),
                new WorkflowStep("b", "log"),
                new WorkflowStep("c", "log", List.of("a", "b"))));

        TaskRunEntity b = task(runId, "b");
        jdbcTemplate.update("update task_run set next_run_at = now() + interval '1 hour' where id = :id",
                Map.of("id", b.getId()));

        ClaimedTask first = taskExecutor.claimNext("cascade-worker");
        assertThat(first.stepKey()).isEqualTo("a");
        assertThat(taskExecutor.completeFailure(first,
                new IllegalStateException("attempt one"))).isTrue();

        jdbcTemplate.update("update task_run set next_run_at = now() - interval '1 second' where id = :id",
                Map.of("id", first.taskId()));
        ClaimedTask second = taskExecutor.claimNext("cascade-worker-2");
        assertThat(second).isNotNull();
        assertThat(second.attempt()).isEqualTo(2);
        assertThat(taskExecutor.completeFailure(second,
                new IllegalStateException("attempt two"))).isTrue();

        assertThat(task(runId, "a").getStatus()).isEqualTo(TaskStatus.DEAD);
        assertThat(task(runId, "b").getStatus()).isEqualTo(TaskStatus.SKIPPED);
        assertThat(task(runId, "c").getStatus()).isEqualTo(TaskStatus.SKIPPED);
        WorkflowRunEntity run = run(runId);
        assertThat(run.getStatus()).isEqualTo(RunStatus.FAILED);
        assertThat(run.getFinishedAt()).isNotNull();

        List<EventType> relevant = eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .filter(event -> event.getType() == EventType.TASK_FAILED
                        || event.getType() == EventType.TASK_DEAD
                        || event.getType() == EventType.TASK_SKIPPED
                        || event.getType() == EventType.RUN_FAILED)
                .map(event -> event.getType())
                .toList();
        assertThat(relevant).containsExactly(
                EventType.TASK_FAILED,
                EventType.TASK_FAILED,
                EventType.TASK_DEAD,
                EventType.RUN_FAILED,
                EventType.TASK_SKIPPED,
                EventType.TASK_SKIPPED);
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

    private WorkflowRunEntity run(UUID runId) {
        return runRepository.findById(runId).orElseThrow();
    }

    private Instant dbNow() {
        return jdbcTemplate.queryForObject("select now()", Map.of(),
                (resultSet, rowNum) -> resultSet.getTimestamp("now").toInstant());
    }
}
