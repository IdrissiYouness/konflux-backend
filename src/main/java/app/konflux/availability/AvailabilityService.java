package app.konflux.availability;

import app.konflux.identity.CurrentUser;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static app.konflux.availability.AvailabilityDtos.*;

@Service
public class AvailabilityService {
    private final JdbcTemplate jdbc;

    public AvailabilityService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public WeeklyBlocksResponse get(CurrentUser user) {
        String zone = jdbc.queryForObject("SELECT time_zone FROM users WHERE id = ?", String.class, user.id());
        List<WeeklyBlock> blocks = jdbc.query("""
                SELECT id, weekday, starts_at_minute, ends_at_minute
                FROM weekly_busy_blocks WHERE user_id = ?
                ORDER BY weekday, starts_at_minute, id
                """, (rs, row) -> new WeeklyBlock(rs.getObject("id", UUID.class), rs.getInt("weekday"),
                rs.getInt("starts_at_minute"), rs.getInt("ends_at_minute")), user.id());
        return new WeeklyBlocksResponse(zone, blocks);
    }

    @Transactional
    public WeeklyBlocksResponse replace(CurrentUser user, ReplaceWeeklyBlocksRequest request) {
        ZoneId zone;
        try {
            zone = ZoneId.of(request.timeZone());
        } catch (DateTimeException invalidZone) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "timeZone must be a valid IANA time zone");
        }
        List<WeeklyBlockInput> ordered = request.blocks().stream()
                .sorted(Comparator.comparingInt(WeeklyBlockInput::weekday)
                        .thenComparingInt(WeeklyBlockInput::startsAtMinute))
                .toList();
        for (int index = 0; index < ordered.size(); index++) {
            WeeklyBlockInput block = ordered.get(index);
            if (block.endsAtMinute() <= block.startsAtMinute()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Busy block end must be after its start");
            }
            if (index > 0) {
                WeeklyBlockInput previous = ordered.get(index - 1);
                if (previous.weekday() == block.weekday() && previous.endsAtMinute() > block.startsAtMinute()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Weekly busy blocks cannot overlap");
                }
            }
        }

        jdbc.update("UPDATE users SET time_zone = ?, updated_at = now() WHERE id = ?", zone.getId(), user.id());
        jdbc.update("DELETE FROM weekly_busy_blocks WHERE user_id = ?", user.id());
        for (WeeklyBlockInput block : ordered) {
            jdbc.update("""
                    INSERT INTO weekly_busy_blocks(user_id, weekday, starts_at_minute, ends_at_minute)
                    VALUES (?, ?, ?, ?)
                    """, user.id(), block.weekday(), block.startsAtMinute(), block.endsAtMinute());
        }
        return get(user);
    }
}
