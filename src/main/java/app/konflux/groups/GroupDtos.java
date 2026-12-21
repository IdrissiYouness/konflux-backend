package app.konflux.groups;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class GroupDtos {
    private GroupDtos() {}
    public record CreateGroupRequest(@NotBlank @Size(max = 100) String name,
            @Pattern(regexp = "hidden|busy_only|titles|full") String availabilityVisibility) {}
    public record JoinGroupRequest(@NotBlank String inviteCode,
            @Pattern(regexp = "hidden|busy_only|titles|full") String availabilityVisibility) {}
    public record GroupSummary(UUID id, String name, String role, String availabilityVisibility, Instant createdAt,
            int memberCount, int pendingPlanCount, Instant nextConfirmedPlanStartsAt) {}
    public record GroupDetail(UUID id, String name, String role, String availabilityVisibility, Instant createdAt,
            int memberCount, int pendingPlanCount, Instant nextConfirmedPlanStartsAt, List<MemberSummary> members) {}
    public record CreatedGroupResponse(GroupDetail group, InviteResponse invite) {}
    public record MemberSummary(UUID id, String displayName, String avatarUrl, String availabilityVisibility, Instant joinedAt) {}
    public record InviteResponse(UUID id, UUID groupId, String inviteCode, Instant expiresAt) {}
    public record MembershipResponse(UUID groupId, UUID userId, String role, Instant joinedAt) {}
}
