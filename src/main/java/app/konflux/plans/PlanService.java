package app.konflux.plans;

import app.konflux.identity.CurrentUser;
import app.konflux.plans.PlanDtos.CandidateRequest;
import app.konflux.plans.PlanDtos.CandidateResponse;
import app.konflux.plans.PlanDtos.CandidateSlot;
import app.konflux.plans.PlanDtos.ConfirmPlanRequest;
import app.konflux.plans.PlanDtos.CreatePlanRequest;
import app.konflux.plans.PlanDtos.PlanDetail;
import app.konflux.plans.PlanDtos.PlanPage;
import app.konflux.plans.PlanDtos.PlanSlotInput;
import app.konflux.plans.PlanDtos.PlanSlotResult;
import app.konflux.plans.PlanDtos.PlanSummary;
import app.konflux.plans.PlanDtos.ReplaceResponseRequest;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PlanService {
    private final JdbcTemplate jdbc;
    private final PlanAvailabilityService availability;

    public PlanService(JdbcTemplate jdbc, PlanAvailabilityService availability) {
        this.jdbc = jdbc;
        this.availability = availability;
    }

    @Transactional(readOnly = true)
    public CandidateResponse candidates(UUID groupId, CurrentUser user, CandidateRequest request) {
        return availability.search(groupId, user.id(), request);
    }

    @Transactional
    public PlanDetail create(UUID groupId, CurrentUser user, CreatePlanRequest request) {
        requireMembership(groupId, user.id());
        validateSearchRange(request.searchFrom(), request.searchUntil());
        if (request.durationMinutes() < 30 || request.durationMinutes() > 720) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Plan duration must be between 30 and 720 minutes");
        }
        CandidateResponse possible = availability.search(groupId, user.id(), new CandidateRequest(
                request.title(), request.durationMinutes(), request.searchFrom(), request.searchUntil()));
        Set<InstantRange> candidates = possible.slots().stream()
                .map(slot -> new InstantRange(slot.startsAt(), slot.endsAt())).collect(java.util.stream.Collectors.toSet());
        Set<InstantRange> requested = new HashSet<>();
        for (PlanSlotInput slot : request.slots()) {
            InstantRange range = new InstantRange(slot.startsAt(), slot.endsAt());
            if (!requested.add(range)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Plan slots must be unique");
            if (slot.startsAt().isBefore(Instant.now()) || !slot.endsAt().isAfter(slot.startsAt())
                    || slot.endsAt().getEpochSecond() - slot.startsAt().getEpochSecond() != request.durationMinutes() * 60L) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Each slot must be in the future and match the selected duration");
            }
            if (!candidates.contains(range)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "One or more selected slots are no longer available");
            }
        }

        UUID planId = jdbc.queryForObject("""
                INSERT INTO group_plans(group_id, created_by, title, duration_minutes, search_from, search_until, status)
                VALUES (?, ?, ?, ?, ?, ?, 'voting') RETURNING id
                """, UUID.class, groupId, user.id(), request.title().trim(), request.durationMinutes(),
                request.searchFrom(), request.searchUntil());
        jdbc.update("INSERT INTO plan_participants(plan_id, user_id) SELECT ?, user_id FROM group_memberships WHERE group_id = ?",
                planId, groupId);

        List<UUID> slotIds = new ArrayList<>();
        for (PlanSlotInput slot : request.slots()) {
            slotIds.add(jdbc.queryForObject("""
                    INSERT INTO plan_slots(plan_id, starts_at, ends_at) VALUES (?, ?, ?) RETURNING id
                    """, UUID.class, planId, Timestamp.from(slot.startsAt()), Timestamp.from(slot.endsAt())));
        }
        jdbc.update("INSERT INTO plan_responses(plan_id, user_id) VALUES (?, ?)", planId, user.id());
        for (UUID slotId : slotIds) {
            jdbc.update("INSERT INTO plan_response_slots(plan_id, user_id, slot_id) VALUES (?, ?, ?)", planId, user.id(), slotId);
        }
        return detail(planId, user.id());
    }

    @Transactional(readOnly = true)
    public PlanPage list(UUID groupId, CurrentUser user, String status, String cursor, int limit) {
        requireMembership(groupId, user.id());
        if (limit < 1 || limit > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 100");
        if (status != null && !Set.of("draft", "voting", "confirmed", "cancelled").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown plan status");
        }
        PlanCursor after = cursor == null || cursor.isBlank() ? null : parseCursor(cursor);
        String statusFilter = status == null ? "" : " AND p.status = ? ";
        String cursorFilter = after == null ? "" : " AND (p.created_at, p.id) < (?, ?) ";
        List<Object> args = new ArrayList<>();
        args.add(user.id());
        args.add(user.id());
        args.add(groupId);
        if (status != null) args.add(status);
        if (after != null) {
            args.add(Timestamp.from(after.createdAt()));
            args.add(after.id());
        }
        args.add(limit + 1);
        List<PlanSummary> rows = jdbc.query("""
                SELECT p.id, p.group_id, p.created_by, p.title, p.duration_minutes, p.status,
                       p.confirmed_slot_id, p.created_at,
                       (SELECT count(*) FROM plan_slots s WHERE s.plan_id = p.id) AS slot_count,
                       (SELECT count(*) FROM plan_participants pp WHERE pp.plan_id = p.id) AS participant_count,
                       (SELECT count(*) FROM plan_responses pr WHERE pr.plan_id = p.id) AS response_count,
                       EXISTS(SELECT 1 FROM plan_participants mine WHERE mine.plan_id = p.id AND mine.user_id = ?) AS is_participant,
                       EXISTS(SELECT 1 FROM plan_responses mine WHERE mine.plan_id = p.id AND mine.user_id = ?) AS has_responded
                FROM group_plans p
                WHERE p.group_id = ?
                """ + statusFilter + cursorFilter + " ORDER BY p.created_at DESC, p.id DESC LIMIT ?", (rs, row) -> new PlanSummary(
                rs.getObject("id", UUID.class), rs.getObject("group_id", UUID.class), rs.getObject("created_by", UUID.class),
                rs.getString("title"), rs.getInt("duration_minutes"), rs.getString("status"), rs.getInt("slot_count"),
                rs.getInt("participant_count"), rs.getInt("response_count"), rs.getBoolean("is_participant"),
                rs.getBoolean("has_responded"), rs.getObject("confirmed_slot_id", UUID.class),
                rs.getTimestamp("created_at").toInstant()), args.toArray());
        boolean hasMore = rows.size() > limit;
        List<PlanSummary> data = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore ? encodeCursor(data.getLast()) : null;
        return new PlanPage(data, nextCursor);
    }

    @Transactional(readOnly = true)
    public PlanDetail get(UUID planId, CurrentUser user) {
        UUID groupId = groupIdForPlan(planId);
        requireMembership(groupId, user.id());
        return detail(planId, user.id());
    }

    @Transactional
    public PlanDetail replaceResponse(UUID planId, CurrentUser user, ReplaceResponseRequest request) {
        PlanRow plan = lockPlan(planId);
        if (!isParticipant(planId, user.id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You were not included in this plan's participant list");
        }
        if (!plan.status().equals("voting")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This plan is no longer accepting responses");
        }
        Set<UUID> unique = new HashSet<>(request.availableSlotIds());
        if (unique.size() != request.availableSlotIds().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "availableSlotIds must not contain duplicates");
        }
        if (!unique.isEmpty()) {
            String placeholders = String.join(",", java.util.Collections.nCopies(unique.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(planId);
            args.addAll(unique);
            Integer matchingSlots = jdbc.queryForObject("SELECT count(*) FROM plan_slots WHERE plan_id = ? AND id IN ("
                    + placeholders + ")", Integer.class, args.toArray());
            if (matchingSlots == null || matchingSlots != unique.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Every available slot must belong to this plan");
            }
        }
        jdbc.update("""
                INSERT INTO plan_responses(plan_id, user_id) VALUES (?, ?)
                ON CONFLICT (plan_id, user_id) DO UPDATE SET responded_at = now()
                """, planId, user.id());
        jdbc.update("DELETE FROM plan_response_slots WHERE plan_id = ? AND user_id = ?", planId, user.id());
        for (UUID slotId : unique) {
            jdbc.update("INSERT INTO plan_response_slots(plan_id, user_id, slot_id) VALUES (?, ?, ?)", planId, user.id(), slotId);
        }
        return detail(planId, user.id());
    }

    @Transactional
    public PlanDetail confirm(UUID planId, CurrentUser user, ConfirmPlanRequest request) {
        PlanRow plan = lockPlan(planId);
        if (!plan.createdBy().equals(user.id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the plan creator can confirm a slot");
        }
        if (!plan.status().equals("voting")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This plan is already finalized");
        }
        Boolean slotExists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM plan_slots WHERE plan_id = ? AND id = ?)",
                Boolean.class, planId, request.slotId());
        if (!Boolean.TRUE.equals(slotExists)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Slot does not belong to this plan");
        Integer votes = jdbc.queryForObject("SELECT count(*) FROM plan_response_slots WHERE plan_id = ? AND slot_id = ?",
                Integer.class, planId, request.slotId());
        if (votes == null || votes < 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "A slot needs at least one vote to be confirmed");
        jdbc.update("UPDATE group_plans SET status = 'confirmed', confirmed_slot_id = ?, updated_at = now() WHERE id = ?",
                request.slotId(), planId);
        return detail(planId, user.id());
    }

    private PlanDetail detail(UUID planId, UUID currentUserId) {
        PlanRow plan = jdbc.query("""
                SELECT id, group_id, created_by, title, duration_minutes, search_from, search_until, status,
                       confirmed_slot_id, created_at
                FROM group_plans WHERE id = ?
                """, (rs, row) -> new PlanRow(rs.getObject("id", UUID.class), rs.getObject("group_id", UUID.class),
                rs.getObject("created_by", UUID.class), rs.getString("title"), rs.getInt("duration_minutes"),
                rs.getObject("search_from", LocalDate.class), rs.getObject("search_until", LocalDate.class),
                rs.getString("status"), rs.getObject("confirmed_slot_id", UUID.class),
                rs.getTimestamp("created_at").toInstant()), planId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan not found"));
        boolean participant = isParticipant(planId, currentUserId);
        List<PlanSlotResult> slots = jdbc.query("""
                SELECT s.id, s.starts_at, s.ends_at, count(prs.user_id) AS vote_count
                FROM plan_slots s LEFT JOIN plan_response_slots prs ON prs.plan_id = s.plan_id AND prs.slot_id = s.id
                WHERE s.plan_id = ? GROUP BY s.id, s.starts_at, s.ends_at ORDER BY s.starts_at, s.id
                """, (rs, row) -> new PlanSlotResult(rs.getObject("id", UUID.class),
                rs.getTimestamp("starts_at").toInstant(), rs.getTimestamp("ends_at").toInstant(), rs.getInt("vote_count")), planId);
        Integer participantCount = jdbc.queryForObject("SELECT count(*) FROM plan_participants WHERE plan_id = ?", Integer.class, planId);
        Integer responseCount = jdbc.queryForObject("SELECT count(*) FROM plan_responses WHERE plan_id = ?", Integer.class, planId);
        boolean hasResponded = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM plan_responses WHERE plan_id = ? AND user_id = ?)",
                Boolean.class, planId, currentUserId);
        List<UUID> currentVotes = participant ? jdbc.query("""
                SELECT slot_id FROM plan_response_slots WHERE plan_id = ? AND user_id = ? ORDER BY slot_id
                """, (rs, row) -> rs.getObject("slot_id", UUID.class), planId, currentUserId) : List.of();
        return new PlanDetail(plan.id(), plan.groupId(), plan.createdBy(), plan.title(), plan.durationMinutes(),
                plan.searchFrom(), plan.searchUntil(), plan.status(), slots, participantCount == null ? 0 : participantCount,
                responseCount == null ? 0 : responseCount, participant, plan.createdBy().equals(currentUserId),
                hasResponded, currentVotes, plan.confirmedSlotId(), plan.createdAt());
    }

    private PlanRow lockPlan(UUID planId) {
        return jdbc.query("""
                SELECT id, group_id, created_by, title, duration_minutes, search_from, search_until, status,
                       confirmed_slot_id, created_at
                FROM group_plans WHERE id = ? FOR UPDATE
                """, (rs, row) -> new PlanRow(rs.getObject("id", UUID.class), rs.getObject("group_id", UUID.class),
                rs.getObject("created_by", UUID.class), rs.getString("title"), rs.getInt("duration_minutes"),
                rs.getObject("search_from", LocalDate.class), rs.getObject("search_until", LocalDate.class),
                rs.getString("status"), rs.getObject("confirmed_slot_id", UUID.class),
                rs.getTimestamp("created_at").toInstant()), planId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan not found"));
    }

    private UUID groupIdForPlan(UUID planId) {
        return jdbc.query("SELECT group_id FROM group_plans WHERE id = ?", (rs, row) -> rs.getObject("group_id", UUID.class), planId)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Plan not found"));
    }

    private void requireMembership(UUID groupId, UUID userId) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM group_memberships WHERE group_id = ? AND user_id = ?)",
                Boolean.class, groupId, userId);
        if (!Boolean.TRUE.equals(exists)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
    }

    private boolean isParticipant(UUID planId, UUID userId) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM plan_participants WHERE plan_id = ? AND user_id = ?)",
                Boolean.class, planId, userId);
        return Boolean.TRUE.equals(exists);
    }

    private void validateSearchRange(LocalDate from, LocalDate to) {
        if (to.isBefore(from) || to.isAfter(from.plusDays(31))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search date range must be from one to 32 calendar days");
        }
    }

    private String encodeCursor(PlanSummary plan) {
        String value = plan.createdAt() + "|" + plan.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private PlanCursor parseCursor(String cursor) {
        try {
            if (cursor.length() > 256) throw new IllegalArgumentException("cursor too long");
            String value = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = value.split("\\|", 2);
            if (parts.length != 2) throw new IllegalArgumentException("cursor format");
            return new PlanCursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (IllegalArgumentException | java.time.DateTimeException invalidCursor) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "cursor is invalid");
        }
    }

    private record InstantRange(Instant startsAt, Instant endsAt) {}
    private record PlanCursor(Instant createdAt, UUID id) {}
    private record PlanRow(UUID id, UUID groupId, UUID createdBy, String title, int durationMinutes,
            LocalDate searchFrom, LocalDate searchUntil, String status, UUID confirmedSlotId, Instant createdAt) {}
}
