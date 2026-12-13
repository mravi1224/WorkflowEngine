package com.engine.engine_server.worker;

import com.engine.engine_server.api.WorkflowService;
import com.engine.engine_server.engine.RunStatus;
import com.engine.engine_server.engine.TaskStatus;
import com.engine.engine_server.engine.WorkflowDefinition;
import com.engine.engine_server.engine.WorkflowStep;
import com.engine.engine_server.handler.TaskContext;
import com.engine.engine_server.handler.TaskHandler;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import com.engine.engine_server.worker.TaskClaimRepository.ClaimedTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "engine.executor.enabled=false")
@TestPropertySource(properties = {
        "engine.worker.lease-seconds=3",
        "engine.worker.heartbeat-seconds=1"
})
@Import(HeartbeatIntegrationTest.HandlerConfig.class)
class HeartbeatIntegrationTest {
    @Autowired private TaskExecutor taskExecutor;
    @Autowired private TaskClaimRepository claimRepository;
    @Autowired private HeartbeatService heartbeatService;
    @Autowired private WorkflowService workflowService;
    @Autowired private TaskRunRepository taskRunRepository;
    @Autowired private WorkflowRunRepository runRepository;
    @Autowired private TaskEventRepository eventRepository;
    @Autowired private NamedParameterJdbcTemplate jdbcTemplate;
    @Autowired private BlockingHandler blockingHandler;

    @BeforeEach
    void drainLeftoverReadyTasks() {
        while (taskExecutor.executeNextTask("heartbeat-cleanup")) {
        }
    }

    @Test
    void renewalMovesLeaseAndRefusesWrongTokens() {
        UUID runId = createRun("renewal-" + UUID.randomUUID(), "log");
        TaskRunEntity task = taskForRun(runId);
        jdbcTemplate.update("update task_run set lease_until = now() + interval '1 second' where id = :id",
                Map.of("id", task.getId()));
        ClaimedTask claimed = claimRepository.claimNext("renewal-worker", 3).orElseThrow();

        assertThat(claimRepository.renewLease(claimed.taskId(), claimed.leaseOwner(), claimed.attempt(), 3))
                .isTrue();
        Double remaining = jdbcTemplate.queryForObject(
                "select extract(epoch from (lease_until - now())) from task_run where id = :id",
                Map.of("id", task.getId()), Double.class);
        assertThat(remaining).isBetween(1.5, 4.0);

        assertThat(claimRepository.renewLease(claimed.taskId(), "wrong", claimed.attempt(), 3)).isFalse();
        assertThat(claimRepository.renewLease(claimed.taskId(), claimed.leaseOwner(), claimed.attempt() + 1, 3)).isFalse();
        jdbcTemplate.update("update task_run set status = 'READY' where id = :id", Map.of("id", task.getId()));
        assertThat(claimRepository.renewLease(claimed.taskId(), claimed.leaseOwner(), claimed.attempt(), 3)).isFalse();
    }

    @Test
    void timeoutRefusesRenewal() {
        UUID runId = createRun("timeout-renewal-" + UUID.randomUUID(), "log");
        TaskRunEntity task = taskForRun(runId);
        jdbcTemplate.update("update task_run set timeout_seconds = 1, started_at = now() - interval '2 seconds' where id = :id",
                Map.of("id", task.getId()));
        ClaimedTask claimed = claimRepository.claimNext("timeout-worker", 3).orElseThrow();
        jdbcTemplate.update("update task_run set timeout_seconds = 1, started_at = now() - interval '2 seconds' where id = :id",
                Map.of("id", task.getId()));
        assertThat(claimRepository.renewLease(claimed.taskId(), claimed.leaseOwner(), claimed.attempt(), 3)).isFalse();
    }

