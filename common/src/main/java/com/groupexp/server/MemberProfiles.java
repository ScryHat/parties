package com.groupexp.server;

import com.groupexp.group.MemberProfile;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

import java.util.Objects;

/**
 * Builds a loader-neutral {@link MemberProfile} from a UUID-authoritative
 * {@link net.minecraft.server.players.NameAndId}, opportunistically including cached skin/display
 * data when the platform's command and profile-resolution APIs can supply it.
 * <p>
 * The player's {@link java.util.UUID} (via {@code NameAndId#id()}) is always used as the
 * authoritative identifier; the display name and skin texture data are best-effort, in this
 * priority order:
 * <ol>
 *     <li>the currently online {@link ServerPlayer}'s live {@link GameProfile}, if the player is
 *     connected;</li>
 *     <li>otherwise, the server's cached/resolved {@link GameProfile} for that UUID (see
 *     {@code MinecraftServer#services()}), which may perform a one-time lookup but is cached by
 *     the platform for subsequent calls;</li>
 *     <li>otherwise, just the name from {@code NameAndId} with no cached skin data.</li>
 * </ol>
 */
public final class MemberProfiles {

    private static final String TEXTURES_PROPERTY_NAME = "textures";

    private MemberProfiles() {
    }

    /**
     * Resolves a {@link MemberProfile} for {@code target}, preferring live/cached skin data when
     * available.
     *
     * @param server            the server to resolve online/cached profile data from
     * @param target            the UUID-authoritative identity to resolve a profile for
     * @param nowEpochMillis    the current wall-clock time, recorded as the profile's cache
     *                          timestamp
     */
    public static MemberProfile resolve(MinecraftServer server, NameAndId target, long nowEpochMillis) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(target, "target");

        GameProfile fullProfile = fullProfile(server, target);
        if (fullProfile == null) {
            return MemberProfile.of(target.id(), target.name(), nowEpochMillis);
        }

        String displayName = fullProfile.name();
        Property textures = texturesProperty(fullProfile);
        if (textures == null) {
            return MemberProfile.of(target.id(), displayName, nowEpochMillis);
        }
        return MemberProfile.of(target.id(), displayName, nowEpochMillis, textures.value(), textures.signature());
    }

    /**
     * @return {@code profile}'s signed {@code textures} property, or {@code null} if it carries
     * none (e.g. an offline-mode server, or a profile that has not been resolved against the
     * session service)
     */
    static Property texturesProperty(GameProfile profile) {
        return profile.properties().get(TEXTURES_PROPERTY_NAME).stream().findFirst().orElse(null);
    }

    private static GameProfile fullProfile(MinecraftServer server, NameAndId target) {
        ServerPlayer online = server.getPlayerList().getPlayer(target.id());
        if (online != null) {
            return online.getGameProfile();
        }
        return server.services().profileResolver().fetchById(target.id()).orElse(null);
    }
}
