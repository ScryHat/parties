package com.groupexp.client.hud;

import com.groupexp.client.hud.GroupHudLayout.MemberRow;
import com.groupexp.client.hud.GroupHudLayout.PanelLayout;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the HUD's geometry as pure arithmetic: dynamic member row heights, effect cell sizing
 * and wrapping, the panel's total height, clipping, and how many members stay visible on a
 * constrained screen.
 * <p>
 * The first test is the compatibility guard for the whole feature: with the {@code showGroupEffects}
 * preference off (no member has drawable effects) the computed panel must be byte-for-byte the
 * geometry the HUD used before status effects existed, which {@link #legacyPanelHeight} reproduces
 * independently.
 */
class GroupHudLayoutTest {

    private static final int LINE_HEIGHT = 9;
    private static final int WIDE_SCREEN = 640;
    private static final int TALL_SCREEN = 480;
    /** A 12px icon, a 1px gap and a "00:00"-sized duration: the realistic in-game cell width. */
    private static final int CELL_WIDTH = GroupHudLayout.effectCellWidth(GroupHudLayout.EFFECT_ICON_SIZE,
            GroupHudLayout.EFFECT_ICON_TEXT_GAP, 29);

    @Test
    void withoutEffectsTheLayoutIsExactlyTheRosterOnlyLayout() {
        for (int memberCount = 1; memberCount <= 12; memberCount++) {
            for (int guiHeight : new int[]{120, 200, 240, 480, 1080}) {
                PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, guiHeight, LINE_HEIGHT, 0,
                        counts(memberCount, 0));

                int expectedVisible = legacyVisibleCount(guiHeight, memberCount);
                assertTrue(layout.visible());
                assertEquals(expectedVisible, layout.visibleCount(),
                        "visible rows for " + memberCount + " members on a " + guiHeight + "px screen");
                assertEquals(memberCount - expectedVisible, layout.overflowCount());
                assertEquals(legacyPanelHeight(guiHeight, memberCount), layout.panelHeight(),
                        "panel height for " + memberCount + " members on a " + guiHeight + "px screen");
                for (MemberRow row : layout.rows()) {
                    assertEquals(0, row.effectRows(), "no effects means no effect rows");
                    assertEquals(GroupHudLayout.baseContentHeight(LINE_HEIGHT) + GroupHudLayout.ROW_SPACING,
                            row.height());
                }
            }
        }
    }

    @Test
    void panelIsAnchoredAtTheMarginAndSizedFromTheContent() {
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, 0, counts(2, 0));

        assertEquals(GroupHudLayout.MARGIN, layout.panelX());
        assertEquals(GroupHudLayout.MARGIN, layout.panelY());
        assertEquals(GroupHudLayout.MARGIN + GroupHudLayout.CONTENT_PADDING, layout.contentX());
        assertEquals(GroupHudLayout.MARGIN + GroupHudLayout.CONTENT_PADDING, layout.contentY());
        assertEquals(GroupHudLayout.DEFAULT_MAX_NAME_WIDTH, layout.maxNameWidth());
        assertEquals(GroupHudLayout.FACE_ICON_SIZE + GroupHudLayout.ICON_TEXT_GAP
                + GroupHudLayout.DEFAULT_MAX_NAME_WIDTH, layout.contentWidth());
        assertEquals(layout.contentWidth() + GroupHudLayout.CONTENT_PADDING * 2, layout.panelWidth());
        assertEquals(GroupHudLayout.FACE_ICON_SIZE + GroupHudLayout.ICON_TEXT_GAP, layout.nameOffsetX());
    }

    @Test
    void onlyMembersWithEffectsGetTallerRows() {
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH,
                List.of(0, 1, 0));

        int baseHeight = GroupHudLayout.baseContentHeight(LINE_HEIGHT) + GroupHudLayout.ROW_SPACING;
        int effectRowHeight = GroupHudLayout.effectRowHeight(LINE_HEIGHT);
        assertEquals(baseHeight, layout.rows().get(0).height());
        assertEquals(baseHeight + GroupHudLayout.EFFECT_ROWS_GAP + effectRowHeight, layout.rows().get(1).height());
        assertEquals(baseHeight, layout.rows().get(2).height());
        assertEquals(0, layout.rows().get(0).effectRows());
        assertEquals(1, layout.rows().get(1).effectRows());
    }

    @Test
    void rowsAreStackedContiguouslyInPeerOrder() {
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH,
                List.of(0, 5, 2, 0));

        int expectedY = layout.contentY() + layout.headerHeight();
        for (int i = 0; i < layout.rows().size(); i++) {
            MemberRow row = layout.rows().get(i);
            assertEquals(i, row.index(), "rows keep the deterministic peer order");
            assertEquals(expectedY, row.y());
            assertEquals(row.y() + row.contentHeight() + GroupHudLayout.EFFECT_ROWS_GAP, row.effectsY());
            expectedY += row.height();
        }
        assertEquals(expectedY, layout.overflowRowY());
        assertEquals(layout.contentY() + layout.headerHeight() + totalRowHeight(layout)
                + GroupHudLayout.CONTENT_PADDING, layout.panelBottom());
    }

    @Test
    void effectsWrapOntoAdditionalRowsWithinTheContentWidth() {
        int perRow = GroupHudLayout.effectsPerRow(GroupHudLayout.DEFAULT_MAX_NAME_WIDTH, CELL_WIDTH,
                GroupHudLayout.EFFECT_CELL_GAP);
        assertTrue(perRow >= 1);
        assertTrue(perRow * CELL_WIDTH + (perRow - 1) * GroupHudLayout.EFFECT_CELL_GAP
                <= GroupHudLayout.DEFAULT_MAX_NAME_WIDTH, "a full row of cells fits the content width");
        assertTrue((perRow + 1) * CELL_WIDTH + perRow * GroupHudLayout.EFFECT_CELL_GAP
                > GroupHudLayout.DEFAULT_MAX_NAME_WIDTH, "one more cell would not fit");

        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH,
                List.of(perRow, perRow + 1, perRow * 3));

        assertEquals(perRow, layout.effectsPerRow());
        assertEquals(1, layout.rows().get(0).effectRows());
        assertEquals(2, layout.rows().get(1).effectRows());
        assertEquals(3, layout.rows().get(2).effectRows());
        for (MemberRow row : layout.rows()) {
            assertEquals(0, row.hiddenEffectCount(), "everything fits, so nothing is dropped");
        }
        assertEquals(perRow * 3, layout.rows().get(2).visibleEffectCount());
    }

    @Test
    void oneCellPerRowWhenTheCellIsWiderThanTheColumn() {
        assertEquals(1, GroupHudLayout.effectsPerRow(40, 400, GroupHudLayout.EFFECT_CELL_GAP));
        assertEquals(1, GroupHudLayout.effectsPerRow(0, 0, GroupHudLayout.EFFECT_CELL_GAP));

        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, 400, List.of(3));

        assertEquals(1, layout.effectsPerRow());
        assertEquals(3, layout.rows().getFirst().effectRows());
        assertEquals(3, layout.rows().getFirst().visibleEffectCount());
    }

    @Test
    void effectRowsPerMemberAreCappedSoOneMemberCannotEatThePanel() {
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH,
                List.of(64, 0));

        MemberRow buffed = layout.rows().getFirst();
        assertEquals(GroupHudLayout.MAX_EFFECT_ROWS_PER_MEMBER, buffed.effectRows());
        int capacity = buffed.effectRows() * layout.effectsPerRow();
        assertEquals(capacity - 1, buffed.visibleEffectCount(), "the last cell becomes the +N marker");
        assertEquals(64 - buffed.visibleEffectCount(), buffed.hiddenEffectCount());
        assertEquals(2, layout.visibleCount(), "the second member is still shown");
    }

    @Test
    void effectRowsShrinkWhenThereIsNoVerticalRoomForThem() {
        int baseRowHeight = GroupHudLayout.baseContentHeight(LINE_HEIGHT) + GroupHudLayout.ROW_SPACING;
        int effectRowHeight = GroupHudLayout.effectRowHeight(LINE_HEIGHT);

        assertEquals(0, GroupHudLayout.maxEffectRows(baseRowHeight, baseRowHeight, effectRowHeight,
                GroupHudLayout.EFFECT_ROWS_GAP));
        assertEquals(1, GroupHudLayout.maxEffectRows(baseRowHeight + GroupHudLayout.EFFECT_ROWS_GAP + effectRowHeight,
                baseRowHeight, effectRowHeight, GroupHudLayout.EFFECT_ROWS_GAP));
        assertEquals(GroupHudLayout.MAX_EFFECT_ROWS_PER_MEMBER,
                GroupHudLayout.maxEffectRows(4000, baseRowHeight, effectRowHeight, GroupHudLayout.EFFECT_ROWS_GAP));

        int shortScreen = GroupHudLayout.MARGIN * 2 + GroupHudLayout.CONTENT_PADDING * 2
                + (LINE_HEIGHT + GroupHudLayout.HEADER_GAP) + baseRowHeight;
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, shortScreen, LINE_HEIGHT, CELL_WIDTH, List.of(4));

        assertEquals(0, layout.rows().getFirst().effectRows(), "no room for effects, so the row stays compact");
        assertEquals(baseRowHeight, layout.rows().getFirst().height());
        assertEquals(4, layout.rows().getFirst().hiddenEffectCount());
    }

    @Test
    void hidesThePanelWhenTheScreenIsTooNarrowForALegibleRow() {
        int narrowest = GroupHudLayout.MIN_NAME_WIDTH + GroupHudLayout.MARGIN * 2
                + GroupHudLayout.CONTENT_PADDING * 2 + GroupHudLayout.FACE_ICON_SIZE + GroupHudLayout.ICON_TEXT_GAP;

        assertTrue(GroupHudLayout.compute(narrowest, TALL_SCREEN, LINE_HEIGHT, 0, counts(1, 0)).visible());

        PanelLayout hidden = GroupHudLayout.compute(narrowest - 1, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH,
                counts(3, 2));

        assertFalse(hidden.visible());
        assertEquals(List.of(), hidden.rows());
        assertEquals(0, hidden.panelWidth());
    }

    @Test
    void hidesThePanelWhenThereAreNoVisibleMembers() {
        assertFalse(GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH, List.of()).visible());
    }

    @Test
    void keepsOneMemberAndOverflowsTheRestOnAVeryShortScreen() {
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, 40, LINE_HEIGHT, CELL_WIDTH, counts(6, 3));

        assertTrue(layout.visible());
        assertEquals(1, layout.visibleCount());
        assertEquals(5, layout.overflowCount());
        assertEquals(0, layout.rows().getFirst().effectRows(), "a short screen has no budget for effect rows");
    }

    @Test
    void overflowLineAlwaysFitsInsideThePanelBudget() {
        for (int guiHeight = 60; guiHeight <= 400; guiHeight += 7) {
            PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, guiHeight, LINE_HEIGHT, CELL_WIDTH,
                    counts(20, 2));
            if (layout.overflowCount() == 0 || layout.visibleCount() == 1) {
                continue;
            }
            int rowsHeight = totalRowHeight(layout)
                    + GroupHudLayout.baseContentHeight(LINE_HEIGHT) + GroupHudLayout.ROW_SPACING;
            int available = guiHeight - GroupHudLayout.MARGIN * 2 - GroupHudLayout.CONTENT_PADDING * 2
                    - layout.headerHeight();
            assertTrue(rowsHeight <= available,
                    "rows plus the overflow line must fit the free height at " + guiHeight + "px");
        }
    }

    @Test
    void tallEffectRowsReduceHowManyMembersFit() {
        PanelLayout withoutEffects = GroupHudLayout.compute(WIDE_SCREEN, 200, LINE_HEIGHT, CELL_WIDTH,
                counts(8, 0));
        PanelLayout withEffects = GroupHudLayout.compute(WIDE_SCREEN, 200, LINE_HEIGHT, CELL_WIDTH,
                counts(8, 4));

        assertTrue(withEffects.visibleCount() < withoutEffects.visibleCount(),
                "taller rows mean fewer members fit");
        assertEquals(8 - withEffects.visibleCount(), withEffects.overflowCount());
        assertTrue(withEffects.panelHeight() <= 200 - GroupHudLayout.MARGIN,
                "the panel still fits the screen");
    }

    @Test
    void neverRendersMoreThanTheHardCapOfRows() {
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, 4000, LINE_HEIGHT, CELL_WIDTH, counts(100, 0));

        assertEquals(GroupHudLayout.MAX_VISIBLE_ROWS_HARD_CAP, layout.visibleCount());
        assertEquals(100 - GroupHudLayout.MAX_VISIBLE_ROWS_HARD_CAP, layout.overflowCount());
    }

    @Test
    void clipsThePanelToTheBottomOfTheScreen() {
        assertEquals(50, GroupHudLayout.clipBottom(4, 100, 50));
        assertEquals(104, GroupHudLayout.clipBottom(4, 100, 400));

        PanelLayout roomy = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH, counts(2, 2));
        assertFalse(roomy.clipped());
        assertEquals(roomy.panelBottom(), roomy.scissorBottom());

        PanelLayout cramped = GroupHudLayout.compute(WIDE_SCREEN, 40, LINE_HEIGHT, CELL_WIDTH, counts(3, 0));
        assertTrue(cramped.clipped(), "a row that cannot fit is clipped instead of overflowing the screen");
        assertEquals(40, cramped.scissorBottom());
    }

    @Test
    void effectCellWidthIsIconPlusGapPlusText() {
        assertEquals(12 + 1 + 29, GroupHudLayout.effectCellWidth(12, 1, 29));
        assertThrows(IllegalArgumentException.class, () -> GroupHudLayout.effectCellWidth(12, 1, -1));
    }

    @Test
    void effectRowCountWrapsAndRespectsItsCap() {
        assertEquals(0, GroupHudLayout.effectRowCount(0, 2, 6));
        assertEquals(1, GroupHudLayout.effectRowCount(1, 2, 6));
        assertEquals(1, GroupHudLayout.effectRowCount(2, 2, 6));
        assertEquals(2, GroupHudLayout.effectRowCount(3, 2, 6));
        assertEquals(6, GroupHudLayout.effectRowCount(64, 2, 6));
        assertEquals(0, GroupHudLayout.effectRowCount(5, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> GroupHudLayout.effectRowCount(-1, 2, 6));
        assertThrows(IllegalArgumentException.class, () -> GroupHudLayout.effectRowCount(1, 0, 6));
    }

    @Test
    void memberRowHeightAddsOnlyTheEffectRowsThatExist() {
        int base = GroupHudLayout.baseContentHeight(LINE_HEIGHT);

        assertEquals(base + GroupHudLayout.ROW_SPACING, GroupHudLayout.memberRowHeight(base, 0, 12));
        assertEquals(base + GroupHudLayout.ROW_SPACING + GroupHudLayout.EFFECT_ROWS_GAP + 12,
                GroupHudLayout.memberRowHeight(base, 1, 12));
        assertEquals(base + GroupHudLayout.ROW_SPACING + GroupHudLayout.EFFECT_ROWS_GAP + 36,
                GroupHudLayout.memberRowHeight(base, 3, 12));
    }

    @Test
    void everyDrawnCellIncludingTheMarkerAlwaysHasASlotInTheGrid() {
        // The renderer places cell i at (i % effectsPerRow, i / effectsPerRow) and puts the "+N"
        // marker in the next slot, so the grid must always have room for both.
        for (int effectCount = 0; effectCount <= 64; effectCount++) {
            for (int cellWidth : new int[]{CELL_WIDTH, 20, 400}) {
                PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, cellWidth,
                        List.of(effectCount));
                MemberRow row = layout.rows().getFirst();
                int capacity = row.effectRows() * layout.effectsPerRow();
                int slotsUsed = row.visibleEffectCount() + (row.hiddenEffectCount() > 0 ? 1 : 0);

                assertTrue(slotsUsed <= capacity,
                        "slots used (" + slotsUsed + ") must fit the grid (" + capacity + ") for " + effectCount
                                + " effects at cell width " + cellWidth);
                assertEquals(effectCount, row.visibleEffectCount() + row.hiddenEffectCount(),
                        "every effect is either drawn or counted as hidden");
                assertTrue(row.visibleEffectCount() <= effectCount);
            }
        }
    }

    @Test
    void rejectsNonsensicalInput() {
        assertThrows(NullPointerException.class,
                () -> GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, 0, null));
        assertThrows(IllegalArgumentException.class,
                () -> GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, 0, 0, List.of(1)));
        assertThrows(IllegalArgumentException.class,
                () -> GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, -1, List.of(1)));
        assertThrows(IllegalArgumentException.class,
                () -> GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, 0, List.of(-1)));
    }

    private static int totalRowHeight(PanelLayout layout) {
        int total = 0;
        for (MemberRow row : layout.rows()) {
            total += row.height();
        }
        return total;
    }

    private static List<Integer> counts(int memberCount, int effectsPerMember) {
        return Collections.nCopies(memberCount, effectsPerMember);
    }

    /**
     * The pre-effects row-fitting rule, reproduced independently: as many uniform rows as fit under
     * the header, minus one for the "+N more" line when anyone is left out, always at least one.
     */
    private static int legacyVisibleCount(int guiHeight, int memberCount) {
        int rowHeight = GroupHudLayout.baseContentHeight(LINE_HEIGHT) + GroupHudLayout.ROW_SPACING;
        int headerHeight = LINE_HEIGHT + GroupHudLayout.HEADER_GAP;
        int availableHeight = guiHeight - GroupHudLayout.MARGIN * 2 - GroupHudLayout.CONTENT_PADDING * 2
                - headerHeight;
        int maxVisibleRows = Math.max(1,
                Math.min(GroupHudLayout.MAX_VISIBLE_ROWS_HARD_CAP, availableHeight / rowHeight));
        return memberCount > maxVisibleRows ? Math.max(1, maxVisibleRows - 1) : memberCount;
    }

    /** The pre-effects panel height, reproduced independently. */
    private static int legacyPanelHeight(int guiHeight, int memberCount) {
        int rowHeight = GroupHudLayout.baseContentHeight(LINE_HEIGHT) + GroupHudLayout.ROW_SPACING;
        int headerHeight = LINE_HEIGHT + GroupHudLayout.HEADER_GAP;
        int visibleCount = legacyVisibleCount(guiHeight, memberCount);
        int overflowCount = memberCount - visibleCount;
        int rowsHeight = visibleCount * rowHeight + (overflowCount > 0 ? rowHeight : 0);
        return headerHeight + rowsHeight + GroupHudLayout.CONTENT_PADDING * 2;
    }

    /** Guards the assumption that {@link #counts} produces a list the layout will not mutate. */
    @Test
    void computedRowsAreImmutable() {
        PanelLayout layout = GroupHudLayout.compute(WIDE_SCREEN, TALL_SCREEN, LINE_HEIGHT, CELL_WIDTH,
                new ArrayList<>(List.of(1, 2)));

        assertThrows(UnsupportedOperationException.class, () -> layout.rows().clear());
    }
}
