package com.groupexp.server;

import com.groupexp.group.Group;
import com.groupexp.group.GroupOperationResult;
import com.groupexp.group.MemberProfile;
import com.groupexp.networking.GroupMemberStateLookup;
import com.groupexp.networking.GroupSyncPayload;
import com.groupexp.networking.GroupSyncTransport;
import com.groupexp.networking.MemberLiveState;
import com.groupexp.networking.sync.GroupSyncCoordinator;
import com.groupexp.persistence.group.GroupRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Focused tests for the command layer's runtime seam: {@link GroupExpServerContext} must let
 * mutations proceed (and stay a no-op for client notification) before any
 * {@link GroupSyncCoordinator} is bound, must forward {@link #notifyMembershipChanged} calls to a
 * bound coordinator afterward, and must reuse {@link GroupRepository}'s own group-deletion
 * notification (rather than requiring every caller to remember to resync manually) once bound.
 */
class GroupExpServerContextTest {

    @Test
    void notifyMembershipChangedIsANoOpBeforeACoordinatorIsBound() {
        GroupExpServerContext context = new GroupExpServerContext();

        // Must not throw even though no GroupSyncCoordinator has been bound yet, so groupCreate/
        // groupJoin/groupLeave remain fully functional before networking wiring exists.
        context.notifyMembershipChanged(List.of(UUID.randomUUID()));

        assertTrue(context.syncCoordinator().isEmpty());
    }

    @Test
    void notifyMembershipChangedForwardsToTheBoundCoordinator() {
        GroupRepository repository = new GroupRepository();
        GroupExpServerContext context = new GroupExpServerContext(repository);
        RecordingTransport transport = new RecordingTransport();
        GroupSyncCoordinator coordinator =
                new GroupSyncCoordinator(repository.service(), transport, alwaysOfflineLookup());
        context.bindSyncCoordinator(coordinator);

        UUID playerId = UUID.randomUUID();
        context.notifyMembershipChanged(List.of(playerId));

        assertEquals(List.of(playerId), transport.sentTo);
    }

    @Test
    void bindingACoordinatorAlsoResyncsFormerMembersOnExplicitGroupDeletion() {
        GroupRepository repository = new GroupRepository();
        GroupExpServerContext context = new GroupExpServerContext(repository);
        RecordingTransport transport = new RecordingTransport();
        GroupSyncCoordinator coordinator =
                new GroupSyncCoordinator(repository.service(), transport, alwaysOfflineLookup());
        context.bindSyncCoordinator(coordinator);

        UUID memberId = UUID.randomUUID();
        MemberProfile member = MemberProfile.of(memberId, "Steve", 0L);
        GroupOperationResult<Group> created = repository.createGroup("adventurers", member, 0L);
        assertTrue(created.isSuccess());
        transport.sentTo.clear();

        GroupOperationResult<Void> deleted = repository.deleteGroup("adventurers");

        assertTrue(deleted.isSuccess());
        assertFalse(transport.sentTo.isEmpty(), "deleting a non-empty group should resync its former members");
        assertEquals(memberId, transport.sentTo.get(0));
    }

    private static GroupMemberStateLookup alwaysOfflineLookup() {
        return playerId -> MemberLiveState.OFFLINE;
    }

    private static final class RecordingTransport implements GroupSyncTransport {
        private final List<UUID> sentTo = new ArrayList<>();

        @Override
        public void sendToPlayer(UUID playerId, GroupSyncPayload payload) {
            sentTo.add(playerId);
        }
    }
}
