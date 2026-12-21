package app.konflux.plans;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PlanDtos {
    private PlanDtos() {}

    public record CandidateRequest(
            @NotBlank @Size(max = 200) String title,
            @Min(30) @Max(720) int durationMinutes,
            @NotNull LocalDate fromDate,
            @NotNull LocalDate toDate) {}

    public record CandidateSlot(Instant startsAt, Instant endsAt, int availableCount, int totalMembers) {}
    public record CandidateResponse(List<CandidateSlot> slots, int participantCount) {}

    public record PlanSlotInput(@NotNull Instant startsAt, @NotNull Instant endsAt) {}
    public record CreatePlanRequest(
            @NotBlank @Size(max = 200) String title,
            @Min(30) @Max(720) int durationMinutes,
            @NotNull LocalDate searchFrom,
            @NotNull LocalDate searchUntil,
            @NotEmpty @Size(max = 10) List<@Valid PlanSlotInput> slots) {}

    public record PlanSlotResult(UUID id, Instant startsAt, Instant endsAt, int voteCount) {}
    public record PlanDetail(
            UUID id,
            UUID groupId,
            UUID createdBy,
            String title,
            int durationMinutes,
            LocalDate searchFrom,
            LocalDate searchUntil,
            String status,
            List<PlanSlotResult> slots,
            int participantCount,
            int responseCount,
            boolean currentUserIsParticipant,
            boolean currentUserIsCreator,
            boolean currentUserHasResponded,
            List<UUID> currentUserAvailableSlotIds,
            UUID confirmedSlotId,
            Instant createdAt) {}

    public record PlanSummary(
            UUID id,
            UUID groupId,
            UUID createdBy,
            String title,
            int durationMinutes,
            String status,
            int slotCount,
            int participantCount,
            int responseCount,
            boolean currentUserIsParticipant,
            boolean currentUserHasResponded,
            UUID confirmedSlotId,
            Instant createdAt) {}
    public record PlanPage(List<PlanSummary> data, String nextCursor) {}

    public record ReplaceResponseRequest(@NotNull List<UUID> availableSlotIds) {}
    public record ConfirmPlanRequest(@NotNull UUID slotId) {}
}
