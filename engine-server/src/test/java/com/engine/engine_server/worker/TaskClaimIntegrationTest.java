package com.engine.engine_server.worker;

import com.engine.engine_server.engine.RunStatus;
import com.engine.engine_server.engine.EventType;
import com.engine.engine_server.engine.TaskStatus;
import com.engine.engine_server.engine.WorkflowDefinition;
import com.engine.engine_server.engine.WorkflowStep;
import com.engine.engine_server.api.WorkflowService;
import com.engine.engine_server.worker.TaskClaimRepository;
import com.engine.engine_server.worker.TaskClaimRepository.ClaimedTask;
import com.engine.engine_server.worker.TaskExecutor;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowRunEntity;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "engine.executor.enabled=false")
@TestPropertySource(properties = "engine.handlers.sleep-millis=50")
class TaskClaimIntegrationTest {
    @Autowired
    private TaskExecutor taskExecutor;
    @Autowired
    private TaskClaimRepository claimRepository;
    @Autowired
    private WorkflowService workflowService;
    @Autowired
    private TaskRunRepository taskRunRepository;
    @Autowired
    private WorkflowRunRepository runRepository;
    @Autowired
    private TaskEventRepository eventRepository;
    @Autowired
    private NamedParameterJdbcTemplate jdbcTemplate;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void drainLeftoverReadyTasks() {
        while (taskExecutor.executeNextTask("test-cleanup")) {
        }
    }

