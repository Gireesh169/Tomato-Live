package com.tomatolive.modules.support.api;

import com.tomatolive.common.api.TraceIdFilter;
import com.tomatolive.modules.auth.security.AuthenticatedUser;
import com.tomatolive.modules.support.api.dto.SupportAskRequest;
import com.tomatolive.modules.support.api.dto.SupportAskResponse;
import com.tomatolive.modules.support.service.SupportOrchestratorService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support")
@Tag(name = "AI Support", description = "Evidence-grounded AI customer support")
public class SupportController {

    private final SupportOrchestratorService orchestratorService;

    public SupportController(SupportOrchestratorService orchestratorService) {
        this.orchestratorService = orchestratorService;
    }

    @PostMapping("/ask")
    @Operation(summary = "Ask grounded support questions ('Where is my order?' / 'Why is my order late?')")
    public ResponseEntity<SupportAskResponse> ask(
            @Valid @RequestBody SupportAskRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(orchestratorService.ask(
                request, currentUser, TraceIdFilter.currentTraceId(httpRequest)));
    }
}
