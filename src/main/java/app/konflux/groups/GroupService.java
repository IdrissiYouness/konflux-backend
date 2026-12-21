package app.konflux.groups;

import app.konflux.identity.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static app.konflux.groups.GroupDtos.*;

@Service
public class GroupService {
    private final JdbcTemplate jdbc;
    private final SecureRandom secureRandom = new SecureRandom();

    public GroupService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public CreatedGroupResponse create(CurrentUser user, CreateGroupRequest request) {
        String visibility = request.availabilityVisibility() == null ? "busy_only" : request.availabilityVisibility();
        UUID groupId = jdbc.queryForObject("INSERT INTO groups(name, created_by) VALUES (?, ?) RETURNING id",
                UUID.class, request.name().trim(), user.id());
        jdbc.update("INSERT INTO group_memberships(group_id, user_id, role, availability_visibility) VALUES (?, ?, 'owner', ?)", groupId, user.id(), visibility);
        InviteResponse invite = createInvite(groupId, user.id());
        return new CreatedGroupResponse(get(groupId, user), invite);
    }

    @Transactional(readOnly = true)
    public List<GroupSummary> list(CurrentUser user) {
        return jdbc.query("""
                SELECT g.id, g.name, m.role, m.availability_visibility, g.created_at,
                       (SELECT count(*) FROM group_memberships mc WHERE mc.group_id = g.id) AS member_count,
                       (SELECT count(*) FROM group_plans p
                         WHERE p.group_id = g.id AND p.status = 'voting'
                           AND EXISTS (SELECT 1 FROM plan_participants pp WHERE pp.plan_id = p.id AND pp.user_id = m.user_id)
                           AND NOT EXISTS (SELECT 1 FROM plan_responses pr WHERE pr.plan_id = p.id AND pr.user_id = m.user_id)) AS pending_plan_count,
                       (SELECT s.starts_at FROM group_plans p JOIN plan_slots s
                            ON s.plan_id = p.id AND s.id = p.confirmed_slot_id
                         WHERE p.group_id = g.id AND p.status = 'confirmed' AND s.starts_at >= now()
                         ORDER BY s.starts_at LIMIT 1) AS next_confirmed_plan_starts_at
                FROM groups g JOIN group_memberships m ON m.group_id=g.id
                WHERE m.user_id=? ORDER BY g.created_at DESC, g.id
                """, (rs, row) -> new GroupSummary(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("role"),
                rs.getString("availability_visibility"), rs.getTimestamp("created_at").toInstant(),
                rs.getInt("member_count"), rs.getInt("pending_plan_count"),
                rs.getTimestamp("next_confirmed_plan_starts_at") == null ? null : rs.getTimestamp("next_confirmed_plan_starts_at").toInstant()), user.id());
    }

    @Transactional(readOnly = true)
    public GroupDetail get(UUID groupId, CurrentUser user) {
        GroupSummary group = jdbc.query("""
                SELECT g.id, g.name, m.role, m.availability_visibility, g.created_at,
                       (SELECT count(*) FROM group_memberships mc WHERE mc.group_id = g.id) AS member_count,
                       (SELECT count(*) FROM group_plans p
                         WHERE p.group_id = g.id AND p.status = 'voting'
                           AND EXISTS (SELECT 1 FROM plan_participants pp WHERE pp.plan_id = p.id AND pp.user_id = m.user_id)
                           AND NOT EXISTS (SELECT 1 FROM plan_responses pr WHERE pr.plan_id = p.id AND pr.user_id = m.user_id)) AS pending_plan_count,
                       (SELECT s.starts_at FROM group_plans p JOIN plan_slots s
                            ON s.plan_id = p.id AND s.id = p.confirmed_slot_id
                         WHERE p.group_id = g.id AND p.status = 'confirmed' AND s.starts_at >= now()
                         ORDER BY s.starts_at LIMIT 1) AS next_confirmed_plan_starts_at
                FROM groups g JOIN group_memberships m ON m.group_id=g.id
                WHERE g.id=? AND m.user_id=?
                """, (rs, row) -> new GroupSummary(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("role"),
                rs.getString("availability_visibility"), rs.getTimestamp("created_at").toInstant(),
                rs.getInt("member_count"), rs.getInt("pending_plan_count"),
                rs.getTimestamp("next_confirmed_plan_starts_at") == null ? null : rs.getTimestamp("next_confirmed_plan_starts_at").toInstant()), groupId, user.id())
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));
        List<MemberSummary> members = jdbc.query("""
                SELECT u.id, u.display_name, u.avatar_url, m.availability_visibility, m.joined_at
                FROM group_memberships m JOIN users u ON u.id=m.user_id
                WHERE m.group_id=? ORDER BY m.joined_at, u.id
                """, (rs, row) -> new MemberSummary(rs.getObject("id", UUID.class), rs.getString("display_name"),
                rs.getString("avatar_url"), rs.getString("availability_visibility"), rs.getTimestamp("joined_at").toInstant()), groupId);
        return new GroupDetail(group.id(), group.name(), group.role(), group.availabilityVisibility(), group.createdAt(),
                group.memberCount(), group.pendingPlanCount(), group.nextConfirmedPlanStartsAt(), members);
    }

    @Transactional
    public InviteResponse invite(UUID groupId, CurrentUser user) {
        requireMember(groupId, user.id());
        return createInvite(groupId, user.id());
    }

    @Transactional
    public MembershipResponse join(JoinGroupRequest request, CurrentUser user) {
        String visibility = request.availabilityVisibility() == null ? "busy_only" : request.availabilityVisibility();
        String codeHash = hash(request.inviteCode());
        UUID groupId = jdbc.query("""
                SELECT group_id FROM group_invites
                WHERE code_hash=? AND revoked_at IS NULL AND (expires_at IS NULL OR expires_at > now())
                """, (rs, row) -> rs.getObject("group_id", UUID.class), codeHash).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invite is invalid or expired"));
        try {
            Instant joinedAt = jdbc.queryForObject("""
                    INSERT INTO group_memberships(group_id,user_id,role,availability_visibility)
                    VALUES (?, ?, 'member', ?) RETURNING joined_at
                    """, (rs, row) -> rs.getTimestamp(1).toInstant(), groupId, user.id(), visibility);
            return new MembershipResponse(groupId, user.id(), "member", joinedAt);
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Already a member of this group");
        }
    }

    @Transactional
    public void updateVisibility(UUID groupId, CurrentUser user, String visibility) {
        int updated = jdbc.update("UPDATE group_memberships SET availability_visibility=? WHERE group_id=? AND user_id=?", visibility, groupId, user.id());
        if (updated == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group membership not found");
    }

    private InviteResponse createInvite(UUID groupId, UUID userId) {
        byte[] random = new byte[24]; secureRandom.nextBytes(random);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        Instant created = Instant.now();
        UUID inviteId = jdbc.queryForObject("INSERT INTO group_invites(group_id,created_by,code_hash) VALUES (?, ?, ?) RETURNING id",
                UUID.class, groupId, userId, hash(code));
        return new InviteResponse(inviteId, groupId, code, null);
    }

    private void requireMember(UUID groupId, UUID userId) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM group_memberships WHERE group_id=? AND user_id=?)", Boolean.class, groupId, userId);
        if (!Boolean.TRUE.equals(exists)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found");
    }

    private String hash(String code) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
