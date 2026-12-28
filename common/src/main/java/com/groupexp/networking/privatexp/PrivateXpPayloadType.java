package com.groupexp.networking.privatexp;

import com.groupexp.networking.PayloadDecodeException;

import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The wire discriminator for every {@link PrivateXpPayload} subtype, written first so a generic
 * decoder can dispatch to the right
 * {@code com.groupexp.networking.privatexp.codec.PrivateXpPayloadCodec} without any loader-specific
 * packet registration. Ids are small, stable, and must never be reused for a different meaning
 * once shipped, since older clients/servers may still send them.
 */
public enum PrivateXpPayloadType {

    /** A brand-new allocation the recipient may now see; see {@link PrivateXpSpawnPayload}. */
    SPAWN(0),

    /** An existing allocation's position/reservation state changed; see {@link PrivateXpUpdatePayload}. */
    UPDATE(1),

    /** An allocation is no longer outstanding; see {@link PrivateXpRemovePayload}. */
    REMOVE(2),

    /**
     * Several of one owner's allocations changed position/reservation state within the same send
     * interval; see {@link PrivateXpBatchUpdatePayload}. Added after {@link #UPDATE}, which is still
     * used verbatim whenever only a single allocation changed.
     */
    BATCH_UPDATE(3);

    private static final Map<Integer, PrivateXpPayloadType> BY_ID = Stream.of(values())
            .collect(Collectors.toUnmodifiableMap(PrivateXpPayloadType::id, type -> type));

    private final int id;

    PrivateXpPayloadType(int id) {
        this.id = id;
    }

    /**
     * @return the stable, compact wire id for this payload type
     */
    public int id() {
        return id;
    }

    /**
     * @param id a previously-encoded {@link #id()}
     * @return the matching type
     * @throws PayloadDecodeException if {@code id} does not match any known payload type (e.g. it
     * was written by a newer build of the mod)
     */
    public static PrivateXpPayloadType fromId(int id) {
        PrivateXpPayloadType type = BY_ID.get(id);
        if (type == null) {
            throw new PayloadDecodeException("Unknown private XP payload type id " + id);
        }
        return type;
    }
}
