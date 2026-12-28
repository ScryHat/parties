package com.groupexp.client.hud;

import com.groupexp.client.hud.GroupHudLayout.MemberRow;
import com.groupexp.client.hud.GroupHudLayout.PanelLayout;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exhaustive geometry invariants for the effect-aware group HUD, swept across screen sizes, GUI
 * scales (via line height), effect cell widths, and per-member effect counts.
 * <p>
 * Where {@code GroupHudLayoutTest} pins down individual worked examples, this asserts the
 * properties that must hold for <em>every</em> combination, because those are what "effects never
 * overlap another member and never escape the panel" actually means:
 * <ul>
 *     <li>member rows are contiguous and never overlap, no matter how many effect rows each one
 *     grew by;</li>
 *     <li>every effect cell a member draws -- including the {@code +N} truncation marker -- sits
 *     inside its own member's row, above the next member's row;</li>
 *     <li>every effect cell sits inside the panel horizontally whenever the cell fits the column at
 *     all, and the panel's own scissor clips the one case where it cannot;</li>
 *     <li>rows plus the overflow line never exceed the panel, and the panel never draws past the
 *     bottom of the screen;</li>
 *     <li>with effects disabled (every count zero) the geometry is byte-for-byte the roster-only
 *     layout, at every screen size.</li>
 * </ul>
 * The cell placement mirrored here is exactly what {@code GroupHudRenderer#renderEffects} does:
 * cell {@code i} at {@code (i % effectsPerRow, i / effectsPerRow)} with the marker in the next slot.
 */
class GroupHudEffectLayoutInvariantsTest {

    private static final int[] GUI_WIDTHS = {80, 120, 200, 320, 427, 640, 1920};
    private static final int[] GUI_HEIGHTS = {40, 70, 120, 240, 360, 480, 1080};
    private static final int[] LINE_HEIGHTS = {6, 9, 12};
    private static final int[] CELL_WIDTHS = {0, 8, 18, 25, 40, 400};

    /** The rectangle {@code GroupHudRenderer} would draw for effect cell {@code index}. */
    private record Cell(int x, int y, int width, int height) {
    }

    private static List<Cell> drawnCells(PanelLayout layout, MemberRow row) {
        if (row.effectRows() == 0) {
            // Mirrors GroupHudRenderer#renderEffects, which draws nothing at all -- not even a
            // truncation marker -- when the row has no vertical budget for a single effect row.
            return List.of();
        }
        int nameX = layout.contentX() + layout.nameOffsetX();
        int stride = layout.effectCellWidth() + GroupHudLayout.EFFECT_CELL_GAP;
        List<Cell> cells = new ArrayList<>();
        int drawn = row.visibleEffectCount();
        for (int i = 0; i < drawn; i++) {
            cells.add(new Cell(nameX + (i % layout.effectsPerRow()) * stride,
                    row.effectsY() + (i / layout.effectsPerRow()) * layout.effectRowHeight(),
                    layout.effectCellWidth(), layout.effectRowHeight()));
        }
        if (row.hiddenEffectCount() > 0) {
            cells.add(new Cell(nameX + (drawn % layout.effectsPerRow()) * stride,
                    row.effectsY() + (drawn / layout.effectsPerRow()) * layout.effectRowHeight(),
                    layout.effectCellWidth(), layout.effectRowHeight()));
        }
        return cells;
    }

    private static List<Integer> counts(int... values) {
        List<Integer> list = new ArrayList<>(values.length);
        for (int value : values) {
            list.add(value);
        }
        return list;
    }

    private static void assertPanelInvariants(PanelLayout layout, int guiWidth, int guiHeight, int lineHeight,
            int cellWidth, List<Integer> effectCounts) {
        String where = "guiWidth=" + guiWidth + " guiHeight=" + guiHeight + " lineHeight=" + lineHeight
                + " cellWidth=" + cellWidth + " counts=" + effectCounts;
        if (!layout.visible()) {
            return;
        }

        assertTrue(layout.scissorBottom() <= guiHeight, "panel is clipped to the screen: " + where);
        assertTrue(layout.visibleCount() >= 1 && layout.visibleCount() <= effectCounts.size(), where);
        assertTrue(layout.visibleCount() <= GroupHudLayout.MAX_VISIBLE_ROWS_HARD_CAP, where);
        assertEquals(effectCounts.size() - layout.visibleCount(), layout.overflowCount(), where);

        int expectedY = layout.contentY() + layout.headerHeight();
        int contentBottom = layout.panelBottom() - GroupHudLayout.CONTENT_PADDING;
        for (int i = 0; i < layout.rows().size(); i++) {
            MemberRow row = layout.rows().get(i);
            assertEquals(i, row.index(), "peer order preserved: " + where);
            assertEquals(expectedY, row.y(), "rows are contiguous with no gap or overlap: " + where);

            int effectsBottom = row.effectsY() + row.effectRows() * layout.effectRowHeight();
            int rowBottomExcludingSpacing = row.y() + row.height() - GroupHudLayout.ROW_SPACING;
            if (row.effectRows() > 0) {
                // effectsY() only describes something that is drawn when there is at least one
                // effect row; the renderer skips effect drawing entirely otherwise.
                assertTrue(effectsBottom <= rowBottomExcludingSpacing,
                        "a member's effect rows must end before the row spacing that separates them from "
                                + "the next member: " + where);
                assertTrue(row.effectsY() >= row.y() + row.contentHeight(),
                        "effects are drawn beneath the face/name/health block: " + where);
            } else {
                assertEquals(row.y() + row.contentHeight() + GroupHudLayout.ROW_SPACING, row.y() + row.height(),
                        "a member with no drawable effects is exactly a roster-only row: " + where);
            }

            for (Cell cell : drawnCells(layout, row)) {
                assertTrue(cell.y() >= row.effectsY(), "cell above its own effect area: " + where);
                assertTrue(cell.y() + cell.height() <= rowBottomExcludingSpacing,
                        "cell overlaps the next member row: " + where);
                assertTrue(cell.x() >= layout.contentX(), "cell starts left of the panel content: " + where);
                if (layout.effectCellWidth() <= layout.effectAreaWidth()) {
                    assertTrue(cell.x() + cell.width() <= layout.contentX() + layout.contentWidth(),
                            "cell escapes the panel content width: " + where);
                }
            }

            expectedY += row.height();
        }

        if (layout.overflowCount() > 0) {
            assertEquals(expectedY, layout.overflowRowY(), where);
            assertTrue(layout.overflowRowY() + lineHeight <= contentBottom,
                    "the +N more line must fit inside the panel: " + where);
        } else {
            assertTrue(expectedY <= contentBottom, "rows must fit inside the panel: " + where);
        }
    }

    @Test
    void everyScreenAndEffectCombinationKeepsRowsContiguousAndCellsInsideTheirOwnRow() {
        for (int guiWidth : GUI_WIDTHS) {
            for (int guiHeight : GUI_HEIGHTS) {
                for (int lineHeight : LINE_HEIGHTS) {
                    for (int cellWidth : CELL_WIDTHS) {
                        for (List<Integer> effectCounts : List.of(
                                counts(0),
                                counts(1),
                                counts(0, 0, 0),
                                counts(3, 0, 7),
                                counts(12, 1, 0, 64),
                                counts(64, 64, 64),
                                counts(2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
                                        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2))) {
                            PanelLayout layout = GroupHudLayout.compute(guiWidth, guiHeight, lineHeight,
                                    cellWidth, effectCounts);
                            assertPanelInvariants(layout, guiWidth, guiHeight, lineHeight, cellWidth,
                                    effectCounts);
                        }
                    }
                }
            }
        }
    }

    @Test
    void disabledEffectsProduceExactlyTheRosterOnlyLayoutAtEveryScreenSize() {
        for (int guiWidth : GUI_WIDTHS) {
            for (int guiHeight : GUI_HEIGHTS) {
                for (int lineHeight : LINE_HEIGHTS) {
                    for (int memberCount : new int[] {1, 2, 5, 12, 40}) {
                        List<Integer> disabled = new ArrayList<>(memberCount);
                        for (int i = 0; i < memberCount; i++) {
                            disabled.add(0);
                        }
                        // The preference being off is indistinguishable from "nobody has drawable
                        // effects", so the widest cell measured on screen is zero too.
                        PanelLayout layout = GroupHudLayout.compute(guiWidth, guiHeight, lineHeight, 0, disabled);
                        if (!layout.visible()) {
                            continue;
                        }

                        int baseRowHeight = GroupHudLayout.baseContentHeight(lineHeight)
                                + GroupHudLayout.ROW_SPACING;
                        for (MemberRow row : layout.rows()) {
                            assertEquals(0, row.effectRows(), "no effect rows when effects are off");
                            assertEquals(0, row.visibleEffectCount());
                            assertEquals(0, row.hiddenEffectCount());
                            assertEquals(baseRowHeight, row.height(),
                                    "every row is exactly the pre-effects height");
                        }
                        assertEquals(layout.contentY() + layout.headerHeight()
                                        + layout.visibleCount() * baseRowHeight
                                        + (layout.overflowCount() > 0 ? baseRowHeight : 0)
                                        + GroupHudLayout.CONTENT_PADDING,
                                layout.panelBottom(), "the panel is exactly as tall as the roster needs");
                    }
                }
            }
        }
    }

    @Test
    void oneHeavilyBuffedMemberCanNeverConsumeThePanelOnItsOwn() {
        PanelLayout layout = GroupHudLayout.compute(427, 240, 9, 25, counts(64, 1, 1, 1));

        MemberRow buffed = layout.rows().getFirst();
        assertTrue(buffed.effectRows() <= GroupHudLayout.MAX_EFFECT_ROWS_PER_MEMBER);
        assertTrue(layout.visibleCount() > 1, "other members still get a row");
        assertEquals(64, buffed.visibleEffectCount() + buffed.hiddenEffectCount(),
                "an effect is either drawn or explicitly counted as hidden, never silently dropped");
        assertFalse(layout.rows().stream().anyMatch(row -> row.height() > 240),
                "no single row can be taller than the screen");
    }

    @Test
    void aClippedPanelIsAlwaysReportedAsClippedAndNeverDrawsPastTheScreen() {
        PanelLayout layout = GroupHudLayout.compute(427, 48, 9, 25, counts(20, 20, 20));

        assertTrue(layout.visible());
        assertTrue(layout.scissorBottom() <= 48);
        if (layout.panelBottom() > 48) {
            assertTrue(layout.clipped(), "a panel taller than the screen must report itself as clipped");
            assertEquals(48, layout.scissorBottom());
        }
    }
}
