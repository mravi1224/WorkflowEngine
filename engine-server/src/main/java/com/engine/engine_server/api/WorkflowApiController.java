package com.engine.engine_server.api;

import com.engine.engine_server.api.ApiResponses.IdResponse;
import com.engine.engine_server.api.ApiResponses.RunDetailsResponse;
import com.engine.engine_server.api.ApiResponses.RunSummaryResponse;
import com.engine.engine_server.engine.WorkflowDefinition;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@Profile("!worker")
public class WorkflowApiController {

    private final WorkflowService workflowService;

    public WorkflowApiController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping("/workflows")
    public ResponseEntity<IdResponse> createWorkflow(
            @RequestBody WorkflowDefinition definition) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new IdResponse(workflowService.createDefinition(definition)));
    }

    @PostMapping("/workflows/{id}/runs")
    public ResponseEntity<IdResponse> createRun(@PathVariable UUID id) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new IdResponse(workflowService.createRun(id)));
    }

    @GetMapping("/runs")
    public List<RunSummaryResponse> listRuns() {
        return workflowService.listRuns();
    }

    @GetMapping("/runs/{id}")
    public RunDetailsResponse getRun(@PathVariable UUID id) {
        return workflowService.getRun(id);
    }
}
