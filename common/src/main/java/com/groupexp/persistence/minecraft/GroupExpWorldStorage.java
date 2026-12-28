package com.groupexp.persistence.minecraft;

import com.groupexp.Constants;
import com.groupexp.persistence.PersistentValue.Compound;
import com.groupexp.persistence.group.GroupRepository;
import com.groupexp.persistence.privatexp.PrivateXpRepository;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;

import java.util.Objects;

/**
 * Adapter that plugs the loader-neutral, dirty-tracking repositories
 * ({@link GroupRepository}, {@link PrivateXpRepository}) into a world's authoritative server saved
 * data.
 * <p>
 * Groups and outstanding private XP are stored as two separate entries under the world root's
 * {@code data/} folder ({@code data/groupexp/groups.dat} and {@code data/groupexp/private_xp.dat}),
 * reached through {@code MinecraftServer#getDataStorage()} so the state is per-world and shared by
 * every dimension, exactly like vanilla's own world-scoped saved data.
 * <p>
 * Loading happens once per server start; writing happens only when the owning repository reports
 * {@link GroupRepository#isDirty()}, and the repository is marked saved as soon as the new snapshot
 * has been handed to vanilla. Vanilla then performs the actual disk write on its normal save cycle
 * (and on shutdown), which is also the only place I/O errors are handled.
 */
public final class GroupExpWorldStorage {

    private static final SavedDataType<GroupExpSavedData> GROUPS = GroupExpSavedData.type("groups");
    private static final SavedDataType<GroupExpSavedData> PRIVATE_XP = GroupExpSavedData.type("private_xp");

    private GroupExpWorldStorage() {
    }

    /**
     * Restores previously persisted groups into {@code repository}, if this world has any. A world
     * that has never stored group data leaves the repository untouched (and therefore clean).
     *
     * @throws com.groupexp.persistence.group.GroupPersistenceException if the stored data is from a
     *                                                                  newer, unsupported build
     */
    public static void loadGroups(MinecraftServer server, GroupRepository repository) {
        Objects.requireNonNull(repository, "repository");
        CompoundTag tag = read(server, GROUPS);
        if (tag == null) {
            Constants.LOG.info("No stored group data found for this world; starting with no groups");
            return;
        }
        repository.loadFrom(NbtPersistentValues.fromTag(tag));
        Constants.LOG.info("Restored {} group(s) from world saved data", repository.groupCount());
    }

    /**
     * Restores previously persisted outstanding private XP into {@code repository}, if this world
     * has any.
     *
     * @throws com.groupexp.persistence.privatexp.PrivateXpPersistenceException if the stored data is
     *                                                                          from a newer,
     *                                                                          unsupported build
     */
    public static void loadPrivateXp(MinecraftServer server, PrivateXpRepository repository) {
        Objects.requireNonNull(repository, "repository");
        CompoundTag tag = read(server, PRIVATE_XP);
        if (tag == null) {
            Constants.LOG.info("No stored private XP data found for this world; starting with none outstanding");
            return;
        }
        repository.loadFrom(NbtPersistentValues.fromTag(tag));
        Constants.LOG.info("Restored {} outstanding private XP allocation(s) from world saved data",
                repository.count());
    }

    /**
     * Hands vanilla a fresh group snapshot and clears the repository's dirty flag, but only if the
     * repository actually changed since the last flush.
     *
     * @return {@code true} if a new snapshot was stored
     */
    public static boolean saveGroupsIfDirty(MinecraftServer server, GroupRepository repository) {
        Objects.requireNonNull(repository, "repository");
        if (!repository.isDirty()) {
            return false;
        }
        store(server, GROUPS, repository.exportSnapshot());
        repository.markSaved();
        return true;
    }

    /**
     * Hands vanilla a fresh private XP snapshot and clears the repository's dirty flag, but only if
     * the repository actually changed since the last flush.
     *
     * @return {@code true} if a new snapshot was stored
     */
    public static boolean savePrivateXpIfDirty(MinecraftServer server, PrivateXpRepository repository) {
        Objects.requireNonNull(repository, "repository");
        if (!repository.isDirty()) {
            return false;
        }
        store(server, PRIVATE_XP, repository.exportSnapshot());
        repository.markSaved();
        return true;
    }

    private static CompoundTag read(MinecraftServer server, SavedDataType<GroupExpSavedData> type) {
        GroupExpSavedData data = storage(server).get(type);
        if (data == null || data.isEmpty()) {
            return null;
        }
        return data.tag();
    }

    private static void store(MinecraftServer server, SavedDataType<GroupExpSavedData> type, Compound snapshot) {
        storage(server).computeIfAbsent(type).setTag(NbtPersistentValues.toTag(snapshot));
    }

    private static SavedDataStorage storage(MinecraftServer server) {
        return Objects.requireNonNull(server, "server").getDataStorage();
    }
}
