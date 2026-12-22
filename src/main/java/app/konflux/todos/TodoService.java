package app.konflux.todos;

import app.konflux.identity.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static app.konflux.todos.TodoDtos.*;

@Service
public class TodoService {
    private static final Set<String> VISIBILITIES = Set.of("hidden", "titleOnly", "public");
    private final NamedParameterJdbcTemplate jdbc;

    public TodoService(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public TodoPage list(CurrentUser user, String status, String cursor, int limit) {
        if (!Set.of("all", "open", "completed").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status must be all, open, or completed");
        }
        if (limit < 1 || limit > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 100");
        TodoCursor after = cursor == null || cursor.isBlank() ? null : decodeCursor(cursor);
        String cursorSql = after == null ? "" : "AND (t.created_at < :createdAt OR (t.created_at = :createdAt AND t.id < :cursorId))";
        String statusSql = "all".equals(status) ? "" : "AND (t.owner_id <> :userId AND t.visibility = 'titleOnly' OR t.is_completed = :isCompleted)";
        String sql = """
                SELECT t.id, t.title,
                       CASE WHEN t.owner_id = :userId OR t.visibility = 'public' THEN t.due_date ELSE NULL END AS due_date,
                       CASE WHEN t.owner_id = :userId OR t.visibility = 'public' THEN t.is_completed ELSE NULL END AS is_completed,
                       t.visibility, t.owner_id = :userId AS is_owner, t.created_at
                FROM todos t
                WHERE (t.owner_id = :userId OR (t.visibility IN ('titleOnly', 'public') AND EXISTS (
                    SELECT 1 FROM group_memberships viewer
                    JOIN group_memberships owner_membership ON owner_membership.group_id = viewer.group_id
                    WHERE viewer.user_id = :userId AND owner_membership.user_id = t.owner_id
                )))
                """ + statusSql + "\n" + cursorSql + "\nORDER BY t.created_at DESC, t.id DESC LIMIT :fetchLimit";
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("userId", user.id()).addValue("fetchLimit", limit + 1)
                .addValue("isCompleted", "completed".equals(status));
        if (after != null) parameters.addValue("createdAt", Timestamp.from(after.createdAt())).addValue("cursorId", after.id());
        List<TodoRow> rows = jdbc.query(sql, parameters, (rs, row) -> new TodoRow(
                new TodoItem(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getObject("due_date", LocalDate.class), (Boolean) rs.getObject("is_completed"),
                        rs.getString("visibility"), rs.getBoolean("is_owner")),
                rs.getTimestamp("created_at").toInstant()));
        boolean hasMore = rows.size() > limit;
        List<TodoRow> pageRows = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore ? encodeCursor(pageRows.getLast()) : null;
        return new TodoPage(pageRows.stream().map(TodoRow::item).toList(), nextCursor);
    }

    @Transactional
    public TodoItem create(CurrentUser user, CreateTodoRequest request) {
        validateTitleAndVisibility(request.title(), request.visibility());
        return jdbc.getJdbcTemplate().queryForObject("""
                INSERT INTO todos(owner_id, title, due_date, is_completed, visibility)
                VALUES (?, ?, ?, false, ?) RETURNING id, title, due_date, is_completed, visibility
                """, (rs, row) -> new TodoItem(rs.getObject("id", UUID.class), rs.getString("title"),
                rs.getObject("due_date", LocalDate.class), rs.getBoolean("is_completed"), rs.getString("visibility"), true),
                user.id(), request.title().trim(), request.dueDate(), request.visibility());
    }

    @Transactional
    public TodoItem update(CurrentUser user, UUID todoId, UpdateTodoRequest request) {
        validateTitleAndVisibility(request.title(), request.visibility());
        int updated = jdbc.getJdbcTemplate().update("""
                UPDATE todos SET title = ?, due_date = ?, visibility = ?, is_completed = ?, updated_at = now()
                WHERE id = ? AND owner_id = ?
                """, request.title().trim(), request.dueDate(), request.visibility(), request.isCompleted(), todoId, user.id());
        if (updated == 0) throw notFound();
        return jdbc.getJdbcTemplate().query("""
                SELECT id, title, due_date, is_completed, visibility
                FROM todos WHERE id = ? AND owner_id = ?
                """, (rs, row) -> new TodoItem(rs.getObject("id", UUID.class), rs.getString("title"),
                rs.getObject("due_date", LocalDate.class), rs.getBoolean("is_completed"), rs.getString("visibility"), true),
                todoId, user.id()).getFirst();
    }

    @Transactional
    public void delete(CurrentUser user, UUID todoId) {
        int deleted = jdbc.getJdbcTemplate().update("DELETE FROM todos WHERE id = ? AND owner_id = ?", todoId, user.id());
        if (deleted == 0) throw notFound();
    }

    private static void validateTitleAndVisibility(String title, String visibility) {
        if (title == null || title.isBlank() || title.trim().length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "To-do title must contain 1 to 200 characters");
        }
        if (!VISIBILITIES.contains(visibility)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "visibility must be hidden, titleOnly, or public");
        }
    }

    private static String encodeCursor(TodoRow row) {
        String value = row.createdAt() + "|" + row.item().id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static TodoCursor decodeCursor(String encoded) {
        try {
            if (encoded.length() > 256) throw new IllegalArgumentException("cursor too long");
            String[] parts = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8).split("\\|", 2);
            if (parts.length != 2) throw new IllegalArgumentException("cursor format");
            return new TodoCursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (RuntimeException invalidCursor) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "cursor is invalid");
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "To-do not found");
    }

    private record TodoCursor(Instant createdAt, UUID id) {}
    private record TodoRow(TodoItem item, Instant createdAt) {}
}
