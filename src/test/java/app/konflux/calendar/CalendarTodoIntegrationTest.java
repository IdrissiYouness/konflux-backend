package app.konflux.calendar;

import app.konflux.groups.GroupService;
import app.konflux.identity.CurrentUser;
import app.konflux.todos.TodoDtos.CreateTodoRequest;
import app.konflux.todos.TodoDtos.UpdateTodoRequest;
import app.konflux.todos.TodoService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static app.konflux.groups.GroupDtos.CreateGroupRequest;
import static app.konflux.groups.GroupDtos.JoinGroupRequest;
import static app.konflux.calendar.CalendarDtos.EventWriteRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@TestPropertySource(properties = "management.endpoint.health.show-details=never")
@Transactional
class CalendarTodoIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired GroupService groups;
    @Autowired CalendarService calendar;
    @Autowired TodoService todos;

    @Test
    void calendarItemsCombineOwnedEventsAndConfirmedPlansWithoutDuplicateEvents() {
        CurrentUser owner = createUser("Calendar owner");
        CurrentUser groupMember = createUser("Calendar member");
        var created = groups.create(owner, new CreateGroupRequest("Calendar group", "busy_only"));
        groups.join(new JoinGroupRequest(created.invite().inviteCode(), "busy_only"), groupMember);

        Instant startsAt = Instant.now().plusSeconds(86_400).truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        Instant endsAt = startsAt.plusSeconds(3_600);
        var event = calendar.create(owner, new EventWriteRequest("Lecture", "Room B12", startsAt, endsAt, true));
        assertThat(calendar.get(owner, event.id()).title()).isEqualTo("Lecture");
        assertThat(calendar.items(owner, startsAt.plusSeconds(900), endsAt.plusSeconds(900)).data())
                .extracting(item -> item.sourceType()).contains("event");
        assertThat(calendar.items(groupMember, startsAt.minusSeconds(60), endsAt.plusSeconds(60)).data())
                .extracting(item -> item.sourceType()).doesNotContain("event");

        Instant planStartsAt = startsAt.plusSeconds(7_200);
        Instant planEndsAt = planStartsAt.plusSeconds(5_400);
        UUID planId = jdbc.queryForObject("""
                INSERT INTO group_plans(group_id, created_by, title, duration_minutes, search_from, search_until)
                VALUES (?, ?, 'Group lunch', 90, ?, ?) RETURNING id
                """, UUID.class, created.group().id(), owner.id(), LocalDate.now(), LocalDate.now().plusDays(2));
        UUID slotId = jdbc.queryForObject("""
                INSERT INTO plan_slots(plan_id, starts_at, ends_at) VALUES (?, ?, ?) RETURNING id
                """, UUID.class, planId, Timestamp.from(planStartsAt), Timestamp.from(planEndsAt));
        jdbc.update("UPDATE group_plans SET status = 'confirmed', confirmed_slot_id = ? WHERE id = ?", slotId, planId);

        var ownerItems = calendar.items(owner, startsAt.minusSeconds(60), planEndsAt.plusSeconds(60)).data();
        assertThat(ownerItems).extracting(item -> item.sourceType()).containsExactly("event", "confirmed_plan");
        var memberItems = calendar.items(groupMember, startsAt.minusSeconds(60), planEndsAt.plusSeconds(60)).data();
        assertThat(memberItems).extracting(item -> item.sourceType()).containsExactly("confirmed_plan");
        assertThat(memberItems.getLast().groupId()).isEqualTo(created.group().id());
        assertThat(memberItems.getLast().title()).isEqualTo("Group lunch");

        var updated = calendar.update(owner, event.id(),
                new EventWriteRequest("Updated lecture", null, startsAt, endsAt.plusSeconds(600), false));
        assertThat(updated.title()).isEqualTo("Updated lecture");
        assertThat(updated.details()).isNull();
        assertThat(updated.blocksAvailability()).isFalse();
        assertThatThrownBy(() -> calendar.update(groupMember, event.id(),
                new EventWriteRequest("Changed by member", null, startsAt, endsAt, true)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Calendar event not found");
        assertThatThrownBy(() -> calendar.delete(groupMember, event.id()))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Calendar event not found");
        assertThatThrownBy(() -> calendar.get(groupMember, event.id()))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Calendar event not found");
        assertThatThrownBy(() -> calendar.create(owner,
                new EventWriteRequest("Invalid interval", null, endsAt, startsAt, true)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("Event end must be after its start");
        calendar.delete(owner, event.id());
        assertThat(calendar.items(owner, startsAt.minusSeconds(60), endsAt.plusSeconds(60)).data())
                .extracting(item -> item.sourceType()).doesNotContain("event");
    }

    @Test
    void todoVisibilityKeepsPrivateDataPrivateAndUpdatesAreOwnerOnly() {
        CurrentUser owner = createUser("Todo owner");
        CurrentUser member = createUser("Todo member");
        CurrentUser outsider = createUser("Todo outsider");
        var created = groups.create(owner, new CreateGroupRequest("Todo group", "busy_only"));
        groups.join(new JoinGroupRequest(created.invite().inviteCode(), "busy_only"), member);

        LocalDate dueDate = LocalDate.now().plusDays(3);
        var hidden = todos.create(owner, new CreateTodoRequest("Private task", dueDate, "hidden"));
        var titleOnly = todos.create(owner, new CreateTodoRequest("Shared title", dueDate, "titleOnly"));
        var publicTodo = todos.create(owner, new CreateTodoRequest("Shared details", dueDate, "public"));
        var memberPage = todos.list(member, "all", null, 100);
        assertThat(memberPage.data()).extracting(item -> item.id()).containsExactlyInAnyOrder(titleOnly.id(), publicTodo.id());
        var sharedTitle = memberPage.data().stream().filter(item -> item.id().equals(titleOnly.id())).findFirst().orElseThrow();
        assertThat(sharedTitle.dueDate()).isNull();
        assertThat(sharedTitle.isCompleted()).isNull();
        assertThat(sharedTitle.isOwner()).isFalse();
        var sharedPublic = memberPage.data().stream().filter(item -> item.id().equals(publicTodo.id())).findFirst().orElseThrow();
        assertThat(sharedPublic.dueDate()).isEqualTo(dueDate);
        assertThat(sharedPublic.isCompleted()).isFalse();

        var ownerPage = todos.list(owner, "all", null, 100);
        assertThat(ownerPage.data()).extracting(item -> item.id()).contains(hidden.id());
        assertThat(ownerPage.data().stream().filter(item -> item.id().equals(hidden.id())).findFirst().orElseThrow().dueDate())
                .isEqualTo(dueDate);
        assertThat(todos.list(outsider, "all", null, 100).data()).isEmpty();

        var changed = todos.update(owner, hidden.id(),
                new UpdateTodoRequest("Private task complete", null, "hidden", true));
        assertThat(changed.isCompleted()).isTrue();
        assertThat(changed.dueDate()).isNull();
        assertThatThrownBy(() -> todos.update(member, hidden.id(),
                new UpdateTodoRequest("Unauthorized", null, "public", true)))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("To-do not found");
        assertThatThrownBy(() -> todos.delete(member, publicTodo.id()))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("To-do not found");
        todos.delete(owner, publicTodo.id());
        assertThat(todos.list(member, "all", null, 100).data()).extracting(item -> item.id()).containsOnly(titleOnly.id());
    }

    @Test
    void todoCursorPagesAreStableAndStatusFilterDoesNotExposeTitleOnlyCompletion() {
        CurrentUser owner = createUser("Paging owner");
        CurrentUser member = createUser("Paging member");
        var created = groups.create(owner, new CreateGroupRequest("Paging group", "busy_only"));
        groups.join(new JoinGroupRequest(created.invite().inviteCode(), "busy_only"), member);
        todos.create(owner, new CreateTodoRequest("Shared open", null, "titleOnly"));
        todos.create(owner, new CreateTodoRequest("Shared completed", null, "titleOnly"));
        var completed = todos.list(owner, "all", null, 100).data().stream()
                .filter(item -> item.title().equals("Shared completed")).findFirst().orElseThrow();
        todos.update(owner, completed.id(), new UpdateTodoRequest("Shared completed", null, "titleOnly", true));

        var first = todos.list(member, "open", null, 1);
        assertThat(first.data()).hasSize(1);
        assertThat(first.data().getFirst().isCompleted()).isNull();
        assertThat(first.nextCursor()).isNotBlank();
        var second = todos.list(member, "completed", first.nextCursor(), 1);
        assertThat(second.data()).hasSize(1);
        assertThat(second.data().getFirst().isCompleted()).isNull();
        assertThat(second.nextCursor()).isNull();
        assertThat(second.data().getFirst().id()).isNotEqualTo(first.data().getFirst().id());
    }

    private CurrentUser createUser(String name) {
        String clerkId = "test_" + UUID.randomUUID();
        UUID id = jdbc.queryForObject("""
                INSERT INTO users(clerk_user_id, display_name, time_zone)
                VALUES (?, ?, 'UTC') RETURNING id
                """, UUID.class, clerkId, name);
        return new CurrentUser(id, clerkId, name, null, "UTC");
    }
}
