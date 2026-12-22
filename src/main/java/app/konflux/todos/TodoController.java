package app.konflux.todos;

import app.konflux.identity.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import static app.konflux.todos.TodoDtos.*;

@RestController
@RequestMapping("/api/v1/todos")
public class TodoController {
    private final UserService users;
    private final TodoService todos;

    public TodoController(UserService users, TodoService todos) {
        this.users = users;
        this.todos = todos;
    }

    @GetMapping
    public TodoPage list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "all") String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return todos.list(users.resolve(jwt), status, cursor, limit);
    }

    @PostMapping
    public ResponseEntity<TodoItem> create(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateTodoRequest request) {
        TodoItem todo = todos.create(users.resolve(jwt), request);
        return ResponseEntity.status(HttpStatus.CREATED).header("Location", "/api/v1/todos/" + todo.id()).body(todo);
    }

    @PatchMapping("/{todoId}")
    public TodoItem update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID todoId,
            @Valid @RequestBody UpdateTodoRequest request) {
        return todos.update(users.resolve(jwt), todoId, request);
    }

    @DeleteMapping("/{todoId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID todoId) {
        todos.delete(users.resolve(jwt), todoId);
        return ResponseEntity.noContent().build();
    }
}
