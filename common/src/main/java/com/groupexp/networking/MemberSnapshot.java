package com.groupexp.networking;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A compact, self-contained view of a single group member as seen by another client: identity,
 * cached display name, live online/offline and dimension status, current/max health, cached skin
 * texture data, and the status effects currently active on them.
 * <p>
 * Instances never carry data about players outside the recipient's own group -- see
 * {@code GroupSyncCoordinator}, which is the only place these are constructed on the server. All
 * fields default to safe, empty/zero values when the corresponding live data is unknown (e.g. the
 * member is offline), so a {@link GroupSnapshotPayload} can always be built even for a group whose
 * members are all offline.
 *
 * @param id                    the member's authoritative UUID
 * @param displayName           the member's last-known display name; never {@code null}, never blank
 * @param online                {@code true} if the member is currently connected to the server
 * @param dimensionKey          the member's current dimension identifier (e.g. {@code "minecraft:overworld"}),
 *                              or {@code ""} if offline or unknown
 * @param health                the member's current health, or {@code 0} if offline or unknown
 * @param maxHealth             the member's maximum health, or {@code 0} if offline or unknown
 * @param skinTextureValue      base64-encoded Mojang skin texture payload, or {@code ""} if unavailable
 * @param skinTextureSignature  base64-encoded signature for {@code skinTextureValue}, or {@code ""}
 *                              if unavailable/unsigned
 * @param effects               the member's currently active status effects, normalized by
 *                              {@link MemberEffects#normalize(java.util.Collection)}; always empty
 *                              for an offline member, since effects are live server state
 */
public record MemberSnapshot(
        UUID id,
        String displayName,
        boolean online,
        String dimensionKey,
        float health,
        float maxHealth,
        String skinTextureValue,
        String skinTextureSignature,
        List<MemberEffect> effects
) {

    /** Sentinel used for {@link #dimensionKey()}, {@link #skinTextureValue()}, etc. when unknown. */
    public static final String UNKNOWN = "";

    public MemberSnapshot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(dimensionKey, "dimensionKey");
        Objects.requireNonNull(skinTextureValue, "skinTextureValue");
        Objects.requireNonNull(skinTextureSignature, "skinTextureSignature");
        Objects.requireNonNull(effects, "effects");
        if (displayName.isBlank()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        if (!Float.isFinite(health) || health < 0f) {
            throw new IllegalArgumentException("health must be finite and non-negative, but was " + health);
        }
        if (!Float.isFinite(maxHealth) || maxHealth < 0f) {
            throw new IllegalArgumentException("maxHealth must be finite and non-negative, but was " + maxHealth);
        }
        effects = MemberEffects.normalize(effects);
    }

    /**
     * Convenience for a member whose active effects are unknown or irrelevant (e.g. an offline
     * member, or a snapshot decoded from a build that predates effect synchronization).
     */
    public MemberSnapshot(UUID id, String displayName, boolean online, String dimensionKey, float health,
            float maxHealth, String skinTextureValue, String skinTextureSignature) {
        this(id, displayName, online, dimensionKey, health, maxHealth, skinTextureValue, skinTextureSignature,
                List.of());
    }
}
