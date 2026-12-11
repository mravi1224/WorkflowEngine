package com.engine.engine_server.api;

import com.engine.engine_server.api.ApiResponses.IdResponse;
import com.engine.engine_server.api.ApiResponses.RunDetailsResponse;
import com.engine.engine_server.api.ApiResponses.RunSummaryResponse;
import com.engine.engine_server.engine.WorkflowDefinition;
import com.engine.engine_server.engine.WorkflowStep;
import com.engine.engine_server.persistence.TaskDependencyEntity;
import com.engine.engine_server.persistence.TaskDependencyRepository;
import com.engine.engine_server.persistence.TaskEventEntity;
import com.engine.engine_server.persistence.TaskEventRepository;
import com.engine.engine_server.persistence.TaskRunEntity;
import com.engine.engine_server.persistence.TaskRunRepository;
import com.engine.engine_server.persistence.WorkflowDefinitionEntity;
import com.engine.engine_server.persistence.WorkflowDefinitionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;
import com.engine.engine_server.engine.RunStatus;
import com.engine.engine_server.engine.TaskStatus;
import com.engine.engine_server.engine.EventType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WorkflowApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WorkflowDefinitionRepository definitionRepository;

    @Autowired
    private TaskRunRepository taskRunRepository;

    @Autowired
    private TaskDependencyRepository dependencyRepository;

    @Autowired
    private TaskEventRepository eventRepository;

    @Test
    void createsValidWorkflowAndRejectsCyclicWorkflow() throws Exception {
        WorkflowDefinition valid = orderWorkflow("order-" + UUID.randomUUID());

        String response = mockMvc.perform(post("/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(valid)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        IdResponse created = objectMapper.readValue(response, IdResponse.class);

        WorkflowDefinitionEntity saved = definitionRepository.findById(created.id()).orElseThrow();
        assertThat(saved.getVersion()).isEqualTo(1);
        assertThat(saved.getName()).isEqualTo(valid.name());

        UUID secondDefinitionId = createDefinition(valid);
        assertThat(definitionRepository.findById(secondDefinitionId).orElseThrow().getVersion())
                .isEqualTo(2);

        WorkflowDefinition cyclic = new WorkflowDefinition("cyclic-" + UUID.randomUUID(), List.of(
                new WorkflowStep("first", "log", List.of("second")),
                new WorkflowStep("second", "sleep", List.of("first"))));
        mockMvc.perform(post("/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cyclic)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createsRunWithInitialStatesDependenciesAndEvents() throws Exception {
        UUID definitionId = createDefinition(orderWorkflow("run-" + UUID.randomUUID()));

        String response = mockMvc.perform(post("/workflows/{id}/runs", definitionId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID runId = objectMapper.readValue(response, IdResponse.class).id();

        List<TaskRunEntity> tasks = taskRunRepository.findAllByRun_IdOrderByStepKeyAsc(runId);
        assertThat(tasks).extracting(TaskRunEntity::getStepKey)
                .containsExactly("email", "payment", "stock");
        assertThat(tasks).filteredOn(task -> List.of("stock", "payment").contains(task.getStepKey()))
                .allSatisfy(task -> {
                    assertThat(task.getStatus()).isEqualTo(TaskStatus.READY);
                    assertThat(task.getNextRunAt()).isNotNull();
                });
        assertThat(tasks).filteredOn(task -> task.getStepKey().equals("email"))
                .singleElement()
                .extracting(TaskRunEntity::getStatus)
                .isEqualTo(TaskStatus.PENDING);

        List<TaskDependencyEntity> dependencies = dependencyRepository.findAllByRunId(runId);
        assertThat(dependencies)
                .extracting(dependency -> dependency.getId().getStepKey()
                        + ":" + dependency.getId().getDependsOn())
                .containsExactly("email:payment", "email:stock");

        List<TaskEventEntity> events = eventRepository.findAllByRunIdOrderByIdAsc(runId);
        assertThat(events).extracting(TaskEventEntity::getType)
                .containsExactly(EventType.RUN_STARTED, EventType.TASK_READY, EventType.TASK_READY);
        assertThat(events.get(0).getTaskId()).isNull();
        assertThat(events.subList(1, 3)).extracting(TaskEventEntity::getTaskId)
                .containsExactlyInAnyOrderElementsOf(tasks.stream()
                        .filter(task -> task.getStatus().equals(TaskStatus.READY))
                        .map(TaskRunEntity::getId)
                        .toList());
    }

    @Test
    void listsRunsAndReturnsRunDetailsOrNotFound() throws Exception {
        UUID definitionId = createDefinition(orderWorkflow("get-" + UUID.randomUUID()));
        String response = mockMvc.perform(post("/workflows/{id}/runs", definitionId))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID runId = objectMapper.readValue(response, IdResponse.class).id();

        String listResponse = mockMvc.perform(get("/runs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readValue(listResponse, RunSummaryResponse[].class))
                .anySatisfy(run -> {
                    assertThat(run.id()).isEqualTo(runId);
                    assertThat(run.definitionId()).isEqualTo(definitionId);
                    assertThat(run.status()).isEqualTo(RunStatus.RUNNING.name());
                    assertThat(run.createdAt()).isNotNull();
                    assertThat(run.finishedAt()).isNull();
                });

        String detailsResponse = mockMvc.perform(get("/runs/{id}", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(runId.toString()))
                .andExpect(jsonPath("$.definitionId").value(definitionId.toString()))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.tasks.length()").value(3))
                .andExpect(jsonPath("$.tasks[0].stepKey").value("email"))
                .andExpect(jsonPath("$.tasks[0].status").value("PENDING"))
                .andExpect(jsonPath("$.tasks[0].attempt").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        RunDetailsResponse details = objectMapper.readValue(detailsResponse, RunDetailsResponse.class);
        assertThat(details.tasks()).extracting(task -> task.stepKey() + ":" + task.status())
                .containsExactly("email:PENDING", "payment:READY", "stock:READY");
        assertThat(details.tasks().getFirst().dependencies())
                .containsExactlyInAnyOrder("stock", "payment");

        mockMvc.perform(get("/runs/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/workflows/{id}/runs", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsUnknownAndEmptyWorkflowsAndAllowsMissingDependsOn() throws Exception {
        WorkflowDefinition unknown = new WorkflowDefinition("unknown-" + UUID.randomUUID(), List.of(
                new WorkflowStep("a", "not_registered")));
        mockMvc.perform(post("/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unknown)))
                .andExpect(status().isBadRequest());

        WorkflowDefinition empty = new WorkflowDefinition("empty-" + UUID.randomUUID(), List.of());
        mockMvc.perform(post("/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(empty)))
                .andExpect(status().isBadRequest());

        String body = """
                {"name":"missing-deps-%s","steps":[{"key":"a","handler":"log"}]}
                """.formatted(UUID.randomUUID());
        String response = mockMvc.perform(post("/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID definitionId = objectMapper.readValue(response, IdResponse.class).id();
        mockMvc.perform(post("/workflows/{id}/runs", definitionId))
                .andExpect(status().isCreated());
    }

    private UUID createDefinition(WorkflowDefinition definition) throws Exception {
        String response = mockMvc.perform(post("/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(definition)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readValue(response, IdResponse.class).id();
    }

    private WorkflowDefinition orderWorkflow(String name) {
        return new WorkflowDefinition(name, List.of(
                new WorkflowStep("stock", "log"),
                new WorkflowStep("payment", "sleep"),
                new WorkflowStep("email", "log", List.of("stock", "payment"))));
    }
}
