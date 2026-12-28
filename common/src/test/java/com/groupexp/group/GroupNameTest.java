package com.groupexp.group;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the documented group-name contract: 1-32 ASCII letters/digits/underscores/hyphens,
 * case-insensitive identity, and preserved original casing for display.
 */
class GroupNameTest {

    @Test
    void acceptsEveryAllowedCharacterAndBoundaryLength() {
        assertTrue(GroupName.isValid("a"));
        assertTrue(GroupName.isValid("Raiders-2_alpha"));
        assertTrue(GroupName.isValid("A".repeat(32)));
    }

    @Test
    void rejectsEmptyTooLongNullAndDisallowedCharacters() {
        assertFalse(GroupName.isValid(null));
        assertFalse(GroupName.isValid(""));
        assertFalse(GroupName.isValid("A".repeat(33)));
        assertFalse(GroupName.isValid("two words"));
        assertFalse(GroupName.isValid("emoji\uD83D\uDE00"));
        assertFalse(GroupName.isValid("dots.not.allowed"));
        assertFalse(GroupName.isValid("new\nline"));
        assertTrue(GroupName.tryParse("nope!").isEmpty());
    }

    @Test
    void identityIsCaseInsensitiveWhileDisplayFormKeepsOriginalCasing() {
        GroupName typed = GroupName.tryParse("MiXeD_Case").orElseThrow();
        GroupName retyped = GroupName.tryParse("mixed_case").orElseThrow();

        assertEquals("MiXeD_Case", typed.raw());
        assertEquals("mixed_case", typed.key());
        assertEquals(typed, retyped);
        assertEquals(typed.hashCode(), retyped.hashCode());
        assertNotEquals(typed.raw(), retyped.raw());
    }

    @Test
    void tryParseNeverThrowsForMalformedInput() {
        Optional<GroupName> parsed = GroupName.tryParse("   ");
        assertTrue(parsed.isEmpty());
    }
}
