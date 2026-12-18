package app.konflux.groups;

import app.konflux.identity.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import static app.konflux.groups.GroupDtos.*;

@RestController
@RequestMapping("/api/v1")
public class GroupController {
    private final UserService users;
    private final GroupService groups;
    public GroupController(UserService users, GroupService groups) { this.users = users; this.groups = groups; }

    @GetMapping("/groups")
    public List<GroupSummary> list(@AuthenticationPrincipal Jwt jwt) { return groups.list(users.resolve(jwt)); }

    @PostMapping("/groups")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedGroupResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateGroupRequest request) {
        return groups.create(users.resolve(jwt), request);
    }

    @GetMapping("/groups/{groupId}")
    public GroupDetail get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId) { return groups.get(groupId, users.resolve(jwt)); }

    @PostMapping("/groups/{groupId}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public InviteResponse invite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId) { return groups.invite(groupId, users.resolve(jwt)); }

    @PostMapping("/group-memberships")
    @ResponseStatus(HttpStatus.CREATED)
    public MembershipResponse join(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody JoinGroupRequest request) {
        return groups.join(request, users.resolve(jwt));
    }

    public record VisibilityRequest(@NotBlank @Pattern(regexp = "hidden|busy_only|titles|full") String availabilityVisibility) {}

    @PatchMapping("/groups/{groupId}/members/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateVisibility(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID groupId, @Valid @RequestBody VisibilityRequest request) {
        groups.updateVisibility(groupId, users.resolve(jwt), request.availabilityVisibility());
    }
}