    @Test
    void longHandlerKeepsLeaseAndCompletes() throws Exception {
        UUID runId = createRun("slow-" + UUID.randomUUID(), "slow");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<Boolean> future = pool.submit(() -> taskExecutor.executeNextTask("slow-worker"));
        Instant end = Instant.now().plusSeconds(10);
        while (!taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(runId).getFirst().getStatus().equals(TaskStatus.RUNNING)
                && Instant.now().isBefore(end)) {
            Thread.sleep(20);
        }
        Thread.sleep(2000);
        UUID taskId = taskForRun(runId).getId();
        Instant first = jdbcTemplate.queryForObject(
                "select lease_until from task_run where id = :id", Map.of("id", taskId), Instant.class);
        Thread.sleep(3000);
        Instant second = jdbcTemplate.queryForObject(
                "select lease_until from task_run where id = :id", Map.of("id", taskId), Instant.class);
        assertThat(second).isAfter(first);
        assertThat(future.get(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdown();
        assertThat(taskById(taskId).getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
        assertThat(taskById(taskId).getLeaseUntil()).isNull();
        assertThat(heartbeatService.activeCount()).isZero();
    }

    @Test
    void lostLeaseInterruptsAndWritesNothing() throws Exception {
        UUID runId = createRun("lost-" + UUID.randomUUID(), "blocking");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        blockingHandler.reset();
        Future<Boolean> future = pool.submit(() -> taskExecutor.executeNextTask("owner-a"));

        UUID taskId = taskForRun(runId).getId();
        Instant end = Instant.now().plusSeconds(5);
        while (!blockingHandler.started.get() && Instant.now().isBefore(end)) {
            Thread.sleep(20);
        }
        assertThat(blockingHandler.started).isTrue();
        jdbcTemplate.update("""
                update task_run set lease_owner = 'owner-b', attempt = attempt + 1
                where id = :id
                """, Map.of("id", taskId));

        assertThat(future.get(5, TimeUnit.SECONDS)).isTrue();
        assertThat(blockingHandler.interrupted).isTrue();
        TaskRunEntity reloaded = taskById(taskId);
        assertThat(reloaded.getLeaseOwner()).isEqualTo("owner-b");
        assertThat(reloaded.getAttempt()).isEqualTo(2);
        assertThat(reloaded.getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .noneMatch(event -> event.getTaskId() != null
                        && event.getTaskId().equals(taskId)
                        && List.of(com.engine.engine_server.engine.EventType.TASK_SUCCEEDED,
                            com.engine.engine_server.engine.EventType.TASK_FAILED,
                            com.engine.engine_server.engine.EventType.TASK_DEAD).contains(event.getType())))
                .isTrue();
        pool.shutdown();
    }

    @Test
    void timeoutStopsRenewalAndInterruptsWithoutCompletion() throws Exception {
        UUID runId = createRun("timeout-" + UUID.randomUUID(), "blocking");
        jdbcTemplate.update("update task_run set timeout_seconds = 2 where run_id = :runId",
                Map.of("runId", runId));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        blockingHandler.reset();
        Future<Boolean> future = pool.submit(() -> taskExecutor.executeNextTask("timeout-worker"));
        assertThat(future.get(6, TimeUnit.SECONDS)).isTrue();
        assertThat(blockingHandler.interrupted).isTrue();
        TaskRunEntity reloaded = taskForRun(runId);
        assertThat(reloaded.getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(heartbeatService.activeCount()).isZero();
    }

    @Test
    void shortTasksDoNotLeakHeartbeats() {
        for (int i = 0; i < 50; i++) {
            UUID runId = createRun("no-leak-" + i + "-" + UUID.randomUUID(), "log");
            assertThat(taskExecutor.executeNextTask("no-leak-worker")).isTrue();
            assertThat(taskForRun(runId).getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
        }
        assertThat(heartbeatService.activeCount()).isZero();
    }

    private UUID createRun(String name, String handler) {
        UUID definitionId = workflowService.createDefinition(
                new WorkflowDefinition(name, List.of(new WorkflowStep("only", handler))));
        return workflowService.createRun(definitionId);
    }

    private TaskRunEntity taskForRun(UUID runId) {
        return taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(runId).getFirst();
    }

    private TaskRunEntity taskById(UUID taskId) {
        return taskRunRepository.findById(taskId).orElseThrow();
    }

    @TestConfiguration
    static class HandlerConfig {
        @Bean
        BlockingHandler blockingHandler() {
            return new BlockingHandler();
        }

        @Bean
        TaskHandler slowHandler() {
            return new TaskHandler() {
                @Override public String name() { return "slow"; }
                @Override public Map<String, Object> execute(TaskContext context) {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(7);
                    while (System.nanoTime() < deadline) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException("interrupted", exception);
                        }
                    }
                    return Map.of();
                }
            };
        }
    }

    static final class BlockingHandler implements TaskHandler {
        final AtomicBoolean started = new AtomicBoolean();
        final AtomicBoolean interrupted = new AtomicBoolean();

        void reset() {
            started.set(false);
            interrupted.set(false);
        }

        @Override public String name() { return "blocking"; }
        @Override public Map<String, Object> execute(TaskContext context) {
            started.set(true);
            while (true) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException exception) {
                    interrupted.set(true);
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted", exception);
                }
            }
        }
    }
}
