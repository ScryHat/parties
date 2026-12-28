package com.groupexp.networking;

import java.util.UUID;

/**
 * Sends an already-built {@link GroupSyncPayload} to one specific player. Implemented by loader
 * adapters (Fabric/NeoForge) on top of their own packet-sending APIs; this interface is the sole
 * seam between the loader-neutral {@code GroupSyncCoordinator} and any actual network I/O, so the
 * coordinator itself never depends on Minecraft/loader networking classes.
 * <p>
 * Implementations should be tolerant of the recipient being offline or no longer connected by the
 * time {@link #sendToPlayer(UUID, GroupSyncPayload)} is invoked (e.g. silently drop the send)
 * rather than throwing, since the coordinator does not track connection lifecycles itself.
 */
public interface GroupSyncTransport {

    /**
     * Sends {@code payload} to {@code playerId}, if currently reachable.
     */
    void sendToPlayer(UUID playerId, GroupSyncPayload payload);
}
