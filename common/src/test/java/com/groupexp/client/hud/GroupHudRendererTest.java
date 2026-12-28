package com.groupexp.client.hud;

import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GroupHudRendererTest {

    private static final long NOW = 5_000L;

    @Test
    void excludesLocalPlayerAndPreservesPeerOrder() {
        UUID localPlayerId = UUID.randomUUID();
        MemberSnapshot firstPeer = member(UUID.randomUUID(), "First");
        MemberSnapshot localPlayer = member(localPlayerId, "Local");
        MemberSnapshot secondPeer = member(UUID.randomUUID(), "Second");

        List<MemberSnapshot> visibleMembers = GroupHudRenderer.membersVisibleTo(
                List.of(firstPeer, localPlayer, secondPeer),
                localPlayerId
        );

        assertEquals(List.of(firstPeer, secondPeer), visibleMembers);
    }

    @Test
    void returnsEmptyRosterForSoloGroup() {
        UUID localPlayerId = UUID.randomUUID();

        List<MemberSnapshot> visibleMembers = GroupHudRenderer.membersVisibleTo(
                List.of(member(localPlayerId, "Local")),
                localPlayerId
        );

        assertEquals(List.of(), visibleMembers);
    }

    @Test
    void showsEveryActiveEffectOfEveryOnlineMemberInPeerOrder() {
        MemberEffect speed = MemberEffect.finite("minecraft:speed", 0, false, 200, NOW);
        MemberEffect poison = MemberEffect.finite("minecraft:poison", 1, false, 400, NOW);
        MemberEffect nightVision = MemberEffect.infinite("minecraft:night_vision", 0, true);
        List<MemberSnapshot> members = List.of(
                onlineMemberWith("First", speed, poison),
                onlineMemberWith("Second", nightVision));

        List<List<MemberEffect>> effects = GroupHudRenderer.effectsToRender(members, true, NOW);

        assertEquals(2, effects.size());
        // Both a beneficial and a harmful effect are shown, in the canonical (id-ordered) order the
        // snapshot normalized them into.
        assertEquals(List.of(poison, speed), effects.get(0));
        assertEquals(List.of(nightVision), effects.get(1));
    }

    @Test
    void showsNoEffectsWhenTheClientPreferenceIsOff() {
        List<MemberSnapshot> members = List.of(
                onlineMemberWith("First", MemberEffect.finite("minecraft:speed", 0, false, 200, NOW)),
                onlineMemberWith("Second", MemberEffect.infinite("minecraft:night_vision", 0, false)));

        List<List<MemberEffect>> effects = GroupHudRenderer.effectsToRender(members, false, NOW);

        // Every member contributes zero effect rows, so the panel collapses to the roster-only
        // layout GroupHudLayoutTest pins against the pre-effects geometry.
        assertEquals(List.of(List.of(), List.of()), effects);
    }

    @Test
    void showsNoEffectsForAnOfflineMember() {
        MemberSnapshot offline = new MemberSnapshot(UUID.randomUUID(), "Away", false, "", 0f, 0f, "", "",
                List.of(MemberEffect.infinite("minecraft:speed", 0, false)));
        MemberSnapshot online = onlineMemberWith("Here", MemberEffect.finite("minecraft:haste", 0, false, 100, NOW));

        List<List<MemberEffect>> effects = GroupHudRenderer.effectsToRender(List.of(offline, online), true, NOW);

        assertEquals(List.of(), effects.get(0));
        assertEquals(1, effects.get(1).size());
    }

    @Test
    void stopsShowingAnEffectTheMomentItRunsOutWithoutAnyNewPacket() {
        MemberEffect shortLived = MemberEffect.finite("minecraft:speed", 0, false, 100, NOW);
        MemberEffect longLived = MemberEffect.finite("minecraft:strength", 0, false, 1_000, NOW);
        MemberEffect endless = MemberEffect.infinite("minecraft:night_vision", 0, false);
        List<MemberSnapshot> members = List.of(onlineMemberWith("First", shortLived, longLived, endless));

        assertEquals(List.of(endless, shortLived, longLived),
                GroupHudRenderer.effectsToRender(members, true, NOW).getFirst());
        assertEquals(List.of(endless, longLived),
                GroupHudRenderer.effectsToRender(members, true, NOW + 100).getFirst());
        assertEquals(List.of(endless),
                GroupHudRenderer.effectsToRender(members, true, NOW + 1_000).getFirst());
        assertEquals(List.of(endless),
                GroupHudRenderer.effectsToRender(members, true, NOW + 1_000_000).getFirst());
    }

    @Test
    void effectsToRenderIsAReadOnlyView() {
        List<List<MemberEffect>> effects = GroupHudRenderer.effectsToRender(
                List.of(onlineMemberWith("First", MemberEffect.infinite("minecraft:speed", 0, false))), true, NOW);

        assertThrows(UnsupportedOperationException.class, effects::clear);
        assertThrows(UnsupportedOperationException.class, () -> effects.getFirst().clear());
    }

    @Test
    void handlesAnEmptyRoster() {
        assertEquals(List.of(), GroupHudRenderer.effectsToRender(List.of(), true, NOW));
    }

    private static MemberSnapshot member(UUID id, String name) {
        return new MemberSnapshot(id, name, true, "minecraft:overworld", 20f, 20f, "", "");
    }

    private static MemberSnapshot onlineMemberWith(String name, MemberEffect... effects) {
        return new MemberSnapshot(UUID.randomUUID(), name, true, "minecraft:overworld", 20f, 20f, "", "",
                List.of(effects));
    }
}
