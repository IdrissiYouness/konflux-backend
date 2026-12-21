package app.konflux.plans;

import app.konflux.identity.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import static app.konflux.plans.PlanDtos.*;

@RestController
@RequestMapping("/api/v1")
public class PlanController {
    private final UserService users;
    private final PlanService plans;

    public PlanController(UserService users, PlanService plans) {
        this.users = users;
        this.plans = plans;
    }

    @PostMapping("/groups/{groupId}/plan-candidates")
    public CandidateResponse candidates(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId,
            @Valid @RequestBody CandidateRequest request) {
        return plans.candidates(groupId, users.resolve(jwt), request);
    }

    @GetMapping("/groups/{groupId}/plans")
    public PlanPage list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return plans.list(groupId, users.resolve(jwt), status, cursor, limit);
    }

    @PostMapping("/groups/{groupId}/plans")
    @ResponseStatus(HttpStatus.CREATED)
    public PlanDetail create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId,
            @Valid @RequestBody CreatePlanRequest request) {
        return plans.create(groupId, users.resolve(jwt), request);
    }

    @GetMapping("/plans/{planId}")
    public PlanDetail get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID planId) {
        return plans.get(planId, users.resolve(jwt));
    }

    @PutMapping("/plans/{planId}/responses/me")
    public PlanDetail replaceResponse(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID planId,
            @Valid @RequestBody ReplaceResponseRequest request) {
        return plans.replaceResponse(planId, users.resolve(jwt), request);
    }

    @PostMapping("/plans/{planId}/confirmation")
    public PlanDetail confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID planId,
            @Valid @RequestBody ConfirmPlanRequest request) {
        return plans.confirm(planId, users.resolve(jwt), request);
    }
}
