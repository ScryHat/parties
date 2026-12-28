package com.groupexp.client.privatexp;

import com.groupexp.networking.privatexp.PrivateXpRemoveReason;
import com.groupexp.networking.privatexp.sync.ClientPrivateXpStore.VisualState;

import java.util.UUID;

/**
 * The seam a loader's client-side renderer/particle system implements to actually draw something
 * for a private XP allocation, fed only by {@link PrivateXpClientAccess#applyAndNotify} -- itself
 * only ever invoked with {@code com.groupexp.networking.privatexp.PrivateXpPayload}s targeted at
 * the local player.
 * <p>
 * This is a deliberately separate rendering path from ordinary, publicly visible XP orbs: a
 * loader-integration implementation of this interface must draw its own dedicated visual (a custom
 * particle, a floating marker entity, etc.) rather than ever spawning or reusing a vanilla XP orb
 * entity, since a vanilla orb would be visible to every nearby player, not just the assigned owner.
 * <p>
 * Implementations are expected to be cheap and non-blocking, since they may be invoked on the
 * client's network/main thread once per applied packet.
 */
public interface PrivateXpVisualHook {

    /** A hook that does nothing; the default until a loader registers a real implementation. */
    PrivateXpVisualHook NONE = new PrivateXpVisualHook() {
        @Override
        public void onSpawn(VisualState state) {
        }

        @Override
        public void onUpdate(VisualState state) {
        }

        @Override
        public void onRemove(UUID allocationId, PrivateXpRemoveReason reason) {
        }
    };

    /**
     * Called when a brand-new allocation becomes visible to the local player: create whatever
     * visual (particle, marker, etc.) represents it.
     */
    void onSpawn(VisualState state);

    /**
     * Called when an already-visible allocation's position or reservation state changed: move (or
     * pause) its visual accordingly.
     */
    void onUpdate(VisualState state);

    /**
     * Called when an allocation is no longer outstanding: despawn its visual. {@code reason}
     * distinguishes a satisfying "collected" flourish from a plain fade-out on expiry/invalidation.
     */
    void onRemove(UUID allocationId, PrivateXpRemoveReason reason);
}
