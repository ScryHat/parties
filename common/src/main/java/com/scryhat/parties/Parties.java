package com.scryhat.parties;

import com.groupexp.persistence.group.GroupRepository;
import com.groupexp.server.GroupExpRuntime;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.UUID;

public final class Parties {
    public static final String MOD_ID = "scryhat_parties";

    private Parties() {}

    /** Server-thread lookup; never creates a party or a server context. */
    public static boolean sameParty(ServerPlayer player, LivingEntity target) {
        var server = player.level().getServer();
        if (target.level().getServer() != server) {
            return false;
        }
        var runtime = GroupExpRuntime.of(server);
        return runtime != null && sameParty(runtime.groupRepository(), player.getUUID(), target.getUUID());
    }

    static boolean sameParty(GroupRepository groups, UUID player, UUID target) {
        return groups.findGroupOfPlayer(player).filter(group -> group.hasMember(target)).isPresent();
    }
}
