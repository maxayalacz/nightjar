package com.limelight.ui;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Persistent sparse {@code (row, col)} grid layout model for {@link PortalQuickMenu}.
 * Supports 4, 5, or 6 columns, keeps single-tile rows in their exact user-chosen column,
 * migrates seamlessly from legacy sequential {@code PREF_QM_ORDER}, trims only empty trailing
 * rows, and reflows out-of-bounds tiles cleanly when shrinking columns.
 */
final class QuickMenuGridState {
    static final String PREF_QM_COLS = "portal_quick_menu_cols_v1";
    static final String PREF_QM_SLOTS = "portal_quick_menu_slots_v1";
    static final String PREF_QM_ORDER = "portal_quick_menu_order_v1";
    static final String PREF_QM_HIDDEN = "portal_quick_menu_hidden_v1";

    static final int MIN_COLS = 4;
    static final int MAX_COLS = 6;
    static final int DEFAULT_COLS = 4;

    static final String[] DEFAULT_QM_TILES = {
            "disconnect", "quit", "mouse", "osc",
            "keyboard", "perf", "clip_up", "clip_fetch"
    };

    static final class Slot {
        final String id;
        int row;
        int col;

        Slot(@NonNull String id, int row, int col) {
            this.id = id;
            this.row = Math.max(0, row);
            this.col = Math.max(0, col);
        }

        Slot copy() {
            return new Slot(id, row, col);
        }
    }

    private int cols;
    private final List<Slot> slots = new ArrayList<>();
    private final Set<String> hidden = new HashSet<>();

    QuickMenuGridState() {
        this.cols = DEFAULT_COLS;
        reset();
    }

    static int clampCols(int value) {
        if (value <= MIN_COLS) return MIN_COLS;
        if (value >= MAX_COLS) return MAX_COLS;
        return value;
    }

    static boolean isBuiltInTile(@NonNull String id) {
        for (String def : DEFAULT_QM_TILES) {
            if (def.equals(id)) return true;
        }
        return false;
    }

    /** Computes responsive {@code {tileSizePx, tileGapPx}} fitting {@code cols} within 92% of screen width. */
    static int[] computeTileMetrics(
            int cols,
            int screenWidthPx,
            int baseTilePx,
            int baseGapPx,
            int minTilePx,
            int minGapPx,
            int cardPadPx) {
        int safeCols = clampCols(cols);
        int maxCardW = screenWidthPx > 0 ? Math.round(screenWidthPx * 0.92f) : Integer.MAX_VALUE;
        int tile = baseTilePx;
        int gap = baseGapPx;
        int needed = safeCols * tile + (safeCols - 1) * gap + 2 * cardPadPx;
        if (needed > maxCardW) {
            gap = minGapPx;
            int availForTiles = Math.max(0, maxCardW - 2 * cardPadPx - (safeCols - 1) * gap);
            int fitted = availForTiles / safeCols;
            int floorPx = Math.max(1, Math.min(minTilePx, fitted));
            tile = Math.min(baseTilePx, Math.max(floorPx, fitted));
        }
        return new int[]{tile, gap};
    }

