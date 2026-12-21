package app.konflux.availability;

import app.konflux.identity.UserService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import static app.konflux.availability.AvailabilityDtos.*;

@RestController
@RequestMapping("/api/v1/me/availability/weekly-blocks")
public class AvailabilityController {
    private final UserService users;
    private final AvailabilityService availability;

    public AvailabilityController(UserService users, AvailabilityService availability) {
        this.users = users;
        this.availability = availability;
    }

    @GetMapping
    public WeeklyBlocksResponse get(@AuthenticationPrincipal Jwt jwt) {
        return availability.get(users.resolve(jwt));
    }

    @PutMapping
    public WeeklyBlocksResponse replace(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody ReplaceWeeklyBlocksRequest request) {
        return availability.replace(users.resolve(jwt), request);
    }
}
