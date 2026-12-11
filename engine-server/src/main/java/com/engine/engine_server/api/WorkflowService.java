package com.engine.engine_server.api;

import com.engine.engine_server.api.ApiResponses.RunDetailsResponse;
import com.engine.engine_server.api.ApiResponses.RunSummaryResponse;
import com.engine.engine_server.api.ApiResponses.TaskResponse;
import com.engine.engine_server.engine.GraphValidator;
import com.engine.engine_server.engine.WorkflowDefinition;
import com.engine.engine_server.engine.WorkflowStep;
import com.engine.engine_server.persistence.TaskDependencyEntity;
import com.engine.engine_server.persistence.TaskDependencyId;
import com.engine.engine_server.persistence.TaskDependencyRepository;
import com.engine.engine_server.persistence.TaskEventEntity;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowDefinitionEntity;
import com.engine.engine_server.persistence.WorkflowDefinitionRepository;
import com.engine.engine_server.persistence.WorkflowRunEntity;
import com.engine.engine_server.persistence.WorkflowRunRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class WorkflowService {

    private final WorkflowDefinitionRepository definitionRepository;
    private final WorkflowRunRepository runRepository;
    private final TaskRunRepository taskRunRepository;
    private final TaskDependencyRepository dependencyRepository;
    private final TaskEventRepository eventRepository;
    private final ObjectMapper objectMapper;
    private final GraphValidator graphValidator = new GraphValidator();

    public WorkflowService(
            WorkflowDefinitionRepository definitionRepository,
            WorkflowRunRepository runRepository,
            TaskRunRepository taskRunRepository,
            TaskDependencyRepository dependencyRepository,
            TaskEventRepository eventRepository,
            ObjectMapper objectMapper) {
        this.definitionRepository = definitionRepository;
        this.runRepository = runRepository;
        this.taskRunRepository = taskRunRepository;
        this.dependencyRepository = dependencyRepository;
        this.eventRepository = eventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public UUID createDefinition(WorkflowDefinition definition) {
        graphValidator.validate(definition);

        WorkflowDefinitionEntity entity = new WorkflowDefinitionEntity();
        entity.setName(definition.name());
        entity.setVersion(definitionRepository.findMaxVersionByName(definition.name()) + 1);
        entity.setSpec(objectMapper.convertValue(
                definition, new TypeReference<Map<String, Object>>() { }));
        return definitionRepository.save(entity).getId();
    }

    @Transactional
    public UUID createRun(UUID definitionId) {
        WorkflowDefinitionEntity definition = definitionRepository.findById(definitionId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Workflow definition not found: " + definitionId));

        WorkflowRunEntity run = new WorkflowRunEntity();
        run.setDefinition(definition);
        run.setStatus("RUNNING");
        run = runRepository.saveAndFlush(run);

        TaskEventEntity startedEvent = newEvent(run.getId(), null, "RUN_STARTED");
        eventRepository.save(startedEvent);

        WorkflowDefinition spec = objectMapper.convertValue(
                definition.getSpec(), WorkflowDefinition.class);
        Instant now = Instant.now();
        List<TaskRunEntity> tasks = new ArrayList<>();
        for (WorkflowStep step : spec.steps()) {
            TaskRunEntity task = new TaskRunEntity();
            task.setRun(run);
            task.setStepKey(step.key());
            task.setHandler(step.handler());
            task.setStatus(step.dependsOn().isEmpty() ? "READY" : "PENDING");
            task.setNextRunAt(now);
            if (step.maxAttempts() != null) {
                task.setMaxAttempts(step.maxAttempts());
            }
            tasks.add(task);
        }
        List<TaskRunEntity> savedTasks = taskRunRepository.saveAllAndFlush(tasks);

        List<TaskDependencyEntity> dependencies = new ArrayList<>();
        for (WorkflowStep step : spec.steps()) {
            for (String parent : step.dependsOn()) {
                TaskDependencyEntity dependency = new TaskDependencyEntity();
                dependency.setRun(run);
                dependency.setId(new TaskDependencyId(run.getId(), step.key(), parent));
                dependencies.add(dependency);
            }
        }
        dependencyRepository.saveAll(dependencies);

        for (TaskRunEntity task : savedTasks) {
            if ("READY".equals(task.getStatus())) {
                eventRepository.save(newEvent(run.getId(), task.getId(), "TASK_READY"));
            }
        }
        return run.getId();
    }

    @Transactional(readOnly = true)
    public List<RunSummaryResponse> listRuns() {
        return runRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(run -> new RunSummaryResponse(
                        run.getId(),
                        run.getDefinition().getId(),
                        run.getStatus(),
                        run.getCreatedAt(),
                        run.getFinishedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public RunDetailsResponse getRun(UUID runId) {
        WorkflowRunEntity run = runRepository.findById(runId)
                .orElseThrow(() -> new ResourceNotFoundException("Workflow run not found: " + runId));

        List<TaskRunEntity> tasks = taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(runId);
        Map<String, List<String>> dependenciesByStep = new HashMap<>();
        for (TaskDependencyEntity dependency : dependencyRepository.findAllByRunId(runId)) {
            dependenciesByStep.computeIfAbsent(
                    dependency.getId().getStepKey(), ignored -> new ArrayList<>())
                    .add(dependency.getId().getDependsOn());
        }
        List<TaskResponse> taskResponses = tasks.stream()
                .map(task -> new TaskResponse(
                        task.getId(),
                        task.getStepKey(),
                        task.getHandler(),
                        task.getStatus(),
                        dependenciesByStep.getOrDefault(task.getStepKey(), List.of())))
                .toList();

        return new RunDetailsResponse(
                run.getId(),
                run.getDefinition().getId(),
                run.getStatus(),
                run.getCreatedAt(),
                run.getFinishedAt(),
                taskResponses);
    }

    private TaskEventEntity newEvent(UUID runId, UUID taskId, String type) {
        TaskEventEntity event = new TaskEventEntity();
        event.setRunId(runId);
        event.setTaskId(taskId);
        event.setType(type);
        return event;
    }
}
