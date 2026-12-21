package app.konflux.availability;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class AvailabilityDtos {
    private AvailabilityDtos() {}

    public record WeeklyBlockInput(
            @Min(1) @Max(7) int weekday,
            @Min(0) @Max(1439) int startsAtMinute,
            @Min(1) @Max(1440) int endsAtMinute) {}

    public record ReplaceWeeklyBlocksRequest(
            @NotBlank @Size(max = 100) String timeZone,
            @NotNull @Size(max = 100) List<@Valid WeeklyBlockInput> blocks) {}

    public record WeeklyBlock(UUID id, int weekday, int startsAtMinute, int endsAtMinute) {}
    public record WeeklyBlocksResponse(String timeZone, List<WeeklyBlock> blocks) {}
}
