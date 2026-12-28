package com.groupexp.client.hud;

import com.groupexp.networking.MemberSnapshot;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.google.common.collect.ImmutableMultimap;
import net.minecraft.world.item.component.ResolvableProfile;

/**
 * Builds a synchronously-resolvable {@link ResolvableProfile} for a group member from the cached
 * skin data in its {@link MemberSnapshot}, for use with vanilla's own player skin rendering
 * pipeline ({@code PlayerFaceExtractor} / {@code PlayerSkinRenderCache}).
 * <p>
 * The profile is always built with {@link ResolvableProfile#createResolved(GameProfile)} -- never
 * the name/UUID-lookup variants -- so rendering never triggers an extra profile-resolution
 * round-trip: we already know the member's UUID and display name from the network snapshot. When
 * {@link MemberSnapshot#skinTextureValue()} is empty (unknown/never received), the resulting
 * profile simply carries no {@code textures} property, and vanilla's own render cache
 * automatically falls back to the deterministic per-UUID default (Steve/Alex) skin -- this class
 * does not need any special-case fallback logic of its own.
 */
final class MemberSkinProfiles {

    private static final String TEXTURES_PROPERTY = "textures";

    private MemberSkinProfiles() {
    }

    static ResolvableProfile resolvableProfile(MemberSnapshot member) {
        PropertyMap properties = member.skinTextureValue().isEmpty()
                ? PropertyMap.EMPTY
                : new PropertyMap(ImmutableMultimap.of(TEXTURES_PROPERTY, textureProperty(member)));
        GameProfile profile = new GameProfile(member.id(), member.displayName(), properties);
        return ResolvableProfile.createResolved(profile);
    }

    private static Property textureProperty(MemberSnapshot member) {
        String signature = member.skinTextureSignature().isEmpty() ? null : member.skinTextureSignature();
        return new Property(TEXTURES_PROPERTY, member.skinTextureValue(), signature);
    }
}