    static QuickMenuGridState load(@NonNull SharedPreferences prefs) {
        QuickMenuGridState state = new QuickMenuGridState();
        state.slots.clear();
        state.hidden.clear();
        state.cols = clampCols(prefs.getInt(PREF_QM_COLS, DEFAULT_COLS));

        String hiddenRaw = prefs.getString(PREF_QM_HIDDEN, "");
        if (hiddenRaw != null && !hiddenRaw.trim().isEmpty()) {
            for (String token : hiddenRaw.split(",")) {
                String t = token.trim();
                if (!t.isEmpty()) state.hidden.add(t);
            }
        }

        String slotsRaw = prefs.getString(PREF_QM_SLOTS, null);
        if (slotsRaw != null && !slotsRaw.trim().isEmpty()) {
            Set<String> seenIds = new HashSet<>();
            Set<Long> occupied = new HashSet<>();
            for (String entry : slotsRaw.split(",")) {
                String trimmed = entry.trim();
                if (trimmed.isEmpty()) continue;
                int at = trimmed.lastIndexOf('@');
                if (at <= 0 || at >= trimmed.length() - 1) continue;
                String id = trimmed.substring(0, at).trim();
                if (id.isEmpty() || seenIds.contains(id) || state.hidden.contains(id)) continue;
                String coord = trimmed.substring(at + 1);
                int colon = coord.indexOf(':');
                if (colon <= 0 || colon >= coord.length() - 1) continue;
                try {
                    int r = Math.max(0, Integer.parseInt(coord.substring(0, colon)));
                    int c = Integer.parseInt(coord.substring(colon + 1));
                    if (c < 0 || c >= state.cols) {
                        int[] open = state.findFirstOpen(occupied);
                        r = open[0];
                        c = open[1];
                    } else if (occupied.contains(cellKey(r, c))) {
                        int[] open = state.findFirstOpen(occupied);
                        r = open[0];
                        c = open[1];
                    }
                    state.slots.add(new Slot(id, r, c));
                    seenIds.add(id);
                    occupied.add(cellKey(r, c));
                } catch (NumberFormatException ignored) {
                    // Skip malformed slot entry
                }
            }
            // Ensure any newly introduced built-in tile appears unless explicitly hidden.
            for (String def : DEFAULT_QM_TILES) {
                if (!seenIds.contains(def) && !state.hidden.contains(def)) {
                    int[] open = state.findFirstOpen(occupied);
                    state.slots.add(new Slot(def, open[0], open[1]));
                    seenIds.add(def);
                    occupied.add(cellKey(open[0], open[1]));
                }
            }
        } else {
            // Migrate cleanly from legacy PREF_QM_ORDER sequential list.
            List<String> order = new ArrayList<>();
            String rawOrder = prefs.getString(PREF_QM_ORDER, null);
            if (rawOrder != null && !rawOrder.trim().isEmpty()) {
                for (String token : rawOrder.split(",")) {
                    String t = token.trim();
                    if (!t.isEmpty() && !order.contains(t)) order.add(t);
                }
            }
            for (String def : DEFAULT_QM_TILES) {
                if (!order.contains(def)) order.add(def);
            }
            int idx = 0;
            for (String id : order) {
                if (state.hidden.contains(id)) continue;
                state.slots.add(new Slot(id, idx / state.cols, idx % state.cols));
                idx++;
            }
        }
        state.sortSlots();
        return state;
    }

    void save(@NonNull SharedPreferences prefs) {
        sortSlots();
        StringBuilder slotsSb = new StringBuilder();
        StringBuilder orderSb = new StringBuilder();
        for (int i = 0; i < slots.size(); i++) {
            Slot s = slots.get(i);
            if (i > 0) {
                slotsSb.append(',');
                orderSb.append(',');
            }
            slotsSb.append(s.id).append('@').append(s.row).append(':').append(s.col);
            orderSb.append(s.id);
        }
        StringBuilder hiddenSb = new StringBuilder();
        boolean first = true;
        List<String> sortedHidden = new ArrayList<>(hidden);
        Collections.sort(sortedHidden);
        for (String h : sortedHidden) {
            if (!first) hiddenSb.append(',');
            first = false;
            hiddenSb.append(h);
        }
        prefs.edit()
                .putInt(PREF_QM_COLS, cols)
                .putString(PREF_QM_SLOTS, slotsSb.toString())
                .putString(PREF_QM_ORDER, orderSb.toString())
                .putString(PREF_QM_HIDDEN, hiddenSb.toString())
                .apply();
    }

    int cols() {
        return cols;
    }

    int activeRowCount() {
        int maxRow = -1;
        for (Slot s : slots) {
            if (s.row > maxRow) maxRow = s.row;
        }
        return Math.max(1, maxRow + 1);
    }

    List<Slot> sortedSlots() {
        sortSlots();
        List<Slot> copy = new ArrayList<>(slots.size());
        for (Slot s : slots) copy.add(s.copy());
        return copy;
    }

    Set<String> hiddenIds() {
        return new HashSet<>(hidden);
    }

    boolean isHidden(@NonNull String id) {
        return hidden.contains(id);
    }

    boolean contains(@NonNull String id) {
        return findSlot(id) != null;
    }

    @Nullable
    Slot slotFor(@NonNull String id) {
        Slot s = findSlot(id);
        return s == null ? null : s.copy();
    }

    @Nullable
    String idAt(int row, int col) {
        for (Slot s : slots) {
            if (s.row == row && s.col == col) return s.id;
        }
        return null;
    }

    /** Changes column count (4/5/6), keeping in-bounds tiles fixed and reflowing out-of-bounds tiles. */
    void setColumns(int newCols) {
        int clamped = clampCols(newCols);
        if (clamped == cols) return;
        cols = clamped;
        Set<Long> occupied = new HashSet<>();
        List<Slot> overflow = new ArrayList<>();
        for (Slot s : slots) {
            if (s.col < cols && !occupied.contains(cellKey(s.row, s.col))) {
                occupied.add(cellKey(s.row, s.col));
            } else {
                overflow.add(s);
            }
        }
        for (Slot s : overflow) {
            int[] open = findFirstOpen(occupied);
            s.row = open[0];
            s.col = open[1];
            occupied.add(cellKey(s.row, s.col));
        }
        sortSlots();
    }

