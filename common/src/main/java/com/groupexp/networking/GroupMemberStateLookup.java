package com.groupexp.networking;

import java.util.UUID;

/**
 * Reads a player's current {@link MemberLiveState} (online status, dimension, health, cached skin).
 * Implemented by loader adapters on top of their own player-lookup APIs (e.g. the server's online
 * player list and {@code Player}/{@code GameProfile} accessors); this is the sole seam through
 * which {@code GroupSyncCoordinator} observes live player state without depending on any
 * Minecraft/loader classes.
 * <p>
 * Implementations must return {@link MemberLiveState#OFFLINE} (or an equivalent all-default state)
 * for a player who is not currently online, rather than throwing.
 */
public interface GroupMemberStateLookup {

    /**
     * @param playerId the player to look up
     * @return that player's current live state
     */
    MemberLiveState liveState(UUID playerId);
}
