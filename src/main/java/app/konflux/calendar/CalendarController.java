package app.konflux.calendar;

import app.konflux.identity.UserService;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import static app.konflux.calendar.CalendarDtos.*;

@RestController
@RequestMapping("/api/v1")
public class CalendarController {
    private final UserService users;
    private final CalendarService calendar;

    public CalendarController(UserService users, CalendarService calendar) {
        this.users = users;
        this.calendar = calendar;
    }

    @GetMapping("/calendar-items")
    public CalendarItemsResponse items(@AuthenticationPrincipal Jwt jwt,
            @RequestParam Instant from, @RequestParam Instant to) {
        return calendar.items(users.resolve(jwt), from, to);
    }

    @PostMapping("/calendar-events")
    public ResponseEntity<CalendarEvent> create(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody EventWriteRequest request) {
        CalendarEvent event = calendar.create(users.resolve(jwt), request);
        return ResponseEntity.status(HttpStatus.CREATED).header("Location", "/api/v1/calendar-events/" + event.id()).body(event);
    }

    @GetMapping("/calendar-events/{eventId}")
    public CalendarEvent get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId) {
        return calendar.get(users.resolve(jwt), eventId);
    }

    @PatchMapping("/calendar-events/{eventId}")
    public CalendarEvent update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId,
            @Valid @RequestBody EventWriteRequest request) {
        return calendar.update(users.resolve(jwt), eventId, request);
    }

    @DeleteMapping("/calendar-events/{eventId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId) {
        calendar.delete(users.resolve(jwt), eventId);
        return ResponseEntity.noContent().build();
    }
}
