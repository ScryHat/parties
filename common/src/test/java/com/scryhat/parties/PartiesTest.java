package com.scryhat.parties;

import com.groupexp.group.MemberProfile;
import com.groupexp.persistence.group.GroupRepository;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PartiesTest {
    @Test
    void allyLookupTracksRestoredMembershipWithoutCreatingOrCachingState() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var groups = new GroupRepository();
        groups.createGroup("red", MemberProfile.of(first, "Alice", 1), 1);
        groups.joinGroup("red", MemberProfile.of(second, "Bob", 2), 2);

        var restored = new GroupRepository();
        restored.loadFrom(groups.exportSnapshot());
        assertTrue(Parties.sameParty(restored, first, second));
        assertFalse(Parties.sameParty(restored, UUID.randomUUID(), second));
        assertFalse(restored.isDirty());

        restored.leaveGroup(second);
        assertFalse(Parties.sameParty(restored, first, second));
        restored.createGroup("blue", MemberProfile.of(second, "Bob", 3), 3);
        assertFalse(Parties.sameParty(restored, second, first));
    }
}
