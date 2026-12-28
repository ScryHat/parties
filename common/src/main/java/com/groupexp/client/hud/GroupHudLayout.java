package com.groupexp.client.hud;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The complete geometry of the group HUD panel, computed as pure integer arithmetic with no
 * Minecraft, rendering, or client state involved, so every rule below is directly unit-testable and
 * {@link GroupHudRenderer} is left with nothing but "draw what the layout says".
 * <p>
 * The panel is a left-aligned column: a header (the group name), then one row per visible member.
 * A member row is a face icon beside a name with a heart row underneath, and -- when the client
 * preference {@code showGroupEffects} is on -- that member's active status effects wrapped into as
 * many additional rows as they need underneath the hearts. Rows therefore have <em>dynamic</em>
 * heights: a member with no effects is exactly as tall as it was before effects existed, which is
 * what makes the disabled-effects layout byte-for-byte identical to the original HUD.
 * <p>
 * Everything is bounded by the screen: effects wrap within the panel's content width, a member's
 * effect rows are capped so a single heavily-buffed member can never push everyone else off the
 * panel, the number of member rows is capped by both the free vertical space and
 * {@link #MAX_VISIBLE_ROWS_HARD_CAP}, hidden members are reported as an overflow count, and
 * {@link PanelLayout#scissorBottom()} clips the panel to the screen. On a screen (or GUI scale) too
 * small to fit even one legible entry the layout reports {@link PanelLayout#visible()} {@code false}
 * and nothing is drawn at all.
 */
public final class GroupHudLayout {

    /** Gap between the screen edge and the panel. */
    public static final int MARGIN = 4;
    /** Gap between the panel edge and its content. */
    public static final int CONTENT_PADDING = 3;
    /** Edge length of a member's square face icon. */
    public static final int FACE_ICON_SIZE = 16;
    /** Gap between the face icon and the name/health/effect column. */
    public static final int ICON_TEXT_GAP = 4;
    /** Vertical gap between two member rows. */
    public static final int ROW_SPACING = 3;
    /** Vertical gap between the header and the first member row. */
    public static final int HEADER_GAP = 3;
    /** Edge length of one heart icon. */
    public static final int HEART_SIZE = 9;
    /** Vertical gap between the name line and the heart line. */
    public static final int NAME_HEALTH_GAP = 1;
    /** Widest a member's name column is ever allowed to be. */
    public static final int DEFAULT_MAX_NAME_WIDTH = 90;
    /** Narrowest name column still considered legible; below this the whole panel is hidden. */
    public static final int MIN_NAME_WIDTH = 20;
    /** Sanity bound on rendered rows so a pathologically large group can never blow past the panel. */
    public static final int MAX_VISIBLE_ROWS_HARD_CAP = 32;

    /** Edge length of one status effect icon. */
    public static final int EFFECT_ICON_SIZE = 12;
    /** Gap between an effect icon and its remaining-duration text. */
    public static final int EFFECT_ICON_TEXT_GAP = 1;
    /** Horizontal gap between two effect cells on the same row. */
    public static final int EFFECT_CELL_GAP = 3;
    /** Vertical gap between the heart line and the first effect row. */
    public static final int EFFECT_ROWS_GAP = 1;
    /**
     * Sanity bound on effect rows for a single member. Combined with the free-height bound in
     * {@link #maxEffectRows(int, int, int, int)} this guarantees one member can never consume the
     * whole panel, no matter how many effects the server reports for them.
     */
    public static final int MAX_EFFECT_ROWS_PER_MEMBER = 6;

    private GroupHudLayout() {
    }

    /**
     * Computes the whole panel.
     *
     * @param guiWidth        the scaled GUI width
     * @param guiHeight       the scaled GUI height
     * @param lineHeight      the font's line height
     * @param effectCellWidth width of one icon + duration cell (see
     *                        {@link #effectCellWidth(int, int, int)}); ignored when no member has
     *                        renderable effects
     * @param effectCounts    per visible member, in peer order, how many of their effects are
     *                        actually renderable (already gated by the client preference, the
     *                        member's online state, expiry, and registry resolution); must be the
     *                        same size as the member list and never negative
     * @return the geometry to draw, or a {@link PanelLayout#hidden() hidden} layout when the screen
     * cannot fit a legible panel or there are no members to show
     */
    public static PanelLayout compute(int guiWidth, int guiHeight, int lineHeight, int effectCellWidth,
            List<Integer> effectCounts) {
        Objects.requireNonNull(effectCounts, "effectCounts");
        if (lineHeight <= 0) {
            throw new IllegalArgumentException("lineHeight must be positive, but was " + lineHeight);
        }
        if (effectCellWidth < 0) {
            throw new IllegalArgumentException("effectCellWidth must not be negative, but was " + effectCellWidth);
        }
        if (effectCounts.isEmpty()) {
            return PanelLayout.hidden();
        }

        int maxNameWidth = maxNameWidth(guiWidth);
        if (maxNameWidth < MIN_NAME_WIDTH) {
            // Screen/GUI scale combination too small to safely fit even one entry; skip entirely
            // rather than drawing something illegible or clipped beyond recognition.
            return PanelLayout.hidden();
        }

        int contentWidth = FACE_ICON_SIZE + ICON_TEXT_GAP + maxNameWidth;
        int baseContentHeight = baseContentHeight(lineHeight);
        int baseRowHeight = baseContentHeight + ROW_SPACING;
        int headerHeight = lineHeight + HEADER_GAP;
        int effectRowHeight = effectRowHeight(lineHeight);
        int availableHeight = guiHeight - MARGIN * 2 - CONTENT_PADDING * 2 - headerHeight;

        // Effects live in the name column (directly beneath the hearts), so they wrap within the
        // part of the panel's content width that column occupies.
        int effectAreaWidth = maxNameWidth;
        int effectsPerRow = effectsPerRow(effectAreaWidth, effectCellWidth, EFFECT_CELL_GAP);
        int maxEffectRows = maxEffectRows(availableHeight, baseRowHeight, effectRowHeight, EFFECT_ROWS_GAP);

        List<MemberRow> rows = fittedRows(effectCounts, effectsPerRow, maxEffectRows, baseContentHeight,
                effectRowHeight, availableHeight);
        int usedHeight = 0;
        for (MemberRow row : rows) {
            usedHeight += row.height();
        }

        int overflowCount = effectCounts.size() - rows.size();
        int rowsHeight = usedHeight + (overflowCount > 0 ? baseRowHeight : 0);

        int panelWidth = contentWidth + CONTENT_PADDING * 2;
        int panelHeight = headerHeight + rowsHeight + CONTENT_PADDING * 2;
        int contentX = MARGIN + CONTENT_PADDING;
        int contentY = MARGIN + CONTENT_PADDING;
        int rowsStartY = contentY + headerHeight;

        List<MemberRow> positioned = new ArrayList<>(rows.size());
        int y = rowsStartY;
        for (MemberRow row : rows) {
            positioned.add(row.at(y));
            y += row.height();
        }

        return new PanelLayout(true, MARGIN, MARGIN, panelWidth, panelHeight, contentX, contentY, contentWidth,
                headerHeight, maxNameWidth, FACE_ICON_SIZE + ICON_TEXT_GAP, effectsPerRow, effectCellWidth,
                effectRowHeight, effectAreaWidth, Collections.unmodifiableList(positioned), overflowCount, y,
                clipBottom(MARGIN, panelHeight, guiHeight));
    }

    /**
     * @return how wide a member's name/health/effect column may be on this screen; a value below
     * {@link #MIN_NAME_WIDTH} means the panel cannot be drawn legibly at all
     */
    public static int maxNameWidth(int guiWidth) {
        return Math.min(DEFAULT_MAX_NAME_WIDTH,
                guiWidth - MARGIN * 2 - CONTENT_PADDING * 2 - FACE_ICON_SIZE - ICON_TEXT_GAP);
    }

    /** @return the height of a member row's face/name/health block, before any effect rows */
    public static int baseContentHeight(int lineHeight) {
        return Math.max(FACE_ICON_SIZE, lineHeight + NAME_HEALTH_GAP + HEART_SIZE);
    }

    /** @return the height of one wrapped row of effect cells */
    public static int effectRowHeight(int lineHeight) {
        return Math.max(EFFECT_ICON_SIZE, lineHeight);
    }

    /**
     * @param iconSize          edge length of the effect icon
     * @param gap               gap between the icon and its duration text
     * @param durationTextWidth width of the widest remaining-duration text to be shown
     * @return the width of one effect cell, so every cell in the grid is the same width and the
     * columns line up across rows and members
     */
    public static int effectCellWidth(int iconSize, int gap, int durationTextWidth) {
        if (iconSize < 0 || gap < 0 || durationTextWidth < 0) {
            throw new IllegalArgumentException("effect cell measurements must not be negative");
        }
        return iconSize + gap + durationTextWidth;
    }

    /**
     * @return how many effect cells fit side by side in {@code availableWidth}; always at least one,
     * so a cell too wide for the column is drawn (and clipped by the panel) rather than dropped
     */
    public static int effectsPerRow(int availableWidth, int cellWidth, int cellGap) {
        if (cellGap < 0) {
            throw new IllegalArgumentException("cellGap must not be negative, but was " + cellGap);
        }
        int stride = cellWidth + cellGap;
        if (stride <= 0 || availableWidth <= 0) {
            return 1;
        }
        return Math.max(1, (availableWidth + cellGap) / stride);
    }

    /**
     * @return how many wrapped rows {@code effectCount} effects need, never more than
     * {@code maxEffectRows}
     */
    public static int effectRowCount(int effectCount, int effectsPerRow, int maxEffectRows) {
        if (effectCount < 0) {
            throw new IllegalArgumentException("effectCount must not be negative, but was " + effectCount);
        }
        if (effectsPerRow <= 0) {
            throw new IllegalArgumentException("effectsPerRow must be positive, but was " + effectsPerRow);
        }
        if (effectCount == 0 || maxEffectRows <= 0) {
            return 0;
        }
        int needed = (effectCount + effectsPerRow - 1) / effectsPerRow;
        return Math.min(needed, maxEffectRows);
    }

    /**
     * The vertical budget for one member's effects: enough rows that the member still fits in the
     * free space beneath the header, never more than {@link #MAX_EFFECT_ROWS_PER_MEMBER}.
     */
    public static int maxEffectRows(int availableHeight, int baseRowHeight, int effectRowHeight, int effectsGap) {
        if (effectRowHeight <= 0) {
            throw new IllegalArgumentException("effectRowHeight must be positive, but was " + effectRowHeight);
        }
        int free = availableHeight - baseRowHeight - effectsGap;
        if (free <= 0) {
            return 0;
        }
        return Math.min(MAX_EFFECT_ROWS_PER_MEMBER, free / effectRowHeight);
    }

    /**
     * @return the total height of one member row, including its trailing {@link #ROW_SPACING} and
     * any wrapped effect rows
     */
    public static int memberRowHeight(int baseContentHeight, int effectRows, int effectRowHeight) {
        if (effectRows < 0) {
            throw new IllegalArgumentException("effectRows must not be negative, but was " + effectRows);
        }
        int effectsHeight = effectRows == 0 ? 0 : EFFECT_ROWS_GAP + effectRows * effectRowHeight;
        return baseContentHeight + effectsHeight + ROW_SPACING;
    }

    /**
     * @return the bottom edge the panel must be clipped to, i.e. the panel's own bottom unless it
     * runs past the bottom of the screen
     */
    public static int clipBottom(int panelY, int panelHeight, int guiHeight) {
        return Math.min(panelY + panelHeight, guiHeight);
    }

    /**
     * Greedily fits member rows into the free height, then -- if anyone had to be left out -- gives
     * back rows until the "+N more" line fits too. For uniform (effect-free) rows this reduces
     * exactly to "as many rows as fit, minus one for the overflow line", which is how the HUD
     * behaved before effects existed.
     */
    private static List<MemberRow> fittedRows(List<Integer> effectCounts, int effectsPerRow, int maxEffectRows,
            int baseContentHeight, int effectRowHeight, int availableHeight) {
        int baseRowHeight = baseContentHeight + ROW_SPACING;
        List<MemberRow> all = new ArrayList<>(effectCounts.size());
        for (int i = 0; i < effectCounts.size(); i++) {
            int count = Objects.requireNonNull(effectCounts.get(i), "effectCounts must not contain null");
            if (count < 0) {
                throw new IllegalArgumentException("effect counts must not be negative, but was " + count);
            }
            int rows = effectRowCount(count, effectsPerRow, maxEffectRows);
            int capacity = rows * effectsPerRow;
            int shown = count;
            int hidden = 0;
            if (count > capacity) {
                // Reserve the final slot for a "+N" marker so a truncated effect list is obvious
                // rather than silently short.
                shown = Math.max(0, capacity - 1);
                hidden = count - shown;
            }
            all.add(new MemberRow(i, 0, baseContentHeight,
                    memberRowHeight(baseContentHeight, rows, effectRowHeight), rows, shown, hidden));
        }

        int used = 0;
        int visible = 0;
        while (visible < all.size() && visible < MAX_VISIBLE_ROWS_HARD_CAP) {
            int height = all.get(visible).height();
            if (used + height > availableHeight) {
                break;
            }
            used += height;
            visible++;
        }
        if (visible == 0) {
            // Always show at least one member, even on a screen too short for a full row; the panel
            // scissor keeps whatever does not fit off the rest of the HUD.
            visible = 1;
            used = all.get(0).height();
        }
        if (visible < all.size()) {
            while (visible > 1 && used + baseRowHeight > availableHeight) {
                used -= all.get(--visible).height();
            }
        }
        return all.subList(0, visible);
    }

    /**
     * One member row's geometry.
     *
     * @param index              index of the member in the visible-member list
     * @param y                  top edge of the row
     * @param contentHeight      height of the face/name/health block, excluding effect rows
     * @param height             total height of the row, including effect rows and row spacing
     * @param effectRows         number of wrapped effect rows drawn for this member
     * @param visibleEffectCount how many of the member's effects are drawn
     * @param hiddenEffectCount  how many were dropped because they did not fit; {@code 0} normally
     */
    public record MemberRow(int index, int y, int contentHeight, int height, int effectRows, int visibleEffectCount,
            int hiddenEffectCount) {

        MemberRow at(int newY) {
            return new MemberRow(index, newY, contentHeight, height, effectRows, visibleEffectCount,
                    hiddenEffectCount);
        }

        /** @return the top edge of this row's first effect row */
        public int effectsY() {
            return y + contentHeight + EFFECT_ROWS_GAP;
        }
    }

    /**
     * The panel's geometry.
     *
     * @param visible         {@code false} when nothing should be drawn at all
     * @param panelX          left edge of the panel background
     * @param panelY          top edge of the panel background
     * @param panelWidth      width of the panel background
     * @param panelHeight     height of the panel background
     * @param contentX        left edge of the panel's content
     * @param contentY        top edge of the panel's content (the header line)
     * @param contentWidth    width of the panel's content
     * @param headerHeight    height of the header line plus its gap
     * @param maxNameWidth    width available to a member's name/health/effect column
     * @param nameOffsetX     horizontal offset of that column from the row's left edge
     * @param effectsPerRow   how many effect cells fit on one wrapped row
     * @param effectCellWidth width of one effect cell
     * @param effectRowHeight height of one wrapped effect row
     * @param effectAreaWidth width effects wrap within
     * @param rows            the member rows to draw, in peer order
     * @param overflowCount   how many members did not fit; {@code 0} when all of them did
     * @param overflowRowY    top edge of the "+N more" line, valid when {@code overflowCount > 0}
     * @param scissorBottom   bottom edge to clip drawing to
     */
    public record PanelLayout(boolean visible, int panelX, int panelY, int panelWidth, int panelHeight, int contentX,
            int contentY, int contentWidth, int headerHeight, int maxNameWidth, int nameOffsetX, int effectsPerRow,
            int effectCellWidth, int effectRowHeight, int effectAreaWidth, List<MemberRow> rows, int overflowCount,
            int overflowRowY, int scissorBottom) {

        private static final PanelLayout HIDDEN =
                new PanelLayout(false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, List.of(), 0, 0, 0);

        public PanelLayout {
            Objects.requireNonNull(rows, "rows");
            rows = Collections.unmodifiableList(new ArrayList<>(rows));
        }

        /** @return the layout for "draw nothing" */
        public static PanelLayout hidden() {
            return HIDDEN;
        }

        public int visibleCount() {
            return rows.size();
        }

        public int panelRight() {
            return panelX + panelWidth;
        }

        public int panelBottom() {
            return panelY + panelHeight;
        }

        /** @return {@code true} if the panel runs past the bottom of the screen and is clipped */
        public boolean clipped() {
            return scissorBottom < panelBottom();
        }
    }
}
