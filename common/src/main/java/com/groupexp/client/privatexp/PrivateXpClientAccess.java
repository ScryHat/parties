package com.groupexp.client.privatexp;

import com.groupexp.networking.privatexp.PrivateXpBatchUpdatePayload;
import com.groupexp.networking.privatexp.PrivateXpPayload;
import com.groupexp.networking.privatexp.PrivateXpRemovePayload;
import com.groupexp.networking.privatexp.PrivateXpSpawnPayload;
import com.groupexp.networking.privatexp.PrivateXpUpdatePayload;
import com.groupexp.networking.privatexp.sync.ClientPrivateXpStore;

import java.util.Objects;

/**
 * Client-only, loader-neutral access point for the local player's {@link ClientPrivateXpStore} and
 * its registered {@link PrivateXpVisualHook}, mirroring {@code com.groupexp.client.hud.GroupHudAccess}.
 * <p>
 * Only one store/hook pair exists per client JVM, matching the fact that a client only ever
 * represents a single local player's own private XP. A future loader-specific network adapter (the
 * code that actually deserializes incoming packets into {@link PrivateXpPayload}s) should feed
 * every applied update through {@link #applyAndNotify(PrivateXpPayload)} rather than calling
 * {@link ClientPrivateXpStore#apply(PrivateXpPayload)} directly, so the registered
 * {@link PrivateXpVisualHook} always stays in sync with the store.
 * <p>
 * Must only be touched from client-side code/threads (e.g. the render or network thread); like
 * {@link ClientPrivateXpStore} itself, it is not thread-safe.
 */
public final class PrivateXpClientAccess {

    private static final ClientPrivateXpStore STORE = new ClientPrivateXpStore();

    private static PrivateXpVisualHook hook = PrivateXpVisualHook.NONE;

    private PrivateXpClientAccess() {
    }

    /**
     * @return the single client-side private XP store, shared by any render hook and (once wired
     * up) the loader-specific network adapter that feeds it
     */
    public static ClientPrivateXpStore store() {
        return STORE;
    }

    /**
     * Registers the hook notified whenever {@link #applyAndNotify(PrivateXpPayload)} successfully
     * applies a payload. Replaces any previously registered hook. Pass {@link PrivateXpVisualHook#NONE}
     * to unregister.
     */
    public static void setVisualHook(PrivateXpVisualHook newHook) {
        hook = Objects.requireNonNull(newHook, "newHook");
    }

    /**
     * @return the currently registered visual hook; {@link PrivateXpVisualHook#NONE} if none has
     * been registered
     */
    public static PrivateXpVisualHook visualHook() {
        return hook;
    }

    /**
     * Applies {@code payload} to {@link #store()} and, if it was newly applied (not stale/out of
     * order), notifies the currently registered {@link PrivateXpVisualHook} with the resulting
     * state.
     *
     * @return {@code true} if the payload was newly applied
     */
    public static boolean applyAndNotify(PrivateXpPayload payload) {
        Objects.requireNonNull(payload, "payload");
        boolean applied = STORE.apply(payload);
        if (!applied) {
            return false;
        }
        if (payload instanceof PrivateXpSpawnPayload spawn) {
            STORE.find(spawn.allocationId()).ifPresent(hook::onSpawn);
        } else if (payload instanceof PrivateXpUpdatePayload update) {
            STORE.find(update.allocationId()).ifPresent(hook::onUpdate);
        } else if (payload instanceof PrivateXpBatchUpdatePayload batch) {
            // A batch is just several updates that shared one packet, so each one still reaches the
            // hook individually and a renderer needs no batch-specific handling.
            for (PrivateXpBatchUpdatePayload.Entry entry : batch.entries()) {
                STORE.find(entry.allocationId()).ifPresent(hook::onUpdate);
            }
        } else if (payload instanceof PrivateXpRemovePayload remove) {
            hook.onRemove(remove.allocationId(), remove.reason());
        }
        return true;
    }
}
