package com.engine.engine_server.worker;

import com.engine.engine_server.engine.EventType;
import com.engine.engine_server.engine.RunProgression;
import com.engine.engine_server.engine.RunStatus;
import com.engine.engine_server.engine.TaskStatus;
import com.engine.engine_server.handler.HandlerRegistry;
import com.engine.engine_server.handler.TaskContext;
import com.engine.engine_server.handler.TaskHandler;
import com.engine.engine_server.persistence.TaskEventEntity;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.worker.TaskClaimRepository.ClaimedTask;
import com.engine.engine_server.persistence.WorkflowRunEntity;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@Profile("!api")
public class TaskExecutor {
    private static final Logger log = LoggerFactory.getLogger(TaskExecutor.class);
    private final TaskRunRepository taskRunRepository;
    private final WorkflowRunRepository runRepository;
    private final TaskEventRepository eventRepository;
    private final HandlerRegistry handlerRegistry;
    private final RunProgression runProgression;
    private final TaskClaimRepository taskClaimRepository;
    private final WorkerIdentity workerIdentity;
    private final HeartbeatService heartbeatService;
    private final int leaseSeconds;
    private final TransactionTemplate transactionTemplate;

    public TaskExecutor(
            TaskRunRepository taskRunRepository,
            WorkflowRunRepository runRepository,
            TaskEventRepository eventRepository,
            HandlerRegistry handlerRegistry,
            RunProgression runProgression,
            TaskClaimRepository taskClaimRepository,
            WorkerIdentity workerIdentity,
            HeartbeatService heartbeatService,
            PlatformTransactionManager transactionManager,
            @Value("${engine.worker.lease-seconds:30}") int leaseSeconds) {
        this.taskRunRepository = taskRunRepository;
        this.runRepository = runRepository;
        this.eventRepository = eventRepository;
        this.handlerRegistry = handlerRegistry;
        this.runProgression = runProgression;
        this.taskClaimRepository = taskClaimRepository;
        this.workerIdentity = workerIdentity;
        this.heartbeatService = heartbeatService;
        this.leaseSeconds = leaseSeconds;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public ClaimedTask claimNext() {
        return claimNext(workerIdentity.id());
    }

    ClaimedTask claimNext(String workerId) {
        return transactionTemplate.execute(status -> {
            Optional<ClaimedTask> claimed = taskClaimRepository.claimNext(workerId, leaseSeconds);
            if (claimed.isEmpty()) {
                return null;
            }
            ClaimedTask task = claimed.get();
            TaskEventEntity event = newEvent(task.runId(), task.taskId(), EventType.TASK_CLAIMED);
            event.setAttempt(task.attempt());
            eventRepository.save(event);
            return task;
        });
    }

    public boolean executeNextTask() {
        return executeNextTask(workerIdentity.id());
    }

    boolean executeNextTask(String workerId) {
        ClaimedTask claimed = claimNext(workerId);
        if (claimed == null) {
            return false;
        }

        TaskHeartbeat heartbeat = heartbeatService.start(claimed);
        Map<String, Object> output = null;
        Exception failure = null;
        try {
            TaskHandler handler = handlerRegistry.find(claimed.handler()).orElseThrow(
                    () -> new IllegalArgumentException(
                            "No handler registered: " + claimed.handler()));
            output = handler.execute(new TaskContext(
                    claimed.taskId(), claimed.runId(), claimed.stepKey(), claimed.attempt()));
        } catch (Exception exception) {
            failure = exception;
        } finally {
            heartbeat.stop();
        }

        if (heartbeat.isLost()) {
            Thread.interrupted();
            log.warn("Lost task={} step={} handler={} attempt={} reason={}; result discarded",
                    claimed.taskId(), claimed.stepKey(), claimed.handler(),
                    claimed.attempt(), heartbeat.lostReason());
            return true;
        }

        if (failure != null) {
            log.warn("Task execution failed: task={} step={} handler={} attempt={}",
                    claimed.taskId(), claimed.stepKey(), claimed.handler(), claimed.attempt(),
                    failure);
            completeFailure(claimed, failure);
        } else {
            completeSuccess(claimed, output);
        }
        return true;
    }

    public int drain(int max) {
        int ran = 0;
        for (int i = 0; i < max && executeNextTask(); i++) {
            ran++;
        }
        return ran;
    }

    public boolean completeSuccess(ClaimedTask claimed, Map<String, Object> output) {
        return Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            // Lock order: workflow run first, then task row. The reaper must use the same order.
            WorkflowRunEntity run = runRepository.findLockedById(claimed.runId())
                    .orElseThrow();
            Optional<TaskRunEntity> owned = taskRunRepository.findOwnedForUpdate(
                    claimed.taskId(), TaskStatus.RUNNING,
                    claimed.leaseOwner(), claimed.attempt());
            if (owned.isEmpty()) {
                log.warn("Ignoring stale success task={} attempt={} owner={}",
                        claimed.taskId(), claimed.attempt(), claimed.leaseOwner());
                return false;
            }
            TaskRunEntity task = owned.get();
            task.setStatus(TaskStatus.SUCCEEDED);
            task.setOutput(output);
            task.setLastError(null);
            task.setLeaseUntil(null);
            taskRunRepository.save(task);

            TaskEventEntity event = newEvent(
                    run.getId(), task.getId(), EventType.TASK_SUCCEEDED);
            event.setAttempt(claimed.attempt());
            eventRepository.save(event);

            if (run.getStatus() == RunStatus.RUNNING) {
                runProgression.promoteChildrenAndFinishRun(run);
            }
            return true;
        }));
    }

    public boolean completeFailure(ClaimedTask claimed, Exception exception) {
        return Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            // Lock order: workflow run first, then task row. The reaper must use the same order.
            WorkflowRunEntity run = runRepository.findLockedById(claimed.runId())
                    .orElseThrow();
            Optional<TaskRunEntity> owned = taskRunRepository.findOwnedForUpdate(
                    claimed.taskId(), TaskStatus.RUNNING,
                    claimed.leaseOwner(), claimed.attempt());
            if (owned.isEmpty()) {
                log.warn("Ignoring stale failure task={} attempt={} owner={}",
                        claimed.taskId(), claimed.attempt(), claimed.leaseOwner());
                return false;
            }
            TaskRunEntity task = owned.get();

            String message = exception.getMessage() != null
                    ? exception.getMessage()
                    : exception.getClass().getSimpleName();
            if (message.length() > 2000) {
                message = message.substring(0, 2000);
            }

            task.setLeaseOwner(null);
            task.setLeaseUntil(null);
            task.setStartedAt(null);
            task.setLastError(message);

            TaskEventEntity failedEvent = newEventWithAttempt(
                    run.getId(), task.getId(), EventType.TASK_FAILED, task.getAttempt());
            failedEvent.setPayload(Map.of("error", message));
            eventRepository.save(failedEvent);

            if (task.getAttempt() < task.getMaxAttempts()) {
                long delayMillis = BackoffCalculator.delayMillis(task.getAttempt());
                taskRunRepository.save(task);

                taskRunRepository.flush();
                Instant nextRunAt = taskClaimRepository.scheduleRetry(
                        task.getId(), message, delayMillis).orElseThrow();

                task.setStatus(TaskStatus.READY);
                task.setNextRunAt(nextRunAt);
                taskRunRepository.save(task);
                failedEvent.setPayload(Map.of(
                        "error", message,
                        "retryable", true,
                        "delayMillis", delayMillis));
                return true;
            }

            task.setStatus(TaskStatus.DEAD);
            taskRunRepository.save(task);

            TaskEventEntity deadEvent = newEventWithAttempt(
                    run.getId(), task.getId(), EventType.TASK_DEAD, task.getAttempt());
            deadEvent.setPayload(Map.of("error", message));
            eventRepository.save(deadEvent);

            run.setStatus(RunStatus.FAILED);
            run.setFinishedAt(Instant.now());
            runRepository.save(run);
            eventRepository.save(newEventWithAttempt(
                    run.getId(), null, EventType.RUN_FAILED, null));

            for (TaskRunEntity remaining : taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(run.getId())) {
                if (remaining.getStatus() == TaskStatus.PENDING
                        || remaining.getStatus() == TaskStatus.READY) {
                    remaining.setStatus(TaskStatus.SKIPPED);
                    taskRunRepository.save(remaining);
                    TaskEventEntity skippedEvent = newEventWithAttempt(
                            run.getId(), remaining.getId(), EventType.TASK_SKIPPED, null);
                    skippedEvent.setPayload(Map.of("reason", "run_failed"));
                    eventRepository.save(skippedEvent);
                }
            }
            return true;
        }));
    }

    private TaskEventEntity newEvent(UUID runId, UUID taskId, EventType type) {
        TaskEventEntity event = new TaskEventEntity();
        event.setRunId(runId);
        event.setTaskId(taskId);
        event.setType(type);
        return event;
    }

    private TaskEventEntity newEventWithAttempt(
            UUID runId, UUID taskId, EventType type, Integer attempt) {
        TaskEventEntity event = newEvent(runId, taskId, type);
        event.setAttempt(attempt);
        return event;
    }
}
