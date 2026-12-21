package app.konflux.plans;

import app.konflux.availability.AvailabilityDtos.ReplaceWeeklyBlocksRequest;
import app.konflux.availability.AvailabilityDtos.WeeklyBlockInput;
import app.konflux.availability.AvailabilityService;
import app.konflux.groups.GroupService;
import app.konflux.identity.CurrentUser;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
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
import static app.konflux.plans.PlanDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@TestPropertySource(properties = "management.endpoint.health.show-details=never")
@Transactional
class PlanLifecycleIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired GroupService groups;
    @Autowired AvailabilityService availability;
    @Autowired PlanService plans;

    @Test
    void calculatesPrivacySafeCandidatesAndRunsVotingConfirmationLifecycle() {
        CurrentUser creator = createUser("Creator");
        CurrentUser member = createUser("Member");
        CurrentUser lateMember = createUser("Late member");
        var created = groups.create(creator, new CreateGroupRequest("Lifecycle test", "busy_only"));
        groups.join(new JoinGroupRequest(created.invite().inviteCode(), "busy_only"), member);
        LocalDate date = LocalDate.now(ZoneOffset.UTC).plusDays(3);

        availability.replace(creator, new ReplaceWeeklyBlocksRequest("UTC", List.of(
                new WeeklyBlockInput(date.getDayOfWeek().getValue(), 9 * 60, 10 * 60))));
        jdbc.update("""
                INSERT INTO calendar_events(owner_id, title, starts_at, ends_at, blocks_availability)
                VALUES (?, 'Private event', ?, ?, true)
                """, member.id(), Timestamp.from(date.atTime(9, 0).toInstant(ZoneOffset.UTC)),
                Timestamp.from(date.atTime(11, 0).toInstant(ZoneOffset.UTC)));

        CandidateResponse visible = plans.candidates(created.group().id(), creator,
                new CandidateRequest("Study session", 60, date, date));
        assertThat(visible.participantCount()).isEqualTo(2);
        assertThat(visible.slots()).isNotEmpty();
        assertThat(visible.slots()).allSatisfy(slot -> {
            assertThat(slot.startsAt()).isAfterOrEqualTo(date.atTime(11, 0).toInstant(ZoneOffset.UTC));
            assertThat(slot.availableCount()).isEqualTo(2);
        });

        groups.updateVisibility(created.group().id(), member, "hidden");
        CandidateResponse hidden = plans.candidates(created.group().id(), creator,
                new CandidateRequest("Study session", 60, date, date));
        assertThat(hidden.slots()).allSatisfy(slot -> assertThat(slot.availableCount()).isEqualTo(1));

        availability.replace(creator, new ReplaceWeeklyBlocksRequest("UTC", List.of(
                new WeeklyBlockInput(date.getDayOfWeek().getValue(), 9 * 60, 22 * 60))));
        assertThat(plans.candidates(created.group().id(), creator,
                new CandidateRequest("Study session", 60, date, date)).slots()).isEmpty();

        availability.replace(creator, new ReplaceWeeklyBlocksRequest("UTC", List.of()));
        CandidateSlot offeredSlot = plans.candidates(created.group().id(), creator,
                new CandidateRequest("Study session", 60, date, date)).slots().getFirst();
        PlanDetail createdPlan = plans.create(created.group().id(), creator,
                new CreatePlanRequest("Study session", 60, date, date,
                        List.of(new PlanSlotInput(offeredSlot.startsAt(), offeredSlot.endsAt()))));
        PlanDetail secondPlan = plans.create(created.group().id(), creator,
                new CreatePlanRequest("Second session", 60, date, date,
                        List.of(new PlanSlotInput(offeredSlot.startsAt(), offeredSlot.endsAt()))));
        PlanPage firstPage = plans.list(created.group().id(), creator, null, null, 1);
        assertThat(firstPage.data()).hasSize(1);
        assertThat(firstPage.nextCursor()).isNotBlank();
        PlanPage secondPage = plans.list(created.group().id(), creator, null, firstPage.nextCursor(), 1);
        assertThat(secondPage.data()).hasSize(1);
        assertThat(secondPage.data().getFirst().id()).isNotEqualTo(firstPage.data().getFirst().id());
        assertThat(secondPage.nextCursor()).isNull();
        assertThat(secondPlan.id()).isNotEqualTo(createdPlan.id());
        assertThat(createdPlan.participantCount()).isEqualTo(2);
        assertThat(createdPlan.responseCount()).isEqualTo(1);
        assertThat(createdPlan.currentUserIsCreator()).isTrue();
        assertThat(createdPlan.currentUserHasResponded()).isTrue();
        assertThat(createdPlan.slots().getFirst().voteCount()).isEqualTo(1);
        PlanDetail noCreatorVotes = plans.replaceResponse(createdPlan.id(), creator, new ReplaceResponseRequest(List.of()));
        assertThat(noCreatorVotes.responseCount()).isEqualTo(1);
        assertThat(noCreatorVotes.slots().getFirst().voteCount()).isZero();
        assertThatThrownBy(() -> plans.confirm(createdPlan.id(), creator,
                new ConfirmPlanRequest(createdPlan.slots().getFirst().id())))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("at least one vote");
        plans.replaceResponse(createdPlan.id(), creator,
                new ReplaceResponseRequest(List.of(createdPlan.slots().getFirst().id())));

        groups.join(new JoinGroupRequest(created.invite().inviteCode(), "busy_only"), lateMember);
        assertThat(plans.get(createdPlan.id(), lateMember).currentUserIsParticipant()).isFalse();
        assertThat(plans.get(createdPlan.id(), lateMember).currentUserHasResponded()).isFalse();
        assertThatThrownBy(() -> plans.replaceResponse(createdPlan.id(), lateMember,
                new ReplaceResponseRequest(List.of(createdPlan.slots().getFirst().id()))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("not included");

        PlanDetail voted = plans.replaceResponse(createdPlan.id(), member,
                new ReplaceResponseRequest(List.of(createdPlan.slots().getFirst().id())));
        assertThat(voted.responseCount()).isEqualTo(2);
        assertThat(voted.currentUserIsCreator()).isFalse();
        assertThat(voted.currentUserHasResponded()).isTrue();
        assertThat(voted.slots().getFirst().voteCount()).isEqualTo(2);
        assertThatThrownBy(() -> plans.confirm(createdPlan.id(), member,
                new ConfirmPlanRequest(createdPlan.slots().getFirst().id())))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("creator");

        PlanDetail confirmed = plans.confirm(createdPlan.id(), creator,
                new ConfirmPlanRequest(createdPlan.slots().getFirst().id()));
        assertThat(confirmed.status()).isEqualTo("confirmed");
        assertThat(confirmed.confirmedSlotId()).isEqualTo(createdPlan.slots().getFirst().id());
        assertThatThrownBy(() -> plans.confirm(createdPlan.id(), creator,
                new ConfirmPlanRequest(createdPlan.slots().getFirst().id())))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("finalized");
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
