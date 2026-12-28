package com.groupexp.client.hud;

import com.groupexp.client.GroupExpClient;
import com.groupexp.client.hud.GroupEffectIcons.MobEffectLookup;
import com.groupexp.client.hud.GroupEffectIcons.ResolvedEffect;
import com.groupexp.client.hud.GroupHudLayout.MemberRow;
import com.groupexp.client.hud.GroupHudLayout.PanelLayout;
import com.groupexp.networking.MemberEffect;
import com.groupexp.networking.MemberEffects;
import com.groupexp.networking.MemberSnapshot;
import com.groupexp.networking.sync.ClientGroupStateStore.GroupView;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.PlayerSkinRenderCache;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Shared (Fabric- and NeoForge-neutral) renderer for the top-left group HUD: one row per other
 * group member showing a small square player face icon, their username, and -- for online members
 * -- their current health as heart icons beneath the name, plus every status effect currently
 * active on them beneath that. The local player is omitted. Offline members are dimmed, kept in the
 * list, labeled {@code Offline}, and show neither health nor effects.
 * <p>
 * {@link #render(GuiGraphicsExtractor, DeltaTracker)} has the same {@code (GuiGraphicsExtractor,
 * DeltaTracker) -> void} shape as both loaders' client-side HUD hooks (Fabric's {@code HudElement}
 * and NeoForge's {@code GuiLayer}), so each loader's thin client entry point can register it
 * directly as a method reference with no adapter code.
 * <p>
 * <b>Effects.</b> The effect rows are gated by {@link GroupExpClient#showGroupEffects()}; with the
 * preference off nothing about the panel changes, because a member with no drawable effects
 * contributes no effect rows and the layout collapses to exactly the roster-only geometry (see
 * {@link GroupHudLayout}). Remaining durations are counted down locally from each effect's
 * synchronized end tick against the client level's own game tick, so a countdown costs no packets
 * and an effect stops being drawn the moment it runs out. Effect ids are resolved through the
 * connected client's registries and silently skipped when unknown (see {@link GroupEffectIcons}).
 * <p>
 * All geometry comes from {@link GroupHudLayout}, which is pure integer arithmetic and unit-tested
 * on its own; this class only reads client state and draws. Reads state from
 * {@link GroupHudAccess#stateStore()} only; never mutates it. Renders nothing while the
 * client/world is not ready (title screen, disconnecting, etc.), the local player does not
 * currently belong to a group, or the screen is too small to safely fit the panel.
 */
public final class GroupHudRenderer {

    private static final String ELLIPSIS = "\u2026";

    private static final int COLOR_ONLINE_NAME = 0xFFFFFFFF;
    private static final int COLOR_OFFLINE_NAME = 0xFFA0A0A0;
    private static final int COLOR_OFFLINE_LABEL = 0xFF808080;
    private static final int COLOR_HEADER = 0xFFE0E0E0;
    private static final int COLOR_OVERFLOW = 0xFFA0A0A0;
    private static final int COLOR_EFFECT_DURATION = 0xFFD8D8D8;
    private static final int COLOR_EFFECT_DURATION_HARMFUL = 0xFFFF9E9E;
    /** Opaque, darkened tint applied to offline members' face icons so they read as "dimmed". */
    private static final int TINT_OFFLINE_ICON = 0xFF787878;
    private static final int TINT_ONLINE_ICON = 0xFFFFFFFF;

    private static final Identifier HEART_CONTAINER_SPRITE = Identifier.withDefaultNamespace("hud/heart/container");
    private static final Identifier HEART_FULL_SPRITE = Identifier.withDefaultNamespace("hud/heart/full");
    private static final Identifier HEART_HALF_SPRITE = Identifier.withDefaultNamespace("hud/heart/half");

    private GroupHudRenderer() {
    }

    /**
     * Renders the group roster panel, or does nothing if there is currently nothing meaningful to
     * show. Safe to call every frame; intentionally has no side effects beyond drawing (state is
     * only ever read from {@link GroupHudAccess}).
     */
    public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null || minecraft.player == null) {
            // Not fully in-world yet (title screen, connecting, disconnecting, respawning): nothing
            // sensible to render, and the client-only Minecraft/level/player state isn't ready.
            return;
        }

        Optional<GroupView> maybeGroup = GroupHudAccess.stateStore().currentGroup();
        if (maybeGroup.isEmpty()) {
            return;
        }
        List<MemberSnapshot> members = membersVisibleTo(
                maybeGroup.get().members(),
                minecraft.player.getUUID()
        );
        if (members.isEmpty()) {
            return;
        }

        Font font = minecraft.font;
        List<List<ResolvedEffect>> effectsByMember = resolveEffects(minecraft.level, members);
        PanelLayout layout = GroupHudLayout.compute(graphics.guiWidth(), graphics.guiHeight(), font.lineHeight,
                effectCellWidth(font, effectsByMember), effectCounts(effectsByMember));
        if (!layout.visible()) {
            return;
        }

        graphics.fill(layout.panelX(), layout.panelY(), layout.panelRight(), layout.scissorBottom(),
                minecraft.options.getBackgroundColor(0.4F));

        graphics.enableScissor(layout.panelX(), layout.panelY(), layout.panelRight(), layout.scissorBottom());
        try {
            graphics.text(font, truncate(font, maybeGroup.get().groupName(), layout.contentWidth()),
                    layout.contentX(), layout.contentY(), COLOR_HEADER);

            for (MemberRow row : layout.rows()) {
                renderRow(graphics, minecraft, font, members.get(row.index()), effectsByMember.get(row.index()),
                        layout, row);
            }

            if (layout.overflowCount() > 0) {
                String overflowText = "+" + layout.overflowCount() + " more";
                graphics.text(font, truncate(font, overflowText, layout.contentWidth()), layout.contentX(),
                        layout.overflowRowY(), COLOR_OVERFLOW);
            }
        } finally {
            graphics.disableScissor();
        }
    }

    static List<MemberSnapshot> membersVisibleTo(List<MemberSnapshot> members, UUID localPlayerId) {
        return members.stream()
                .filter(member -> !member.id().equals(localPlayerId))
                .toList();
    }

    /**
     * Decides, per member and without touching any client or renderer state, which effects the HUD
     * should show right now.
     *
     * @param members          the visible (non-local) members, in peer order
     * @param showGroupEffects the client's {@code showGroupEffects} preference
     * @param currentGameTick  the client's current level game tick
     * @return one list per member, in the same order: empty when the preference is off or the member
     * is offline (effects are live server state that stops existing on disconnect), otherwise that
     * member's effects that have not run out yet at {@code currentGameTick}
     */
    static List<List<MemberEffect>> effectsToRender(List<MemberSnapshot> members, boolean showGroupEffects,
            long currentGameTick) {
        List<List<MemberEffect>> perMember = new ArrayList<>(members.size());
        for (MemberSnapshot member : members) {
            if (!showGroupEffects || !member.online()) {
                perMember.add(List.of());
            } else {
                perMember.add(MemberEffects.activeAt(member.effects(), currentGameTick));
            }
        }
        return List.copyOf(perMember);
    }

    /**
     * Resolves each member's drawable effects against the connected client's registries. Yields all
     * empty lists -- and so an unchanged, roster-only layout -- when the preference is off, when the
     * client's registries carry no mob effect registry, or when preferences have not been loaded yet.
     */
    private static List<List<ResolvedEffect>> resolveEffects(ClientLevel level, List<MemberSnapshot> members) {
        long gameTime = level.getGameTime();
        List<List<MemberEffect>> effectsByMember = effectsToRender(members, showGroupEffects(), gameTime);

        Optional<Registry<MobEffect>> registry = GroupEffectIcons.mobEffectRegistry(level.registryAccess());
        if (registry.isEmpty()) {
            return effectsByMember.stream().map(ignored -> List.<ResolvedEffect>of()).toList();
        }

        MobEffectLookup lookup = registry.get()::get;
        float tickrate = level.tickRateManager().tickrate();
        List<List<ResolvedEffect>> resolved = new ArrayList<>(effectsByMember.size());
        for (List<MemberEffect> effects : effectsByMember) {
            resolved.add(GroupEffectIcons.resolveAll(effects, lookup, gameTime, tickrate));
        }
        return resolved;
    }

    /**
     * @return the client's {@code showGroupEffects} preference, or {@code false} if the client-only
     * preferences have not been loaded yet (in which case the plain roster is still drawn rather
     * than failing the whole HUD)
     */
    private static boolean showGroupEffects() {
        try {
            return GroupExpClient.showGroupEffects();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    private static List<Integer> effectCounts(List<List<ResolvedEffect>> effectsByMember) {
        return effectsByMember.stream().map(List::size).toList();
    }

    /**
     * One shared cell width, measured from the widest duration text currently on screen, so effect
     * columns line up across a member's wrapped rows and across members.
     *
     * @return the cell width, or {@code 0} when nothing has effects to draw
     */
    private static int effectCellWidth(Font font, List<List<ResolvedEffect>> effectsByMember) {
        int widestDuration = 0;
        for (List<ResolvedEffect> effects : effectsByMember) {
            for (ResolvedEffect effect : effects) {
                widestDuration = Math.max(widestDuration, font.width(effect.duration()));
            }
        }
        return widestDuration == 0
                ? 0
                : GroupHudLayout.effectCellWidth(GroupHudLayout.EFFECT_ICON_SIZE,
                        GroupHudLayout.EFFECT_ICON_TEXT_GAP, widestDuration);
    }

    private static void renderRow(GuiGraphicsExtractor graphics, Minecraft minecraft, Font font, MemberSnapshot member,
            List<ResolvedEffect> effects, PanelLayout layout, MemberRow row) {
        boolean online = member.online();
        int rowX = layout.contentX();
        int rowY = row.y();

        int iconY = rowY + (row.contentHeight() - GroupHudLayout.FACE_ICON_SIZE) / 2;
        renderFace(graphics, minecraft, member, rowX, iconY, online);

        int nameX = rowX + layout.nameOffsetX();
        int nameColor = online ? COLOR_ONLINE_NAME : COLOR_OFFLINE_NAME;
        graphics.text(font, truncate(font, member.displayName(), layout.maxNameWidth()), nameX, rowY, nameColor);

        int secondLineY = rowY + font.lineHeight + GroupHudLayout.NAME_HEALTH_GAP;
        if (online) {
            renderHearts(graphics, nameX, secondLineY, layout.maxNameWidth(), member.health(), member.maxHealth());
            renderEffects(graphics, font, effects, nameX, row.effectsY(), layout, row);
        } else {
            graphics.text(font, "Offline", nameX, secondLineY, COLOR_OFFLINE_LABEL);
        }
    }

    /**
     * Resolves and draws a member's face icon via vanilla's own {@code PlayerSkinRenderCache}, which
     * transparently falls back to the deterministic per-UUID default (Steve/Alex) skin whenever the
     * member's cached texture is missing or hasn't finished resolving yet -- so missing skin/profile
     * data never needs special-case handling here.
     */
    private static void renderFace(GuiGraphicsExtractor graphics, Minecraft minecraft, MemberSnapshot member, int x,
            int y, boolean online) {
        ResolvableProfile profile = MemberSkinProfiles.resolvableProfile(member);
        PlayerSkinRenderCache.RenderInfo renderInfo = minecraft.playerSkinRenderCache().getOrDefault(profile);
        int tint = online ? TINT_ONLINE_ICON : TINT_OFFLINE_ICON;
        PlayerFaceExtractor.extractRenderState(graphics, renderInfo.playerSkin(), x, y, GroupHudLayout.FACE_ICON_SIZE,
                tint);
    }

    /**
     * Draws a compact heart row for {@code health}/{@code maxHealth}, mirroring vanilla's own
     * container/full/half heart composition (see {@code Hud#extractHearts}) but width-constrained:
     * if there isn't enough room to space out every heart legibly (e.g. a very high max health, the
     * in-game analogue of stacked absorption/max-health boosts, or many members squeezing the panel
     * narrow), it falls back to a compact numeric "current / max" label instead of overlapping icons.
     */
    private static void renderHearts(GuiGraphicsExtractor graphics, int x, int y, int maxWidth, float health,
            float maxHealth) {
        if (maxHealth <= 0f) {
            return;
        }
        float clampedHealth = Mth.clamp(health, 0f, maxHealth);
        int containerCount = Math.max(1, Mth.ceil(maxHealth / 2.0F));
        int currentHp = Mth.ceil(clampedHealth);

        int spacing = Math.min(GroupHudLayout.HEART_SIZE, Math.max(1, maxWidth / containerCount));
        if (spacing <= 3) {
            String label = Math.round(clampedHealth) + " / " + Math.round(maxHealth);
            graphics.text(Minecraft.getInstance().font, label, x, y, COLOR_OFFLINE_LABEL);
            return;
        }

        for (int i = 0; i < containerCount; i++) {
            int heartX = x + i * spacing;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_CONTAINER_SPRITE, heartX, y,
                    GroupHudLayout.HEART_SIZE, GroupHudLayout.HEART_SIZE);
            int start = i * 2;
            if (start < currentHp) {
                boolean half = start + 1 == currentHp;
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, half ? HEART_HALF_SPRITE : HEART_FULL_SPRITE,
                        heartX, y, GroupHudLayout.HEART_SIZE, GroupHudLayout.HEART_SIZE);
            }
        }
    }

    /**
     * Draws one member's effects as a wrapped grid of {@code [icon] mm:ss} cells beneath their
     * hearts, in the canonical order the effect set was normalized into, spanning as many rows as
     * the effects need. If the grid could not hold every effect -- only reachable when a member
     * carries far more effects than the panel has room for -- the final cell becomes a {@code +N}
     * marker so the list never looks silently short. On a screen with no vertical budget for even
     * one effect row, nothing is drawn and the row stays exactly as tall as a roster-only row.
     */
    private static void renderEffects(GuiGraphicsExtractor graphics, Font font, List<ResolvedEffect> effects, int x,
            int y, PanelLayout layout, MemberRow row) {
        if (row.effectRows() == 0) {
            return;
        }
        int perRow = layout.effectsPerRow();
        int stride = layout.effectCellWidth() + GroupHudLayout.EFFECT_CELL_GAP;
        int rowHeight = layout.effectRowHeight();
        int iconOffsetY = (rowHeight - GroupHudLayout.EFFECT_ICON_SIZE) / 2;
        int textOffsetY = (rowHeight - font.lineHeight) / 2;
        int textOffsetX = GroupHudLayout.EFFECT_ICON_SIZE + GroupHudLayout.EFFECT_ICON_TEXT_GAP;

        int drawn = Math.min(row.visibleEffectCount(), effects.size());
        for (int i = 0; i < drawn; i++) {
            ResolvedEffect effect = effects.get(i);
            int cellX = x + (i % perRow) * stride;
            int cellY = y + (i / perRow) * rowHeight;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, effect.sprite(), cellX, cellY + iconOffsetY,
                    GroupHudLayout.EFFECT_ICON_SIZE, GroupHudLayout.EFFECT_ICON_SIZE);
            graphics.text(font, effect.duration(), cellX + textOffsetX, cellY + textOffsetY,
                    effect.beneficial() ? COLOR_EFFECT_DURATION : COLOR_EFFECT_DURATION_HARMFUL);
        }

        if (row.hiddenEffectCount() > 0) {
            int cellX = x + (drawn % perRow) * stride;
            int cellY = y + (drawn / perRow) * rowHeight;
            graphics.text(font, "+" + row.hiddenEffectCount(), cellX, cellY + textOffsetY, COLOR_OVERFLOW);
        }
    }

    private static String truncate(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        int ellipsisWidth = font.width(ELLIPSIS);
        if (maxWidth <= ellipsisWidth) {
            return font.plainSubstrByWidth(text, Math.max(0, maxWidth));
        }
        return font.plainSubstrByWidth(text, maxWidth - ellipsisWidth) + ELLIPSIS;
    }
}
