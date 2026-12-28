package com.groupexp.client.hud;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.StringUtil;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the vanilla client members the group HUD's effect rows are pinned to, so a Minecraft
 * update that renames or reshapes one of them fails this build instead of silently breaking (or
 * crashing) the HUD at runtime.
 * <p>
 * These are deliberately reflective: they assert the shape of the API, not its behavior, which is
 * covered by {@link GroupEffectIconsTest} and {@link GroupHudLayoutTest}.
 */
class GroupHudEffectTargetsTest {

    @Test
    void theVanillaStatusEffectSpriteLookupStillExists() throws NoSuchMethodException {
        // Using vanilla's own mapping is what makes modded and resource-pack effect icons work
        // without any special handling in this mod.
        Method getMobEffectSprite = Hud.class.getMethod("getMobEffectSprite", Holder.class);

        assertTrue(Modifier.isStatic(getMobEffectSprite.getModifiers()));
        assertEquals(Identifier.class, getMobEffectSprite.getReturnType());
    }

    @Test
    void theClientRegistryLookupTheHudResolvesEffectIdsThroughStillExists() throws NoSuchMethodException {
        assertEquals(RegistryAccess.class, Level.class.getMethod("registryAccess").getReturnType());
        assertEquals(Optional.class, RegistryAccess.class.getMethod("lookup", net.minecraft.resources.ResourceKey.class)
                .getReturnType());
        // Optional-returning, so an id no mob effect is registered for is skipped instead of throwing.
        assertEquals(Optional.class, Registry.class.getMethod("get", Identifier.class).getReturnType());
        assertEquals(Optional.class, Holder.class.getMethod("unwrapKey").getReturnType());
        assertEquals(boolean.class, Holder.class.getMethod("isBound").getReturnType());
        assertEquals(boolean.class, MobEffect.class.getMethod("isBeneficial").getReturnType());
    }

    @Test
    void theIdParserThatRejectsMalformedEffectIdsStillExists() throws NoSuchMethodException {
        Method tryParse = Identifier.class.getMethod("tryParse", String.class);

        assertTrue(Modifier.isStatic(tryParse.getModifiers()));
        assertEquals(Identifier.class, tryParse.getReturnType());
        assertEquals(Identifier.class, Identifier.class.getMethod("withPrefix", String.class).getReturnType());
    }

    @Test
    void theVanillaDurationFormattingAndTickRateStillExist() throws NoSuchMethodException {
        Method formatTickDuration = StringUtil.class.getMethod("formatTickDuration", int.class, float.class);

        assertTrue(Modifier.isStatic(formatTickDuration.getModifiers()));
        assertEquals(String.class, formatTickDuration.getReturnType());
        assertEquals(TickRateManager.class, Level.class.getMethod("tickRateManager").getReturnType());
        assertEquals(float.class, TickRateManager.class.getMethod("tickrate").getReturnType());
        // The clock the client counts effect durations down against.
        assertEquals(long.class, Level.class.getMethod("getGameTime").getReturnType());
    }

    @Test
    void theDrawingCallsTheHudPanelIsBuiltFromStillExist() throws NoSuchMethodException {
        assertEquals(void.class, GuiGraphicsExtractor.class
                .getMethod("blitSprite", com.mojang.blaze3d.pipeline.RenderPipeline.class, Identifier.class,
                        int.class, int.class, int.class, int.class)
                .getReturnType());
        assertEquals(void.class, GuiGraphicsExtractor.class
                .getMethod("text", Font.class, Component.class, int.class, int.class, int.class)
                .getReturnType());
        assertEquals(void.class, GuiGraphicsExtractor.class
                .getMethod("enableScissor", int.class, int.class, int.class, int.class)
                .getReturnType());
        assertEquals(void.class, GuiGraphicsExtractor.class.getMethod("disableScissor").getReturnType());
        assertEquals(int.class, GuiGraphicsExtractor.class.getMethod("guiWidth").getReturnType());
        assertEquals(int.class, GuiGraphicsExtractor.class.getMethod("guiHeight").getReturnType());
        assertEquals(int.class, Font.class.getMethod("width", net.minecraft.network.chat.FormattedText.class)
                .getReturnType());
    }
}
