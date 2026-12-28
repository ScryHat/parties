package com.groupexp.persistence.minecraft;

import com.groupexp.persistence.PersistentDataException;
import com.groupexp.persistence.PersistentValue;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Mechanical, lossless bridge between the loader-neutral {@link PersistentValue} tree used by the
 * domain repositories and Minecraft's NBT value model.
 * <p>
 * {@link PersistentValue} was deliberately shaped to mirror NBT ({@code CompoundTag},
 * {@code ListTag}, {@code StringTag}, {@code IntTag}, {@code LongTag}), so this class is a pure
 * field-by-field translation with no interpretation of the data whatsoever: the domain codecs
 * ({@code GroupPersistenceCodec}, {@code PrivateXpPersistenceCodec}) keep sole ownership of schema,
 * versioning, and validation.
 * <p>
 * NBT is vanilla, loader-neutral, and bundled by both Fabric and NeoForge, so living in the common
 * module does not violate its loader-independence.
 */
public final class NbtPersistentValues {

    private NbtPersistentValues() {
    }

    /** Converts a domain snapshot into the equivalent NBT compound. */
    public static CompoundTag toTag(PersistentValue.Compound compound) {
        Objects.requireNonNull(compound, "compound");
        CompoundTag tag = new CompoundTag();
        for (Map.Entry<String, PersistentValue> entry : compound.values().entrySet()) {
            tag.put(entry.getKey(), toTag(entry.getValue()));
        }
        return tag;
    }

    /**
     * Converts previously persisted NBT back into the equivalent domain snapshot.
     *
     * @throws PersistentDataException if the tag holds a value type this mod never writes, which
     *                                  means the data was produced by something other than this mod
     *                                  (or by an incompatible future build)
     */
    public static PersistentValue.Compound fromTag(CompoundTag tag) {
        Objects.requireNonNull(tag, "tag");
        Map<String, PersistentValue> values = new LinkedHashMap<>();
        for (String key : tag.keySet()) {
            Tag child = tag.get(key);
            if (child == null) {
                continue;
            }
            values.put(key, fromTag(child));
        }
        return new PersistentValue.Compound(values);
    }

    private static Tag toTag(PersistentValue value) {
        return switch (value) {
            case PersistentValue.Compound compound -> toTag(compound);
            case PersistentValue.ListValue list -> {
                ListTag listTag = new ListTag();
                for (PersistentValue item : list.items()) {
                    listTag.add(toTag(item));
                }
                yield listTag;
            }
            case PersistentValue.Str str -> StringTag.valueOf(str.value());
            case PersistentValue.I32 i32 -> IntTag.valueOf(i32.value());
            case PersistentValue.I64 i64 -> LongTag.valueOf(i64.value());
        };
    }

    private static PersistentValue fromTag(Tag tag) {
        if (tag instanceof CompoundTag compound) {
            return fromTag(compound);
        }
        if (tag instanceof ListTag list) {
            List<PersistentValue> items = new ArrayList<>(list.size());
            for (Tag item : list) {
                items.add(fromTag(item));
            }
            return new PersistentValue.ListValue(items);
        }
        if (tag instanceof StringTag string) {
            return new PersistentValue.Str(string.value());
        }
        if (tag instanceof IntTag intTag) {
            return new PersistentValue.I32(intTag.value());
        }
        if (tag instanceof LongTag longTag) {
            return new PersistentValue.I64(longTag.value());
        }
        throw new PersistentDataException(
                "Unsupported NBT tag type " + tag.getClass().getSimpleName() + " in Group Experience saved data");
    }
}
