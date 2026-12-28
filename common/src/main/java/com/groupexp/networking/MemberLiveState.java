package com.groupexp.networking;

import java.util.List;
import java.util.Objects;

/**
 * A snapshot of one player's live, frequently-changing state as observed by the server at the
 * moment it was read: online status, current dimension, health, cached skin texture data, and the
 * status effects currently active on them.
 * <p>
 * This is distinct from {@code com.groupexp.group.MemberProfile}, which only caches the
 * infrequently-changing display name; {@link GroupMemberStateLookup} is the seam through which the
 * loader-neutral {@code GroupSyncCoordinator} reads this live data without depending on any
 * Minecraft/loader player or entity classes.
 *
 * @param online               {@code true} if the player is currently connected to the server
 * @param dimensionKey         the player's current dimension identifier (e.g. {@code "minecraft:overworld"}),
 *                             or {@code ""} if offline or unknown
 * @param health               the player's current health, or {@code 0} if offline or unknown
 * @param maxHealth            the player's maximum health, or {@code 0} if offline or unknown
 * @param skinTextureValue     base64-encoded Mojang skin texture payload, or {@code ""} if unavailable
 * @param skinTextureSignature base64-encoded signature for {@code skinTextureValue}, or {@code ""}
 *                             if unavailable/unsigned
 * @param effects              the player's currently active status effects; always empty for an
 *                             offline player, whose effects are not live server state at all
 */
public record MemberLiveState(
        boolean online,
        String dimensionKey,
        float health,
        float maxHealth,
        String skinTextureValue,
        String skinTextureSignature,
        List<MemberEffect> effects
) {

    /** The live state of a player who is not currently connected, or about whom nothing is known. */
    public static final MemberLiveState OFFLINE = new MemberLiveState(false, "", 0f, 0f, "", "", List.of());

    public MemberLiveState {
        Objects.requireNonNull(dimensionKey, "dimensionKey");
        Objects.requireNonNull(skinTextureValue, "skinTextureValue");
        Objects.requireNonNull(skinTextureSignature, "skinTextureSignature");
        Objects.requireNonNull(effects, "effects");
        if (!Float.isFinite(health) || health < 0f) {
            throw new IllegalArgumentException("health must be finite and non-negative, but was " + health);
        }
        if (!Float.isFinite(maxHealth) || maxHealth < 0f) {
            throw new IllegalArgumentException("maxHealth must be finite and non-negative, but was " + maxHealth);
        }
        effects = MemberEffects.normalize(effects);
    }

    /** Convenience for a player whose active effects are unknown or irrelevant (e.g. offline). */
    public MemberLiveState(boolean online, String dimensionKey, float health, float maxHealth,
            String skinTextureValue, String skinTextureSignature) {
        this(online, dimensionKey, health, maxHealth, skinTextureValue, skinTextureSignature, List.of());
    }
}
