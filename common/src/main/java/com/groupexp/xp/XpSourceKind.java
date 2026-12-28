package com.groupexp.xp;

/**
 * Categorizes what produced a candidate {@link XpDropEvent}, so {@link XpSplitService} can tell
 * genuine mob-kill experience (the only kind this package ever redistributes) apart from every
 * other way the game awards experience (smelting, breeding, fishing, trading, mining ores that
 * drop XP directly, etc.). Anything other than {@link #MOB_KILL} is always left to vanilla
 * behavior untouched.
 */
public enum XpSourceKind {

    /**
     * The experience originates from a player finishing off a living mob (or being credited with
     * the kill, e.g. via a tamed wolf or splash potion). This is the only source XP splitting
     * ever acts on.
     */
    MOB_KILL,

    /**
     * Any other origin of experience (block breaking, smelting, breeding, fishing, trading, etc.).
     * XP splitting always defers to vanilla behavior for these.
     */
    OTHER
}
