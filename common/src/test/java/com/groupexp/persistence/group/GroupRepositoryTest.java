package com.groupexp.persistence.group;

import com.groupexp.group.Group;
import com.groupexp.group.MemberProfile;
import com.groupexp.persistence.PersistentValue.Compound;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies the repository's dirty tracking: every successful mutation (and only a successful one)
 * schedules a save, deletion is reported to listeners that survive a reload, and a clean restore
 * does not immediately re-dirty the world.
 */
class GroupRepositoryTest {

    private static final long NOW = 1_000L;

    private static MemberProfile profile(UUID id, String name) {
        return MemberProfile.of(id, name, NOW);
    }

    @Test
    void everySuccessfulMutationMarksTheRepositoryDirty() {
        GroupRepository repository = new GroupRepository();
        UUID player = UUID.randomUUID();

        assertFalse(repository.isDirty());
        assertTrue(repository.createGroup("Crew", NOW).isSuccess());
        assertTrue(repository.isDirty());

        repository.markSaved();
        assertTrue(repository.joinGroup("Crew", profile(player, "Ada"), NOW).isSuccess());
        assertTrue(repository.isDirty());

        repository.markSaved();
        assertTrue(repository.updateMemberProfile(player, "Ada2", "skin", "sig", NOW + 1).isSuccess());
        assertTrue(repository.isDirty());

        repository.markSaved();
        assertTrue(repository.nextRemainderRecipients("Crew", 1).isSuccess());
        assertTrue(repository.isDirty(), "advancing the rotation cursor changes persisted group state");

        repository.markSaved();
        assertTrue(repository.leaveGroup(player).isSuccess());
        assertTrue(repository.isDirty());

        repository.markSaved();
        assertTrue(repository.deleteGroup("Crew").isSuccess());
        assertTrue(repository.isDirty());
    }

    @Test
    void failedMutationsAndReadsNeverDirtyTheRepository() {
        GroupRepository repository = new GroupRepository();
        repository.createGroup("Crew", NOW);
        repository.markSaved();

        assertTrue(repository.createGroup("crew", NOW).isFailure());
        assertTrue(repository.joinGroup("ghost", profile(UUID.randomUUID(), "Ada"), NOW).isFailure());
        assertTrue(repository.leaveGroup(UUID.randomUUID()).isFailure());
        assertTrue(repository.deleteGroup("ghost").isFailure());
        assertTrue(repository.removeMember("Crew", UUID.randomUUID()).isFailure());
        assertTrue(repository.updateMemberProfile(UUID.randomUUID(), "Ada", null, null, NOW).isFailure());
        assertTrue(repository.nextRemainderRecipients("Crew", 0).isSuccess());
        repository.findGroup("Crew");
        repository.listGroups();
        repository.groupCount();

        assertFalse(repository.isDirty());
    }

    @Test
    void deletionListenersSurviveAReloadAndSeeTheFormerRoster() {
        GroupRepository repository = new GroupRepository();
        List<List<UUID>> deletions = new ArrayList<>();
        repository.addGroupDeletedListener(group -> deletions.add(group.memberIds()));

        UUID player = UUID.randomUUID();
        repository.createGroup("Crew", NOW);
        repository.joinGroup("Crew", profile(player, "Ada"), NOW);
        Compound snapshot = repository.exportSnapshot();

        // Simulate a restart into the same repository instance; listeners must be re-attached to
        // the replacement service rather than silently dropped.
        repository.loadFrom(snapshot);
        assertFalse(repository.isDirty(), "a clean restore must not require an immediate re-save");
        assertEquals(1, repository.groupCount());

        assertTrue(repository.deleteGroup("Crew").isSuccess());
        assertEquals(List.of(List.of(player)), deletions);
        assertTrue(repository.isDirty());
    }

    @Test
    void removedDeletionListenersStopBeingNotified() {
        GroupRepository repository = new GroupRepository();
        List<Group> seen = new ArrayList<>();
        java.util.function.Consumer<Group> listener = seen::add;
        repository.addGroupDeletedListener(listener);
        repository.removeGroupDeletedListener(listener);

        repository.createGroup("Crew", NOW);
        repository.deleteGroup("Crew");

        assertTrue(seen.isEmpty());
    }

    @Test
    void restoringCorrectedDataSchedulesAnImmediateReSave() {
        GroupRepository repository = new GroupRepository();

        repository.loadFrom(Compound.builder()
                .putInt(GroupPersistenceCodec.KEY_VERSION, GroupPersistenceCodec.CURRENT_VERSION)
                .build());

        assertTrue(repository.isDirty(), "cleaned-up data must be written back promptly");
        assertEquals(0, repository.groupCount());
    }
}
