package com.groupexp.server;

import com.groupexp.group.Group;
import com.groupexp.group.GroupMember;
import com.groupexp.group.MemberProfile;
import com.groupexp.networking.GroupMemberStateLookup;
import com.groupexp.networking.MemberLiveState;
import com.groupexp.persistence.group.GroupRepository;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves the live presence, dimension, health, skin, and active status effects of a group member
 * for {@code GroupSyncCoordinator}.
 * <p>
 * Online members are read straight from their {@code ServerPlayer}. Offline members are still
 * reported (never dropped) as an offline {@link MemberLiveState} carrying the skin cached on their
 * persisted {@link MemberProfile}, so the HUD can keep showing a dimmed face and name for members
 * who are not currently connected.
 * <p>
 * Status effects are gathered for online players only: a disconnected player has no entity and no
 * ticking effects, so reporting anything but an empty list would be a stale, permanently
 * counting-down fiction. Nothing is cached for offline members either.
 */
public final class ServerMemberStateLookup implements GroupMemberStateLookup {

    private final MinecraftServer server;
    private final GroupRepository repository;

    public ServerMemberStateLookup(MinecraftServer server, GroupRepository repository) {
        this.server = Objects.requireNonNull(server, "server");
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    @Override
    public MemberLiveState liveState(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null) {
            return offlineState(playerId);
        }
        GameProfile profile = player.getGameProfile();
        Property textures = MemberProfiles.texturesProperty(profile);
        return new MemberLiveState(
                true,
                ServerPlayerSnapshots.dimensionId(player),
                Math.max(0f, player.getHealth()),
                Math.max(0f, player.getMaxHealth()),
                textures == null ? "" : textures.value(),
                textures == null || textures.signature() == null ? "" : textures.signature(),
                ServerPlayerEffects.activeEffects(player));
    }

    private MemberLiveState offlineState(UUID playerId) {
        Optional<MemberProfile> profile = repository.findGroupOfPlayer(playerId)
                .flatMap(group -> memberProfile(group, playerId));
        if (profile.isEmpty()) {
            return MemberLiveState.OFFLINE;
        }
        return new MemberLiveState(
                false,
                "",
                0f,
                0f,
                profile.get().skinTextureValue().orElse(""),
                profile.get().skinTextureSignature().orElse(""),
                List.of());
    }

    private static Optional<MemberProfile> memberProfile(Group group, UUID playerId) {
        return group.member(playerId).map(GroupMember::profile);
    }
}
