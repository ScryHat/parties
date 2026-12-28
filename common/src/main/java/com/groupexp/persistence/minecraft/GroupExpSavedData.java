package com.groupexp.persistence.minecraft;

import com.groupexp.Constants;
import com.mojang.serialization.Codec;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.Objects;

/**
 * A single opaque {@code CompoundTag} stored in a world's authoritative server saved data
 * ({@code MinecraftServer#getDataStorage()}, i.e. the world root's {@code data/} folder, so state is
 * per-world and shared across every dimension).
 * <p>
 * The tag's contents are produced and consumed exclusively by the domain persistence codecs (via
 * {@link NbtPersistentValues}); this class only carries them and participates in vanilla's
 * dirty-tracked save cycle, so a re-save only happens when the owning repository actually changed.
 * <p>
 * {@code DataFixTypes} is required by vanilla's {@link SavedDataType}. Vanilla stamps every write
 * with the current data version and only runs data fixers when the stored version is older, so for
 * data this build wrote the fixers are always a no-op; the choice below merely satisfies the API.
 */
public final class GroupExpSavedData extends SavedData {

    public static final Codec<GroupExpSavedData> CODEC =
            CompoundTag.CODEC.xmap(GroupExpSavedData::new, GroupExpSavedData::tag);

    private CompoundTag tag;

    public GroupExpSavedData() {
        this(new CompoundTag());
    }

    public GroupExpSavedData(CompoundTag tag) {
        this.tag = Objects.requireNonNull(tag, "tag");
    }

    /** @return the currently stored, mod-owned payload; never {@code null} */
    public CompoundTag tag() {
        return tag;
    }

    /** Replaces the stored payload and marks this saved data dirty so vanilla writes it out. */
    public void setTag(CompoundTag newTag) {
        this.tag = Objects.requireNonNull(newTag, "newTag");
        setDirty();
    }

    /** @return {@code true} if nothing has ever been stored here */
    public boolean isEmpty() {
        return tag.isEmpty();
    }

    /**
     * @param path the mod-namespaced file name (without extension) this data is stored under, e.g.
     *             {@code groups} &rarr; {@code data/groupexp/groups.dat}
     */
    public static SavedDataType<GroupExpSavedData> type(String path) {
        return new SavedDataType<>(
                Identifier.fromNamespaceAndPath(Constants.MOD_ID, path),
                GroupExpSavedData::new,
                CODEC,
                DataFixTypes.LEVEL);
    }
}
