package com.groupexp.client;

import com.groupexp.Constants;
import com.groupexp.client.config.ClientConfigDirectoryProvider;
import com.groupexp.client.config.ClientPreferences;
import com.groupexp.client.config.ClientPreferencesService;
import com.groupexp.client.hud.GroupHudAccess;
import com.groupexp.client.privatexp.PrivateXpClientAccess;
import com.groupexp.client.privatexp.PrivateXpWorldRenderer;
import com.groupexp.networking.PayloadDecodeException;
import com.groupexp.networking.minecraft.GroupSyncPacket;
import com.groupexp.networking.minecraft.PrivateXpPacket;

import java.util.Objects;

/**
 * The single, loader-neutral client-side entry point: both loaders' client initializers install the
 * same visual hook here, load the same client-only preferences, hand every received packet to the
 * same apply methods, and clear the same stores on connect/disconnect, so Fabric and NeoForge
 * clients behave identically.
 * <p>
 * Every method here must be called on the client (render) thread. Both loaders' networking APIs
 * already guarantee that -- Fabric dispatches play payload handlers on the render thread, and
 * NeoForge's {@code PayloadRegistrar} wraps handlers onto the main thread by default -- so the
 * loader adapters only have to forward, never schedule.
 * <p>
 * Client-only by construction (it touches {@link GroupHudAccess} and the client renderer), so it is
 * referenced exclusively from each loader's client entry point and never loaded on a dedicated
 * server.
 */
public final class GroupExpClient {

    private static ClientPreferencesService preferencesService;

    private GroupExpClient() {
    }

    /** Installs the shared private XP visual hook. Called once during client initialization. */
    public static void install() {
        PrivateXpClientAccess.setVisualHook(PrivateXpWorldRenderer.INSTANCE);
    }

    /**
     * Loads (or creates) the shared client-only preferences and installs the visual hook. Called
     * once, during client initialization, by each loader's client entry point in place of
     * {@link #install()}.
     *
     * @param configDirectoryProvider the platform's client configuration directory
     * @throws com.groupexp.client.config.ClientPreferencesException if the on-disk preferences exist
     *                                                                but are invalid
     * @throws java.io.UncheckedIOException                          if the preferences file cannot be
     *                                                                read or created
     */
    public static void init(ClientConfigDirectoryProvider configDirectoryProvider) {
        Objects.requireNonNull(configDirectoryProvider, "configDirectoryProvider");
        preferencesService = new ClientPreferencesService(configDirectoryProvider);
        preferencesService.get();
        install();
    }

    /**
     * Returns the shared client preferences service created during initialization, for callers
     * (HUD, effect renderers, options screens, ...) that need to read or reload preferences directly.
     *
     * @return the shared client preferences service created during {@link #init}
     * @throws IllegalStateException if called before {@link #init} has run
     */
    public static ClientPreferencesService preferencesService() {
        if (preferencesService == null) {
            throw new IllegalStateException("GroupExpClient.init(...) has not run yet");
        }
        return preferencesService;
    }

    /**
     * @return the current client-only preferences (default: group effects shown)
     * @throws IllegalStateException if called before {@link #init} has run
     */
    public static ClientPreferences preferences() {
        return preferencesService().get();
    }

    /**
     * @return whether group-driven visual effects should currently be rendered on this client
     * @throws IllegalStateException if called before {@link #init} has run
     */
    public static boolean showGroupEffects() {
        return preferences().showGroupEffects();
    }

    /**
     * Updates whether group-driven visual effects should be rendered on this client and persists the
     * change to disk immediately and atomically.
     *
     * @throws IllegalStateException        if called before {@link #init} has run
     * @throws java.io.UncheckedIOException if the preference file cannot be written to disk
     */
    public static void setShowGroupEffects(boolean showGroupEffects) {
        preferencesService().setShowGroupEffects(showGroupEffects);
    }

    /**
     * Applies one group sync packet. Malformed or too-new payloads are logged and dropped rather
     * than propagated, so a mismatched build degrades to a stale HUD instead of disconnecting.
     */
    public static void handleGroupSync(GroupSyncPacket packet) {
        try {
            GroupHudAccess.stateStore().apply(packet.toPayload());
        } catch (PayloadDecodeException e) {
            Constants.LOG.warn("Discarding unreadable group sync payload: {}", e.getMessage());
        }
    }

    /** Applies one private XP packet and notifies the visual hook. See {@link #handleGroupSync}. */
    public static void handlePrivateXp(PrivateXpPacket packet) {
        try {
            PrivateXpClientAccess.applyAndNotify(packet.toPayload());
        } catch (PayloadDecodeException e) {
            Constants.LOG.warn("Discarding unreadable private XP payload: {}", e.getMessage());
        }
    }

    /** Draws private XP visuals; called from each loader's client world-render hook. */
    public static void renderWorld() {
        PrivateXpWorldRenderer.INSTANCE.renderWorld();
    }

    /**
     * Clears every client-side store. Called both when a play connection is established and when it
     * ends, because the server restarts its per-recipient sequence numbering for each new connection
     * (and each different world) -- keeping stale state would make the store reject the fresh
     * snapshot as out of order.
     */
    public static void resetClientState() {
        GroupHudAccess.stateStore().reset();
        PrivateXpClientAccess.store().reset();
    }
}
