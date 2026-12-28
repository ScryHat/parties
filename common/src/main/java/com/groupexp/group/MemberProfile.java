package com.groupexp.group;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A cached, loader-neutral snapshot of a player's identity.
 * <p>
 * The {@link #id()} (the player's UUID) is the sole authoritative identifier used for equality,
 * map keys, and the one-group-per-player invariant. The {@link #displayName()},
 * {@link #cachedAtEpochMillis()}, and skin texture fields are best-effort cached values, refreshed
 * opportunistically (e.g. whenever a player interacts with the group service while online) so that
 * an offline HUD or listing can still show a reasonable name and rendered skin for a player who is
 * not currently connected.
 * <p>
 * The skin fields mirror the shape of a Mojang/Yggdrasil {@code textures} profile property: a
 * base64-encoded {@link #skinTextureValue()} payload and its optional base64-encoded
 * {@link #skinTextureSignature()}. Both are absent ({@link Optional#empty()}) for players whose
 * skin has never been cached (e.g. offline-mode servers or players not yet observed online).
 * <p>
 * Instances are immutable; refreshing a cached value produces a new instance via
 * {@link #withDisplayName(String, long)} or {@link #withSkin(String, String, long)}.
 */
public final class MemberProfile {

    private final UUID id;
    private final String displayName;
    private final long cachedAtEpochMillis;
    private final String skinTextureValue;
    private final String skinTextureSignature;

    private MemberProfile(
            UUID id,
            String displayName,
            long cachedAtEpochMillis,
            String skinTextureValue,
            String skinTextureSignature
    ) {
        this.id = id;
        this.displayName = displayName;
        this.cachedAtEpochMillis = cachedAtEpochMillis;
        this.skinTextureValue = skinTextureValue;
        this.skinTextureSignature = skinTextureSignature;
    }

    /**
     * Creates a new cached profile with no cached skin metadata. Equivalent to
     * {@code of(id, displayName, cachedAtEpochMillis, null, null)}.
     *
     * @param id                  the player's authoritative UUID; must not be {@code null}
     * @param displayName         the player's last-known display name; must not be {@code null}
     *                            or blank
     * @param cachedAtEpochMillis the wall-clock time (epoch millis) at which {@code displayName}
     *                            was observed to be current
     */
    public static MemberProfile of(UUID id, String displayName, long cachedAtEpochMillis) {
        return of(id, displayName, cachedAtEpochMillis, null, null);
    }

    /**
     * Creates a new cached profile.
     *
     * @param id                    the player's authoritative UUID; must not be {@code null}
     * @param displayName           the player's last-known display name; must not be
     *                              {@code null} or blank
     * @param cachedAtEpochMillis   the wall-clock time (epoch millis) at which
     *                              {@code displayName} (and the skin fields, if present) was
     *                              observed to be current
     * @param skinTextureValue      base64-encoded Mojang/Yggdrasil {@code textures} property
     *                              value used to render the player's skin/cape offline; may be
     *                              {@code null} if never cached
     * @param skinTextureSignature  base64-encoded signature for {@code skinTextureValue}; may be
     *                              {@code null} if never cached or if the source was unsigned
     *                              (e.g. an offline-mode server)
     */
    public static MemberProfile of(
            UUID id,
            String displayName,
            long cachedAtEpochMillis,
            String skinTextureValue,
            String skinTextureSignature
    ) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        if (displayName.isBlank()) {
            throw new IllegalArgumentException("displayName must not be blank");
        }
        return new MemberProfile(id, displayName, cachedAtEpochMillis, skinTextureValue, skinTextureSignature);
    }

    /**
     * @return a copy of this profile with an updated cached display name and cache timestamp,
     * leaving {@link #id()} and any cached skin metadata unchanged
     */
    public MemberProfile withDisplayName(String newDisplayName, long observedAtEpochMillis) {
        return MemberProfile.of(id, newDisplayName, observedAtEpochMillis, skinTextureValue, skinTextureSignature);
    }

    /**
     * @return a copy of this profile with updated cached skin metadata and cache timestamp,
     * leaving {@link #id()} and {@link #displayName()} unchanged
     */
    public MemberProfile withSkin(String newSkinTextureValue, String newSkinTextureSignature, long observedAtEpochMillis) {
        return MemberProfile.of(id, displayName, observedAtEpochMillis, newSkinTextureValue, newSkinTextureSignature);
    }

    /**
     * @return the player's authoritative UUID
     */
    public UUID id() {
        return id;
    }

    /**
     * @return the last cached display name; may be stale if the player is offline
     */
    public String displayName() {
        return displayName;
    }

    /**
     * @return epoch millis at which {@link #displayName()} (and, if present, the cached skin
     * metadata) was last refreshed
     */
    public long cachedAtEpochMillis() {
        return cachedAtEpochMillis;
    }

    /**
     * @return the cached base64-encoded Mojang/Yggdrasil {@code textures} property value used to
     * render this player's skin/cape while offline, if one has ever been cached
     */
    public Optional<String> skinTextureValue() {
        return Optional.ofNullable(skinTextureValue);
    }

    /**
     * @return the cached base64-encoded signature for {@link #skinTextureValue()}, if one has
     * ever been cached; typically absent on offline-mode servers, which have no signed profile
     * properties to cache
     */
    public Optional<String> skinTextureSignature() {
        return Optional.ofNullable(skinTextureSignature);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof MemberProfile that)) {
            return false;
        }
        return id.equals(that.id)
                && displayName.equals(that.displayName)
                && cachedAtEpochMillis == that.cachedAtEpochMillis
                && Objects.equals(skinTextureValue, that.skinTextureValue)
                && Objects.equals(skinTextureSignature, that.skinTextureSignature);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, displayName, cachedAtEpochMillis, skinTextureValue, skinTextureSignature);
    }

    @Override
    public String toString() {
        return displayName + " (" + id + ")";
    }
}