    @Test
    void leaseFieldsComeFromDatabaseClock() {
        UUID runId = createRun("lease-" + UUID.randomUUID(), List.of(
                new WorkflowStep("only", "log")));
        TaskRunEntity task = task(runId);

        ClaimedTask claimed = claimRepository.claimNext("known-worker", 30).orElseThrow();

        TaskRunEntity reloaded = taskRunRepository.findById(task.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(reloaded.getAttempt()).isEqualTo(1);
        assertThat(reloaded.getLeaseOwner()).isEqualTo("known-worker");
        assertThat(reloaded.getStartedAt()).isNotNull();
        Double remaining = jdbcTemplate.queryForObject(
                "select extract(epoch from (lease_until - now())) from task_run where id = :taskId",
                Map.of("taskId", claimed.taskId()),
                Double.class);
        assertThat(remaining).isBetween(25.0, 35.0);
    }

    @Test
    void emptyAndFutureTasksAreNotClaimed() {
        assertThat(claimRepository.claimNext("empty-worker", 30)).isEmpty();

        UUID runId = createRun("future-" + UUID.randomUUID(), List.of(
                new WorkflowStep("future", "log")));
        TaskRunEntity task = task(runId);
        task.setNextRunAt(Instant.now().plusSeconds(60));
        taskRunRepository.save(task);

        assertThat(claimRepository.claimNext("future-worker", 30)).isEmpty();
    }

    @Test
    void claimsOldestTaskFirst() {
        UUID runId = createRun("order-" + UUID.randomUUID(), List.of(
                new WorkflowStep("older", "log"),
                new WorkflowStep("newer", "log")));
        List<TaskRunEntity> tasks = tasks(runId);
        TaskRunEntity older = tasks.stream().filter(item -> item.getStepKey().equals("older")).findFirst().orElseThrow();
        TaskRunEntity newer = tasks.stream().filter(item -> item.getStepKey().equals("newer")).findFirst().orElseThrow();
        older.setNextRunAt(Instant.now().minusSeconds(20));
        newer.setNextRunAt(Instant.now().minusSeconds(10));
        taskRunRepository.saveAll(List.of(older, newer));

        ClaimedTask first = claimRepository.claimNext("order-worker", 30).orElseThrow();
        assertThat(first.taskId()).isEqualTo(older.getId());
        ClaimedTask second = claimRepository.claimNext("order-worker", 30).orElseThrow();
        assertThat(second.taskId()).isEqualTo(newer.getId());
    }

    @Test
    void eightWorkersClaimAndCompleteTwoHundredTasksOnce() throws Exception {
        UUID runId = createRun("many-" + UUID.randomUUID(),
                java.util.stream.IntStream.range(0, 200)
                        .mapToObj(i -> new WorkflowStep("step-" + i, "log"))
                        .toList());

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        Set<UUID> claimedIds = ConcurrentHashMap.newKeySet();
        Set<String> claimWorkers = ConcurrentHashMap.newKeySet();
        List<UUID> claimList = Collections.synchronizedList(new ArrayList<>());
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < 8; i++) {
            final String worker = "thread-" + i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                }
                while (true) {
                    ClaimedTask claimed = taskExecutor.claimNext(worker);
                    if (claimed == null) {
                        return;
                    }
                    if (!claimedIds.add(claimed.taskId())) {
                        throw new AssertionError("Task claimed twice: " + claimed.taskId());
                    }
                    claimList.add(claimed.taskId());
                    claimWorkers.add(worker);
                    taskExecutor.completeSuccess(claimed, Map.of("worker", worker));
                }
            }));
        }
        ready.await();
        start.countDown();
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();

        assertThat(claimList).hasSize(200);
        assertThat(claimedIds).hasSize(200);
        assertThat(claimWorkers.size()).isGreaterThanOrEqualTo(2);
        long claimedEvents = eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .filter(event -> event.getType() == EventType.TASK_CLAIMED)
                .count();
        assertThat(claimedEvents).isEqualTo(200);
        for (TaskRunEntity task : tasks(runId)) {
            long taskClaimEvents = eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                    .filter(event -> event.getTaskId() != null
                            && event.getTaskId().equals(task.getId())
                            && event.getType() == EventType.TASK_CLAIMED
                            && event.getAttempt() == 1)
                    .count();
            assertThat(taskClaimEvents).isEqualTo(1);
        }
        WorkflowRunEntity run = runRepository.findById(runId).orElseThrow();
        assertThat(run.getStatus()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(run.getFinishedAt()).isNotNull();
    }

    @Test
    void claimAndClaimEventRollbackTogether() {
        UUID runId = createRun("rollback-" + UUID.randomUUID(), List.of(
                new WorkflowStep("only", "log")));
        TaskRunEntity before = task(runId);
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> template.executeWithoutResult(status -> {
            ClaimedTask claimed = claimRepository.claimNext("rollback-worker", 30).orElseThrow();
            assertThat(claimed.attempt()).isEqualTo(1);
            throw new IllegalStateException("force rollback");
        })).isInstanceOf(IllegalStateException.class);

        TaskRunEntity after = taskRunRepository.findById(before.getId()).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(TaskStatus.READY);
        assertThat(after.getAttempt()).isEqualTo(0);
        assertThat(after.getLeaseOwner()).isNull();
        assertThat(after.getLeaseUntil()).isNull();
        assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                .filter(event -> event.getType() == EventType.TASK_CLAIMED)
                .count()).isZero();
    }

    @Test
    void simultaneousParentCompletionsPromoteChildrenOnce() throws Exception {
        List<UUID> runIds = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            runIds.add(createRun("diamond-" + UUID.randomUUID(), List.of(
                    new WorkflowStep("a", "log"),
                    new WorkflowStep("b", "log"),
                    new WorkflowStep("c", "log", List.of("a", "b")))));
        }

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            final String worker = "diamond-thread-" + i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                }
                long deadline = System.nanoTime() + 30_000_000_000L;
                while (System.nanoTime() < deadline) {
                    ClaimedTask claimed = taskExecutor.claimNext(worker);
                    if (claimed != null) {
                        taskExecutor.completeSuccess(claimed, Map.of("worker", worker));
                        continue;
                    }
                    if (runIds.stream().allMatch(id ->
                            runRepository.findById(id).orElseThrow().getStatus() == RunStatus.SUCCEEDED)) {
                        return;
                    }
                    Thread.yield();
                }
                throw new AssertionError("Diamond runs did not finish");
            }));
        }
        ready.await();
        start.countDown();
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();

        for (UUID runId : runIds) {
            List<TaskRunEntity> tasks = tasks(runId);
            TaskRunEntity child = tasks.stream()
                    .filter(task -> task.getStepKey().equals("c"))
                    .findFirst().orElseThrow();
            assertThat(child.getStatus()).isEqualTo(TaskStatus.SUCCEEDED);
            assertThat(eventRepository.findAllByRunIdOrderByIdAsc(runId).stream()
                    .filter(event -> event.getTaskId() != null
                            && event.getTaskId().equals(child.getId())
                            && event.getType() == EventType.TASK_READY)
                    .count()).isEqualTo(1);
            assertThat(runRepository.findById(runId).orElseThrow().getStatus())
                    .isEqualTo(RunStatus.SUCCEEDED);
        }
    }

    private UUID createRun(String name, List<WorkflowStep> steps) {
        UUID definitionId = workflowService.createDefinition(
                new WorkflowDefinition(name, steps));
        return workflowService.createRun(definitionId);
    }

    private TaskRunEntity task(UUID runId) {
        return tasks(runId).getFirst();
    }

    private List<TaskRunEntity> tasks(UUID runId) {
        return taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(runId);
    }
}
