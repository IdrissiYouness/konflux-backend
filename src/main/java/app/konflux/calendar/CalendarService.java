package app.konflux.calendar;

import app.konflux.identity.CurrentUser;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static app.konflux.calendar.CalendarDtos.*;

@Service
public class CalendarService {
    private final JdbcTemplate jdbc;

    public CalendarService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public CalendarItemsResponse items(CurrentUser user, Instant from, Instant to) {
        validateRange(from, to);
        List<CalendarItem> items = new ArrayList<>(jdbc.query("""
                SELECT id, title, details, starts_at, ends_at, blocks_availability
                FROM calendar_events
                WHERE owner_id = ? AND starts_at < ? AND ends_at > ?
                ORDER BY starts_at, id
                """, (rs, row) -> new CalendarItem(
                rs.getObject("id", UUID.class), "event", rs.getObject("id", UUID.class), null,
                rs.getString("title"), rs.getString("details"), rs.getTimestamp("starts_at").toInstant(),
                rs.getTimestamp("ends_at").toInstant(), rs.getBoolean("blocks_availability")),
                user.id(), Timestamp.from(to), Timestamp.from(from)));
        items.addAll(jdbc.query("""
                SELECT p.id AS plan_id, p.group_id, p.title, s.starts_at, s.ends_at
                FROM group_memberships m
                JOIN group_plans p ON p.group_id = m.group_id AND p.status = 'confirmed'
                JOIN plan_slots s ON s.plan_id = p.id AND s.id = p.confirmed_slot_id
                WHERE m.user_id = ? AND s.starts_at < ? AND s.ends_at > ?
                ORDER BY s.starts_at, p.id
                """, (rs, row) -> new CalendarItem(
                rs.getObject("plan_id", UUID.class), "confirmed_plan", rs.getObject("plan_id", UUID.class),
                rs.getObject("group_id", UUID.class), rs.getString("title"), null,
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(), true),
                user.id(), Timestamp.from(to), Timestamp.from(from)));
        items.sort(java.util.Comparator.comparing(CalendarItem::startsAt).thenComparing(CalendarItem::id));
        return new CalendarItemsResponse(List.copyOf(items));
    }

    @Transactional
    public CalendarEvent create(CurrentUser user, EventWriteRequest request) {
        validateEvent(request.title(), request.startsAt(), request.endsAt());
        return jdbc.queryForObject("""
                INSERT INTO calendar_events(owner_id, title, details, starts_at, ends_at, blocks_availability)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id, title, details, starts_at, ends_at,
                    blocks_availability, created_at, updated_at
                """, (rs, row) -> event(rs), user.id(), request.title().trim(), cleanDetails(request.details()),
                Timestamp.from(request.startsAt()), Timestamp.from(request.endsAt()), request.blocksAvailability());
    }

    @Transactional(readOnly = true)
    public CalendarEvent get(CurrentUser user, UUID eventId) {
        return getOwnedEvent(user, eventId);
    }

    @Transactional
    public CalendarEvent update(CurrentUser user, UUID eventId, EventWriteRequest request) {
        validateEvent(request.title(), request.startsAt(), request.endsAt());
        int updated = jdbc.update("""
                UPDATE calendar_events SET title = ?, details = ?, starts_at = ?, ends_at = ?,
                    blocks_availability = ?, updated_at = now()
                WHERE id = ? AND owner_id = ?
                """, request.title().trim(), cleanDetails(request.details()), Timestamp.from(request.startsAt()),
                Timestamp.from(request.endsAt()), request.blocksAvailability(), eventId, user.id());
        if (updated == 0) throw notFound();
        return getOwnedEvent(user, eventId);
    }

    @Transactional
    public void delete(CurrentUser user, UUID eventId) {
        int deleted = jdbc.update("DELETE FROM calendar_events WHERE id = ? AND owner_id = ?", eventId, user.id());
        if (deleted == 0) throw notFound();
    }

    private CalendarEvent getOwnedEvent(CurrentUser user, UUID eventId) {
        return jdbc.query("""
                SELECT id, title, details, starts_at, ends_at, blocks_availability, created_at, updated_at
                FROM calendar_events WHERE id = ? AND owner_id = ?
                """, (rs, row) -> event(rs), eventId, user.id()).stream().findFirst().orElseThrow(CalendarService::notFound);
    }

    private static CalendarEvent event(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new CalendarEvent(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("details"),
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(),
                rs.getBoolean("blocks_availability"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static void validateRange(Instant from, Instant to) {
        if (from == null || to == null || !to.isAfter(from)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "to must be after from");
        }
        if (to.isAfter(from.plusSeconds(366L * 24 * 60 * 60))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Calendar range cannot exceed 366 days");
        }
    }

    private static void validateEvent(String title, Instant startsAt, Instant endsAt) {
        if (title == null || title.isBlank() || title.trim().length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Event title must contain 1 to 200 characters");
        }
        if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Event end must be after its start");
        }
    }

    private static String cleanDetails(String details) {
        return details == null || details.isBlank() ? null : details.trim();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Calendar event not found");
    }
}
