package app.konflux.calendar;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CalendarDtos {
    private CalendarDtos() {}

    public record EventWriteRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 4000) String details,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt,
            @NotNull Boolean blocksAvailability) {}

    public record CalendarEvent(
            UUID id,
            String title,
            String details,
            Instant startsAt,
            Instant endsAt,
            boolean blocksAvailability,
            Instant createdAt,
            Instant updatedAt) {}

    public record CalendarItem(
            UUID id,
            String sourceType,
            UUID sourceId,
            UUID groupId,
            String title,
            String details,
            Instant startsAt,
            Instant endsAt,
            boolean blocksAvailability) {}

    public record CalendarItemsResponse(List<CalendarItem> data) {}
}
