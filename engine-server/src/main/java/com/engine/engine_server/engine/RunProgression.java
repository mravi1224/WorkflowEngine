package com.engine.engine_server.engine;

import com.engine.engine_server.persistence.TaskDependencyEntity;
import com.engine.engine_server.persistence.TaskDependencyRepository;
import com.engine.engine_server.persistence.TaskEventEntity;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowRunEntity;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class RunProgression {
    private final TaskRunRepository taskRunRepository;
    private final TaskDependencyRepository dependencyRepository;
    private final TaskEventRepository eventRepository;

    public RunProgression(
            TaskRunRepository taskRunRepository,
            TaskDependencyRepository dependencyRepository,
            TaskEventRepository eventRepository) {
        this.taskRunRepository = taskRunRepository;
        this.dependencyRepository = dependencyRepository;
        this.eventRepository = eventRepository;
    }

    public void promoteChildrenAndFinishRun(WorkflowRunEntity run) {
        // The pessimistic run lock makes simultaneous parent completions serialize,
        // so one completion cannot miss the state change of the other parent.
        Instant now = Instant.now();
        List<TaskRunEntity> tasks = taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(run.getId());
        Map<String, List<String>> parents = dependencyRepository.findAllByRunId(run.getId()).stream()
                .collect(Collectors.groupingBy(
                        dependency -> dependency.getId().getStepKey(),
                        Collectors.mapping(
                                dependency -> dependency.getId().getDependsOn(),
                                Collectors.toList())));
        Map<String, TaskStatus> statusByKey = tasks.stream()
                .collect(Collectors.toMap(TaskRunEntity::getStepKey, TaskRunEntity::getStatus));

        for (TaskRunEntity task : tasks) {
            if (task.getStatus() != TaskStatus.PENDING) {
                continue;
            }
            List<String> dependencies = parents.getOrDefault(task.getStepKey(), List.of());
            if (!dependencies.isEmpty()
                    && dependencies.stream().allMatch(
                            key -> statusByKey.get(key) == TaskStatus.SUCCEEDED)) {
                task.setStatus(TaskStatus.READY);
                task.setNextRunAt(now);
                taskRunRepository.save(task);
                eventRepository.save(newEvent(run.getId(), task.getId(), EventType.TASK_READY));
            }
        }

        if (tasks.stream().allMatch(task -> task.getStatus() == TaskStatus.SUCCEEDED)) {
            run.setStatus(RunStatus.SUCCEEDED);
            run.setFinishedAt(now);
            eventRepository.save(newEvent(run.getId(), null, EventType.RUN_SUCCEEDED));
        }
    }

    private TaskEventEntity newEvent(java.util.UUID runId, java.util.UUID taskId, EventType type) {
        TaskEventEntity event = new TaskEventEntity();
        event.setRunId(runId);
        event.setTaskId(taskId);
        event.setType(type);
        return event;
    }
}
