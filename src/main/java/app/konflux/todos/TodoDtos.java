package app.konflux.todos;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class TodoDtos {
    private TodoDtos() {}

    public record CreateTodoRequest(
            @NotBlank @Size(max = 200) String title,
            LocalDate dueDate,
            @NotNull String visibility) {}

    public record UpdateTodoRequest(
            @NotBlank @Size(max = 200) String title,
            LocalDate dueDate,
            @NotNull String visibility,
            @NotNull Boolean isCompleted) {}

    public record TodoItem(
            UUID id,
            String title,
            LocalDate dueDate,
            Boolean isCompleted,
            String visibility,
            boolean isOwner) {}

    public record TodoPage(List<TodoItem> data, String nextCursor) {}
}
