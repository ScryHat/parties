package com.groupexp.server;

import com.groupexp.xp.PlayerSnapshot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Translates live {@code ServerPlayer} state into the loader-neutral {@link PlayerSnapshot} the
 * shared XP and private XP services consume, so those services never touch Minecraft entity APIs.
 * <p>
 * Only currently connected players ever appear in {@link #onlineSnapshots(MinecraftServer)}; every
 * consumer already treats an absent entry exactly like an offline one, which is what keeps offline
 * group members ineligible for a split while still present in group snapshots.
 */
public final class ServerPlayerSnapshots {

    private ServerPlayerSnapshots() {
    }

    /** @return the canonical string id of the dimension {@code player} is currently in */
    public static String dimensionId(ServerPlayer player) {
        return dimensionId(player.level());
    }

    /** @return the canonical string id of {@code level}'s dimension */
    public static String dimensionId(Level level) {
        return level.dimension().identifier().toString();
    }

    /** @return a snapshot of a currently connected player */
    public static PlayerSnapshot of(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        return new PlayerSnapshot(
                player.getUUID(),
                true,
                player.isAlive(),
                dimensionId(player),
                player.getX(),
                player.getY(),
                player.getZ(),
                player.getHealth());
    }

    /**
     * @return a snapshot, keyed by UUID, of every player currently connected to {@code server}, in
     * the player list's own stable order
     */
    public static Map<UUID, PlayerSnapshot> onlineSnapshots(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        Map<UUID, PlayerSnapshot> snapshots = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            snapshots.put(player.getUUID(), of(player));
        }
        return snapshots;
    }
}
