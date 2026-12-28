package com.groupexp.persistence.privatexp;

import com.groupexp.Constants;
import com.groupexp.persistence.PersistentDataException;
import com.groupexp.persistence.PersistentValue;
import com.groupexp.persistence.PersistentValue.Compound;
import com.groupexp.persistence.PersistentValue.ListValue;
import com.groupexp.xp.privatexp.PrivateXpAllocation;
import com.groupexp.xp.privatexp.PrivateXpService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Encodes and decodes the full outstanding state of a {@link PrivateXpService} (every allocation:
 * id, owner, amount, dimension, origin/current position, created/updated time, and reservation
 * state) to and from a loader-neutral {@link PersistentValue} tree, mirroring
 * {@code com.groupexp.persistence.group.GroupPersistenceCodec}.
 * <p>
 * {@link PersistentValue} has no native floating-point leaf type, so world coordinates (which must
 * round-trip exactly -- an off-by-a-fraction position would otherwise visibly "teleport" a resumed
 * allocation on server restart) are stored as the {@code long} bit pattern produced by
 * {@link Double#doubleToLongBits(double)} and restored via {@link Double#longBitsToDouble(long)},
 * which is a lossless, exact round-trip for every {@code double} value.
 * <p>
 * The on-disk shape is versioned via {@link #CURRENT_VERSION}, refusing to load a future,
 * unrecognized schema outright (via {@link PrivateXpPersistenceException}); individual malformed or
 * semantically invalid entries (unparsable UUID, non-positive amount, blank dimension, duplicate
 * allocation id) are instead logged via {@link Constants#LOG} and skipped, so one corrupt entry
 * cannot prevent every other allocation from loading.
 */
public final class PrivateXpPersistenceCodec {

    /**
     * Current schema version written by this build; bump when the on-disk layout changes.
     * <p>
     * Version 2 added the two timestamps that make an allocation's reservation countdown survive a
     * restart ({@code lastReachableAt}) and bound how long it may keep homing ({@code homingSince}).
     * Version 1 data still loads: both fields are reconstructed from the timestamps it did store
     * (see {@link #LOWEST_SUPPORTED_VERSION}), and the world is re-saved in the current format.
     */
    public static final int CURRENT_VERSION = 2;

    /** Oldest on-disk layout this build can still read and upgrade in place. */
    public static final int LOWEST_SUPPORTED_VERSION = 1;

    static final String KEY_VERSION = "version";
    static final String KEY_ALLOCATIONS = "allocations";
    static final String KEY_ID = "id";
    static final String KEY_OWNER = "owner";
    static final String KEY_AMOUNT = "amount";
    static final String KEY_DIMENSION = "dimension";
    static final String KEY_ORIGIN_X = "originX";
    static final String KEY_ORIGIN_Y = "originY";
    static final String KEY_ORIGIN_Z = "originZ";
    static final String KEY_CURRENT_X = "currentX";
    static final String KEY_CURRENT_Y = "currentY";
    static final String KEY_CURRENT_Z = "currentZ";
    static final String KEY_CREATED_AT = "createdAt";
    static final String KEY_UPDATED_AT = "updatedAt";
    static final String KEY_LAST_REACHABLE_AT = "lastReachableAt";
    static final String KEY_HOMING_SINCE = "homingSince";
    static final String KEY_RESERVED = "reserved";
    static final String KEY_RESERVATION_EXPIRES_AT = "reservationExpiresAt";

    private PrivateXpPersistenceCodec() {
    }

    /**
     * Exports every allocation currently tracked by {@code service} into a loader-neutral
     * persistent value tree, in a shape {@link #decode(Compound)} can later reconstruct exactly.
     */
    public static Compound encode(PrivateXpService service) {
        List<PersistentValue> allocationValues = new ArrayList<>();
        for (PrivateXpAllocation allocation : service.allAllocations()) {
            allocationValues.add(Compound.builder()
                    .putString(KEY_ID, allocation.allocationId().toString())
                    .putString(KEY_OWNER, allocation.ownerId().toString())
                    .putInt(KEY_AMOUNT, allocation.amount())
                    .putString(KEY_DIMENSION, allocation.dimensionId())
                    .putLong(KEY_ORIGIN_X, Double.doubleToLongBits(allocation.originX()))
                    .putLong(KEY_ORIGIN_Y, Double.doubleToLongBits(allocation.originY()))
                    .putLong(KEY_ORIGIN_Z, Double.doubleToLongBits(allocation.originZ()))
                    .putLong(KEY_CURRENT_X, Double.doubleToLongBits(allocation.currentX()))
                    .putLong(KEY_CURRENT_Y, Double.doubleToLongBits(allocation.currentY()))
                    .putLong(KEY_CURRENT_Z, Double.doubleToLongBits(allocation.currentZ()))
                    .putLong(KEY_CREATED_AT, allocation.createdAtEpochMillis())
                    .putLong(KEY_UPDATED_AT, allocation.updatedAtEpochMillis())
                    .putLong(KEY_LAST_REACHABLE_AT, allocation.lastReachableAtEpochMillis())
                    .putLong(KEY_HOMING_SINCE, allocation.homingSinceEpochMillis())
                    .putInt(KEY_RESERVED, allocation.reserved() ? 1 : 0)
                    .putLong(KEY_RESERVATION_EXPIRES_AT, allocation.reservationExpiresAtEpochMillis())
                    .build());
        }
        return Compound.builder()
                .putInt(KEY_VERSION, CURRENT_VERSION)
                .putList(KEY_ALLOCATIONS, allocationValues)
                .build();
    }

    /**
     * Rebuilds a fresh {@link PrivateXpService} from a persistent value tree previously produced by
     * {@link #encode(PrivateXpService)} (or loaded from disk by a loader adapter).
     *
     * @throws PrivateXpPersistenceException if {@code root}'s saved version is newer than
     *                                       {@link #CURRENT_VERSION}, or older than
     *                                       {@link #LOWEST_SUPPORTED_VERSION}
     */
    public static DecodeResult decode(Compound root) {
        int version;
        try {
            version = root.getInt(KEY_VERSION);
        } catch (PersistentDataException e) {
            throw new PrivateXpPersistenceException(
                    "Saved private XP data is missing a valid '" + KEY_VERSION + "' field", e);
        }
        if (version > CURRENT_VERSION) {
            throw new PrivateXpPersistenceException(
                    "Saved private XP data version " + version + " is newer than the highest version "
                            + CURRENT_VERSION + " supported by this build of the mod. Refusing to load data that"
                            + " may use a schema this build does not understand.");
        }
        if (version < LOWEST_SUPPORTED_VERSION) {
            throw new PrivateXpPersistenceException(
                    "Saved private XP data version " + version + " is older than the lowest version "
                            + LOWEST_SUPPORTED_VERSION + " this build can read.");
        }

        PrivateXpService service = new PrivateXpService();
        boolean hadCorrections = false;

        ListValue allocations;
        try {
            allocations = root.getList(KEY_ALLOCATIONS);
        } catch (PersistentDataException e) {
            Constants.LOG.error("Saved private XP data is missing a valid '{}' list; restoring zero allocations: {}",
                    KEY_ALLOCATIONS, e.getMessage());
            return new DecodeResult(service, true);
        }

        for (int i = 0; i < allocations.size(); i++) {
            if (!decodeAllocation(service, allocations, i)) {
                hadCorrections = true;
            }
        }
        if (version < CURRENT_VERSION && service.count() > 0) {
            // Loaded an older layout: flag it so the upgraded shape is written back promptly rather
            // than only whenever the next unrelated change happens to dirty the repository.
            Constants.LOG.info("Upgrading stored private XP data from version {} to {}", version, CURRENT_VERSION);
            hadCorrections = true;
        }

        return new DecodeResult(service, hadCorrections);
    }

    /** @return {@code true} if the allocation at {@code index} was fully restored without issue */
    private static boolean decodeAllocation(PrivateXpService service, ListValue allocations, int index) {
        Compound value;
        try {
            value = allocations.getCompound(index);
        } catch (PersistentDataException e) {
            Constants.LOG.error("Skipping malformed private XP allocation entry at index {}: {}", index, e.getMessage());
            return false;
        }

        PrivateXpAllocation allocation;
        try {
            UUID id = UUID.fromString(value.getString(KEY_ID));
            UUID owner = UUID.fromString(value.getString(KEY_OWNER));
            int amount = value.getInt(KEY_AMOUNT);
            String dimension = value.getString(KEY_DIMENSION);
            double originX = Double.longBitsToDouble(value.getLong(KEY_ORIGIN_X));
            double originY = Double.longBitsToDouble(value.getLong(KEY_ORIGIN_Y));
            double originZ = Double.longBitsToDouble(value.getLong(KEY_ORIGIN_Z));
            double currentX = Double.longBitsToDouble(value.getLong(KEY_CURRENT_X));
            double currentY = Double.longBitsToDouble(value.getLong(KEY_CURRENT_Y));
            double currentZ = Double.longBitsToDouble(value.getLong(KEY_CURRENT_Z));
            long createdAt = value.getLong(KEY_CREATED_AT);
            long updatedAt = value.getLong(KEY_UPDATED_AT);
            // Version 1 stored neither timestamp. An entry saved back then was last written either
            // while homing (so updatedAt *is* the last moment its owner was reachable) or when it
            // was reserved (so updatedAt is when they stopped being reachable): either way updatedAt
            // is the correct reachability anchor. The homing period falls back to creation time,
            // which can only ever bound such an allocation sooner, never later.
            long lastReachableAt = value.has(KEY_LAST_REACHABLE_AT) ? value.getLong(KEY_LAST_REACHABLE_AT) : updatedAt;
            long homingSince = value.has(KEY_HOMING_SINCE) ? value.getLong(KEY_HOMING_SINCE) : createdAt;
            boolean reserved = value.getInt(KEY_RESERVED) != 0;
            long reservationExpiresAt = value.getLong(KEY_RESERVATION_EXPIRES_AT);

            allocation = new PrivateXpAllocation(
                    id, owner, amount, dimension,
                    originX, originY, originZ,
                    currentX, currentY, currentZ,
                    createdAt, updatedAt,
                    lastReachableAt, homingSince,
                    reserved, reservationExpiresAt);
        } catch (PersistentDataException | IllegalArgumentException e) {
            Constants.LOG.error("Skipping malformed private XP allocation entry at index {}: {}", index, e.getMessage());
            return false;
        }

        if (service.restore(allocation).isEmpty()) {
            Constants.LOG.error("Skipping private XP allocation {} at index {}: duplicate allocation id",
                    allocation.allocationId(), index);
            return false;
        }
        return true;
    }

    /**
     * The outcome of {@link #decode(Compound)}: the rebuilt service plus whether any entry had to be
     * skipped or otherwise corrected during restoration.
     *
     * @param service        the freshly rebuilt private XP service
     * @param hadCorrections {@code true} if one or more malformed or semantically inconsistent
     *                       entries were dropped while restoring, or the data was upgraded from an
     *                       older schema version; callers (typically {@code PrivateXpRepository})
     *                       can use this to force an immediate re-save of the now-cleaned-up state
     */
    public record DecodeResult(PrivateXpService service, boolean hadCorrections) {
    }
}
