package com.groupexp.networking.privatexp;

import java.util.UUID;

/**
 * Sends an already-built {@link PrivateXpPayload} to one specific player. Implemented by loader
 * adapters (Fabric/NeoForge) on top of their own packet-sending APIs; this interface is the sole
 * seam between the loader-neutral {@code PrivateXpSyncCoordinator} and any actual network I/O, so
 * the coordinator itself never depends on Minecraft/loader networking classes -- mirroring
 * {@code com.groupexp.networking.GroupSyncTransport}.
 * <p>
 * Every payload sent through this interface concerns an allocation belonging to {@code playerId}
 * alone; implementations must never broadcast a {@link PrivateXpPayload} to any player other than
 * the one it is addressed to, since that would leak the existence, position, or amount of another
 * player's private XP.
 * <p>
 * Implementations should be tolerant of the recipient being offline or no longer connected by the
 * time {@link #sendToPlayer(UUID, PrivateXpPayload)} is invoked (e.g. silently drop the send)
 * rather than throwing, since the coordinator does not track connection lifecycles itself.
 */
public interface PrivateXpTransport {

    /**
     * Sends {@code payload} to {@code playerId}, if currently reachable.
     */
    void sendToPlayer(UUID playerId, PrivateXpPayload payload);
}
