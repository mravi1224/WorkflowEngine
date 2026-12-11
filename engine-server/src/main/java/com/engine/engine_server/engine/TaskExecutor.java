package com.engine.engine_server.engine;

import com.engine.engine_server.handler.HandlerRegistry;
import com.engine.engine_server.handler.TaskContext;
import com.engine.engine_server.handler.TaskHandler;
import com.engine.engine_server.persistence.TaskEventEntity;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowRunEntity;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Service
public class TaskExecutor {
    private static final Logger log = LoggerFactory.getLogger(TaskExecutor.class);
    private final TaskRunRepository taskRunRepository;
    private final WorkflowRunRepository runRepository;
    private final TaskEventRepository eventRepository;
    private final HandlerRegistry handlerRegistry;
    private final RunProgression runProgression;
    private final TransactionTemplate transactionTemplate;

    public record ClaimedTask(UUID taskId, UUID runId, String stepKey, String handler, int attempt) {
    }

    public TaskExecutor(
            TaskRunRepository taskRunRepository,
            WorkflowRunRepository runRepository,
            TaskEventRepository eventRepository,
            HandlerRegistry handlerRegistry,
            RunProgression runProgression,
            PlatformTransactionManager transactionManager) {
        this.taskRunRepository = taskRunRepository;
        this.runRepository = runRepository;
        this.eventRepository = eventRepository;
        this.handlerRegistry = handlerRegistry;
        this.runProgression = runProgression;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public ClaimedTask claimNext() {
        return transactionTemplate.execute(status -> {
            TaskRunEntity task = taskRunRepository
                    .findFirstByStatusAndNextRunAtLessThanEqualOrderByNextRunAtAscIdAsc(
                            TaskStatus.READY, Instant.now());
            if (task == null) {
                return null;
            }
            // TEMPORARY. Safe only because exactly one process runs. Replaced in Step 2 by the SKIP LOCKED claim.
            task.setStatus(TaskStatus.RUNNING);
            task.setAttempt(task.getAttempt() + 1);
            task.setStartedAt(Instant.now());
            taskRunRepository.save(task);

            TaskEventEntity event = newEvent(
                    task.getRun().getId(), task.getId(), EventType.TASK_CLAIMED);
            event.setAttempt(task.getAttempt());
            eventRepository.save(event);
            return new ClaimedTask(
                    task.getId(),
                    task.getRun().getId(),
                    task.getStepKey(),
                    task.getHandler(),
                    task.getAttempt());
        });
    }

    public boolean executeNextTask() {
        ClaimedTask claimed = claimNext();
        if (claimed == null) {
            return false;
        }

        Map<String, Object> output;
        try {
            TaskHandler handler = handlerRegistry.find(claimed.handler()).orElseThrow(
                    () -> new IllegalArgumentException(
                            "No handler registered: " + claimed.handler()));
            output = handler.execute(new TaskContext(
                    claimed.taskId(), claimed.runId(), claimed.stepKey(), claimed.attempt()));
        } catch (Exception exception) {
            log.warn("Task execution failed: task={} step={} handler={} attempt={}",
                    claimed.taskId(), claimed.stepKey(), claimed.handler(), claimed.attempt(),
                    exception);
            completeFailure(claimed, exception);
            return true;
        }

        completeSuccess(claimed, output);
        return true;
    }

    public int drain(int max) {
        int ran = 0;
        for (int i = 0; i < max && executeNextTask(); i++) {
            ran++;
        }
        return ran;
    }

    public void completeSuccess(ClaimedTask claimed, Map<String, Object> output) {
        transactionTemplate.executeWithoutResult(status -> {
            WorkflowRunEntity run = runRepository.findLockedById(claimed.runId())
                    .orElseThrow();
            TaskRunEntity task = taskRunRepository.findById(claimed.taskId()).orElseThrow();
            if (!owns(task, claimed)) {
                log.warn("Ignoring stale success for task={} attempt={}",
                        claimed.taskId(), claimed.attempt());
                return;
            }
            task.setStatus(TaskStatus.SUCCEEDED);
            task.setOutput(output);
            task.setLastError(null);
            taskRunRepository.save(task);

            TaskEventEntity event = newEvent(
                    run.getId(), task.getId(), EventType.TASK_SUCCEEDED);
            event.setAttempt(claimed.attempt());
            eventRepository.save(event);

            if (run.getStatus() == RunStatus.RUNNING) {
                runProgression.promoteChildrenAndFinishRun(run);
            }
        });
    }

    public void completeFailure(ClaimedTask claimed, Exception exception) {
        transactionTemplate.executeWithoutResult(status -> {
            WorkflowRunEntity run = runRepository.findLockedById(claimed.runId())
                    .orElseThrow();
            TaskRunEntity task = taskRunRepository.findById(claimed.taskId()).orElseThrow();
            if (!owns(task, claimed)) {
                log.warn("Ignoring stale failure for task={} attempt={}",
                        claimed.taskId(), claimed.attempt());
                return;
            }

            String message = exception.getClass().getName() + ": "
                    + (exception.getMessage() == null ? "" : exception.getMessage());
            if (message.length() > 2000) {
                message = message.substring(0, 2000);
            }
            task.setStatus(TaskStatus.DEAD);
            task.setLastError(message);
            taskRunRepository.save(task);
            eventRepository.save(newEventWithAttempt(
                    run.getId(), task.getId(), EventType.TASK_FAILED, claimed.attempt()));
            eventRepository.save(newEventWithAttempt(
                    run.getId(), task.getId(), EventType.TASK_DEAD, claimed.attempt()));

            // TEMPORARY. Ignores max_attempts. Step 3 replaces this with retries, backoff and DEAD only when attempts are exhausted.
            run.setStatus(RunStatus.FAILED);
            run.setFinishedAt(Instant.now());
            eventRepository.save(newEventWithAttempt(
                    run.getId(), null, EventType.RUN_FAILED, claimed.attempt()));

            for (TaskRunEntity remaining : taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(run.getId())) {
                if (remaining.getStatus() == TaskStatus.PENDING
                        || remaining.getStatus() == TaskStatus.READY) {
                    remaining.setStatus(TaskStatus.SKIPPED);
                    taskRunRepository.save(remaining);
                    eventRepository.save(newEventWithAttempt(
                            run.getId(), remaining.getId(), EventType.TASK_SKIPPED, null));
                }
            }
        });
    }

    private boolean owns(TaskRunEntity task, ClaimedTask claimed) {
        return task.getStatus() == TaskStatus.RUNNING
                && task.getAttempt() == claimed.attempt();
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