    /** Moves dragged tile to empty cell or swaps with occupant. Trailing empty rows collapse automatically. */
    void moveOrSwap(@NonNull String draggedId, int targetRow, int targetCol) {
        Slot dragged = findSlot(draggedId);
        if (dragged == null) return;
        int r = Math.max(0, targetRow);
        int c = Math.max(0, Math.min(cols - 1, targetCol));
        if (dragged.row == r && dragged.col == c) return;

        Slot occupant = null;
        for (Slot s : slots) {
            if (s != dragged && s.row == r && s.col == c) {
                occupant = s;
                break;
            }
        }
        if (occupant != null) {
            occupant.row = dragged.row;
            occupant.col = dragged.col;
        }
        dragged.row = r;
        dragged.col = c;
        sortSlots();
    }

    /** Swaps the grid positions of two visible tiles by reading-order index. */
    void swapVisibleOrder(int indexA, int indexB) {
        sortSlots();
        if (indexA < 0 || indexB < 0 || indexA >= slots.size() || indexB >= slots.size() || indexA == indexB) return;
        Slot a = slots.get(indexA);
        Slot b = slots.get(indexB);
        int tmpR = a.row, tmpC = a.col;
        a.row = b.row;
        a.col = b.col;
        b.row = tmpR;
        b.col = tmpC;
        sortSlots();
    }

    /** Adds a tile into the first open {@code (row, col)} cell (if not already present). */
    void addTile(@NonNull String id) {
        if (findSlot(id) != null) return;
        hidden.remove(id);
        Set<Long> occupied = occupiedKeys();
        int[] open = findFirstOpen(occupied);
        slots.add(new Slot(id, open[0], open[1]));
        sortSlots();
    }

    /** Removes a shortcut or hides a built-in tile cleanly. */
    void removeOrHide(@NonNull String id) {
        slots.removeIf(s -> s.id.equals(id));
        if (isBuiltInTile(id)) {
            hidden.add(id);
        }
        sortSlots();
    }

    void showBuiltIn(@NonNull String id) {
        if (!isBuiltInTile(id)) return;
        hidden.remove(id);
        addTile(id);
    }

    void reset() {
        cols = DEFAULT_COLS;
        slots.clear();
        hidden.clear();
        for (int i = 0; i < DEFAULT_QM_TILES.length; i++) {
            slots.add(new Slot(DEFAULT_QM_TILES[i], i / cols, i % cols));
        }
    }

    List<String> allEditorItems() {
        sortSlots();
        List<String> items = new ArrayList<>();
        for (Slot s : slots) items.add(s.id);
        List<String> hiddenBuiltIns = new ArrayList<>();
        for (String def : DEFAULT_QM_TILES) {
            if (hidden.contains(def) && !items.contains(def)) hiddenBuiltIns.add(def);
        }
        items.addAll(hiddenBuiltIns);
        return items;
    }

    /** Utility mapping of a tile id's zero-based reading-order slot index; returns -1 if hidden. */
    int visibleIndexOf(@NonNull String id) {
        sortSlots();
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    Map<String, Slot> slotMap() {
        Map<String, Slot> map = new HashMap<>();
        for (Slot s : slots) map.put(s.id, s.copy());
        return map;
    }

    private Slot findSlot(String id) {
        for (Slot s : slots) {
            if (s.id.equals(id)) return s;
        }
        return null;
    }

    private Set<Long> occupiedKeys() {
        Set<Long> set = new HashSet<>();
        for (Slot s : slots) set.add(cellKey(s.row, s.col));
        return set;
    }

    private int[] findFirstOpen(Set<Long> occupied) {
        int r = 0;
        while (true) {
            for (int c = 0; c < cols; c++) {
                if (!occupied.contains(cellKey(r, c))) {
                    return new int[]{r, c};
                }
            }
            r++;
        }
    }

    private void sortSlots() {
        slots.sort(Comparator.comparingInt((Slot s) -> s.row).thenComparingInt(s -> s.col));
    }

    private static long cellKey(int row, int col) {
        return (((long) row) << 32) | (col & 0xFFFFFFFFL);
    }

    static List<String> defaultTileList() {
        return Arrays.asList(DEFAULT_QM_TILES);
    }
}
