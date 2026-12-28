package com.groupexp.client.hud;

import com.groupexp.networking.sync.ClientGroupStateStore;

/**
 * Client-only, loader-neutral access point for the local player's {@link ClientGroupStateStore}.
 * <p>
 * This is the single shared instance the HUD (see {@link GroupHudRenderer}) reads from every
 * frame, and the seam through which a future loader-specific network adapter (the code that
 * actually deserializes incoming packets into {@code GroupSyncPayload}s) should feed applied
 * updates via {@link ClientGroupStateStore#apply(com.groupexp.networking.GroupSyncPayload)}. Only
 * one store exists per client JVM, matching the fact that a client only ever represents a single
 * local player's own group.
 * <p>
 * Must only be touched from client-side code/threads (e.g. the render thread); like
 * {@link ClientGroupStateStore} itself, it is not thread-safe.
 */
public final class GroupHudAccess {

    private static final ClientGroupStateStore STATE_STORE = new ClientGroupStateStore();

    private GroupHudAccess() {
    }

    /**
     * @return the single client-side group state store, shared by the HUD renderer and (once
     * wired up) the loader-specific network adapter that feeds it
     */
    public static ClientGroupStateStore stateStore() {
        return STATE_STORE;
    }
}
