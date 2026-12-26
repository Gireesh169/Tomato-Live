package com.tomatolive.modules.evaluation.api;

import com.tomatolive.modules.evaluation.api.dto.EvalActorsRequest;
import com.tomatolive.modules.evaluation.api.dto.EvalActorsResponse;
import com.tomatolive.modules.evaluation.service.EvalActorsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Evaluation actor bootstrap endpoint. Disabled by default; never expose in production.
 * Enable explicitly via {@code EVAL_ACTORS_ENABLED=true}.
 */
@RestController
@RequestMapping("/api/eval")
@ConditionalOnProperty(prefix = "app.eval", name = "actors-enabled", havingValue = "true")
@Tag(name = "Evaluation Actors", description = "Provisions real persisted actors when EVAL_ACTORS_ENABLED=true")
public class EvalActorsController {

    private final EvalActorsService evalActorsService;

    public EvalActorsController(EvalActorsService evalActorsService) {
        this.evalActorsService = evalActorsService;
    }

    @PostMapping("/actors")
    @Operation(summary = "Generate real persisted evaluation riders, restaurants, and customers with JWTs")
    @SecurityRequirements
    public ResponseEntity<EvalActorsResponse> createActors(@Valid @RequestBody EvalActorsRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(evalActorsService.createActors(request));
    }
}
