package app.konflux.plans;

import app.konflux.plans.PlanDtos.CandidateRequest;
import app.konflux.plans.PlanDtos.CandidateResponse;
import app.konflux.plans.PlanDtos.CandidateSlot;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PlanAvailabilityService {
    private static final int START_MINUTE = 9 * 60;
    private static final int END_MINUTE = 22 * 60;
    private static final int STEP_MINUTES = 60;
    private static final int MAX_SEARCH_DAYS = 31;
    private static final int MAX_RESULTS = 10;
    private static final int MAX_RESULTS_PER_DAY = 3;

    private final JdbcTemplate jdbc;

    public PlanAvailabilityService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public CandidateResponse search(UUID groupId, UUID callerId, CandidateRequest request) {
        validateRange(request.fromDate(), request.toDate());
        List<Member> members = members(groupId, callerId);
        ZoneId searchZone = members.stream().filter(member -> member.userId().equals(callerId))
                .map(member -> ZoneId.of(member.timeZone())).findFirst().orElse(ZoneId.of("UTC"));
        Instant now = Instant.now();
        Instant rangeStart = request.fromDate().atStartOfDay(searchZone).toInstant();
        Instant rangeEnd = request.toDate().plusDays(1).atStartOfDay(searchZone).toInstant();
        Map<UUID, List<WeeklyBlock>> weekly = weeklyBlocks(members);
        Map<UUID, List<BusyInterval>> events = eventIntervals(members, rangeStart, rangeEnd);
        Map<UUID, List<BusyInterval>> confirmed = confirmedPlanIntervals(members, rangeStart, rangeEnd);

        List<CandidateSlot> candidates = new ArrayList<>();
        for (LocalDate day = request.fromDate(); !day.isAfter(request.toDate()); day = day.plusDays(1)) {
            for (int minute = START_MINUTE; minute + request.durationMinutes() <= END_MINUTE; minute += STEP_MINUTES) {
                ZonedDateTime localStart = day.atTime(minute / 60, minute % 60).atZone(searchZone);
                Instant startsAt = localStart.toInstant();
                Instant endsAt = startsAt.plusSeconds(request.durationMinutes() * 60L);
                if (!startsAt.isAfter(now)) continue;
                int available = 0;
                for (Member member : members) {
                    boolean hiddenFromOtherMembers = member.visibility().equals("hidden") && !member.userId().equals(callerId);
                    if (!hiddenFromOtherMembers && !isBusy(member, startsAt, endsAt,
                            weekly.getOrDefault(member.userId(), List.of()),
                            events.getOrDefault(member.userId(), List.of()),
                            confirmed.getOrDefault(member.userId(), List.of()))) {
                        available++;
                    }
                }
                if (available > 0) candidates.add(new CandidateSlot(startsAt, endsAt, available, members.size()));
            }
        }

        candidates.sort(Comparator.comparingInt(CandidateSlot::availableCount).reversed()
                .thenComparing(CandidateSlot::startsAt));
        Map<LocalDate, Integer> perDay = new HashMap<>();
        List<CandidateSlot> shortlist = new ArrayList<>();
        for (CandidateSlot candidate : candidates) {
            LocalDate date = candidate.startsAt().atZone(searchZone).toLocalDate();
            int count = perDay.getOrDefault(date, 0);
            if (count >= MAX_RESULTS_PER_DAY) continue;
            shortlist.add(candidate);
            perDay.put(date, count + 1);
            if (shortlist.size() == MAX_RESULTS) break;
        }
        return new CandidateResponse(shortlist, members.size());
    }

    static boolean overlaps(Instant start, Instant end, Instant busyStart, Instant busyEnd) {
        return start.isBefore(busyEnd) && end.isAfter(busyStart);
    }

    private boolean isBusy(Member member, Instant startsAt, Instant endsAt, List<WeeklyBlock> blocks,
            List<BusyInterval> events, List<BusyInterval> confirmed) {
        if (events.stream().anyMatch(interval -> overlaps(startsAt, endsAt, interval.startsAt(), interval.endsAt()))) return true;
        if (confirmed.stream().anyMatch(interval -> overlaps(startsAt, endsAt, interval.startsAt(), interval.endsAt()))) return true;

        ZoneId zone = ZoneId.of(member.timeZone());
        ZonedDateTime localStart = startsAt.atZone(zone);
        ZonedDateTime localEnd = endsAt.atZone(zone);
        LocalDate lastDate = localEnd.toLocalTime().equals(LocalTime.MIDNIGHT)
                ? localEnd.toLocalDate().minusDays(1) : localEnd.toLocalDate();
        for (LocalDate date = localStart.toLocalDate(); !date.isAfter(lastDate); date = date.plusDays(1)) {
            int segmentStart = date.equals(localStart.toLocalDate())
                    ? localStart.getHour() * 60 + localStart.getMinute() : 0;
            int segmentEnd = date.equals(localEnd.toLocalDate()) && !localEnd.toLocalTime().equals(LocalTime.MIDNIGHT)
                    ? localEnd.getHour() * 60 + localEnd.getMinute() : 1440;
            int weekday = date.getDayOfWeek().getValue();
            for (WeeklyBlock block : blocks) {
                if (block.weekday() == weekday && segmentStart < block.endsAtMinute()
                        && segmentEnd > block.startsAtMinute()) return true;
            }
        }
        return false;
    }

    private List<Member> members(UUID groupId, UUID callerId) {
        List<Member> members = jdbc.query("""
                SELECT m.user_id, m.availability_visibility, u.time_zone
                FROM group_memberships m JOIN users u ON u.id = m.user_id
                WHERE m.group_id = ? ORDER BY m.joined_at, m.user_id
                """, (rs, row) -> new Member(rs.getObject("user_id", UUID.class),
                rs.getString("availability_visibility"), rs.getString("time_zone")), groupId);
        if (members.isEmpty() || members.stream().noneMatch(member -> member.userId().equals(callerId))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
        }
        return members;
    }

    private Map<UUID, List<WeeklyBlock>> weeklyBlocks(List<Member> members) {
        Map<UUID, List<WeeklyBlock>> result = new HashMap<>();
        for (Member member : members) result.put(member.userId(), new ArrayList<>());
        if (members.isEmpty()) return result;
        String placeholders = String.join(",", java.util.Collections.nCopies(members.size(), "?"));
        Object[] ids = members.stream().map(Member::userId).toArray();
        jdbc.query("SELECT user_id, weekday, starts_at_minute, ends_at_minute FROM weekly_busy_blocks WHERE user_id IN ("
                + placeholders + ")", (RowCallbackHandler) rs -> result.get(rs.getObject("user_id", UUID.class)).add(
                        new WeeklyBlock(rs.getInt("weekday"), rs.getInt("starts_at_minute"), rs.getInt("ends_at_minute"))), ids);
        return result;
    }

    private Map<UUID, List<BusyInterval>> eventIntervals(List<Member> members, Instant from, Instant to) {
        Map<UUID, List<BusyInterval>> result = emptyIntervalMap(members);
        String placeholders = String.join(",", java.util.Collections.nCopies(members.size(), "?"));
        Object[] ids = new Object[members.size() + 2];
        for (int i = 0; i < members.size(); i++) ids[i] = members.get(i).userId();
        ids[members.size()] = Timestamp.from(to);
        ids[members.size() + 1] = Timestamp.from(from);
        jdbc.query("""
                SELECT owner_id, starts_at, ends_at FROM calendar_events
                WHERE owner_id IN (""" + placeholders + ") AND blocks_availability = true AND starts_at < ? AND ends_at > ?",
                (RowCallbackHandler) rs -> result.get(rs.getObject("owner_id", UUID.class)).add(new BusyInterval(
                        rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant())), ids);
        return result;
    }

    private Map<UUID, List<BusyInterval>> confirmedPlanIntervals(List<Member> members, Instant from, Instant to) {
        Map<UUID, List<BusyInterval>> result = emptyIntervalMap(members);
        String placeholders = String.join(",", java.util.Collections.nCopies(members.size(), "?"));
        Object[] ids = new Object[members.size() + 2];
        for (int i = 0; i < members.size(); i++) ids[i] = members.get(i).userId();
        ids[members.size()] = Timestamp.from(to);
        ids[members.size() + 1] = Timestamp.from(from);
        jdbc.query("""
                SELECT pp.user_id, s.starts_at, s.ends_at FROM plan_participants pp
                JOIN group_plans p ON p.id = pp.plan_id
                JOIN plan_slots s ON s.plan_id = p.id AND s.id = p.confirmed_slot_id
                WHERE pp.user_id IN (""" + placeholders + ") AND p.status = 'confirmed' AND s.starts_at < ? AND s.ends_at > ?",
                (RowCallbackHandler) rs -> result.get(rs.getObject("user_id", UUID.class)).add(new BusyInterval(
                        rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant())), ids);
        return result;
    }

    private Map<UUID, List<BusyInterval>> emptyIntervalMap(List<Member> members) {
        Map<UUID, List<BusyInterval>> result = new HashMap<>();
        for (Member member : members) result.put(member.userId(), new ArrayList<>());
        return result;
    }

    private void validateRange(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "toDate must be on or after fromDate");
        if (to.isAfter(from.plusDays(MAX_SEARCH_DAYS))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Availability search cannot exceed 32 calendar days");
        }
    }

    private record Member(UUID userId, String visibility, String timeZone) {}
    private record WeeklyBlock(int weekday, int startsAtMinute, int endsAtMinute) {}
    private record BusyInterval(Instant startsAt, Instant endsAt) {}
}
