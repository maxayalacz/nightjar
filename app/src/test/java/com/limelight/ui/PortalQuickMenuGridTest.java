package com.limelight.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PortalQuickMenuGridTest {
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        prefs = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication());
        prefs.edit().clear().commit();
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
    }

    @Test
    public void migratesLegacyOrderIntoDefaultFourColumnGrid() {
        prefs.edit()
                .putString(QuickMenuGridState.PREF_QM_ORDER, "quit,disconnect,sc_usr:test1,mouse")
                .putString(QuickMenuGridState.PREF_QM_HIDDEN, "clip_fetch")
                .commit();

        QuickMenuGridState state = QuickMenuGridState.load(prefs);
        assertEquals(4, state.cols());
        assertEquals("quit", state.idAt(0, 0));
        assertEquals("disconnect", state.idAt(0, 1));
        assertEquals("sc_usr:test1", state.idAt(0, 2));
        assertEquals("mouse", state.idAt(0, 3));
        assertTrue(state.isHidden("clip_fetch"));
        assertFalse(state.contains("clip_fetch"));
        assertTrue(state.contains("osc"));
    }

    @Test
    public void sparsePlacementPreservesSingleButtonColumnAndTrimsTrailingRows() {
        QuickMenuGridState state = QuickMenuGridState.load(prefs);
        // Move "disconnect" from (0,0) to a sparse new bottom row at column 3.
        state.moveOrSwap("disconnect", 2, 3);
        state.save(prefs);

        QuickMenuGridState reloaded = QuickMenuGridState.load(prefs);
        assertEquals(3, reloaded.activeRowCount());
        assertNull(reloaded.idAt(0, 0));
        assertNull(reloaded.idAt(2, 0));
        assertNull(reloaded.idAt(2, 1));
        assertNull(reloaded.idAt(2, 2));
        assertEquals("disconnect", reloaded.idAt(2, 3));

        // Moving it back to (0,0) collapses the empty trailing row.
        reloaded.moveOrSwap("disconnect", 0, 0);
        assertEquals(2, reloaded.activeRowCount());
        assertEquals("disconnect", reloaded.idAt(0, 0));
    }

    @Test
    public void moveOntoOccupiedCellSwapsPositions() {
        QuickMenuGridState state = QuickMenuGridState.load(prefs);
        assertEquals("disconnect", state.idAt(0, 0));
        assertEquals("perf", state.idAt(1, 1));

        state.moveOrSwap("disconnect", 1, 1);
        assertEquals("perf", state.idAt(0, 0));
        assertEquals("disconnect", state.idAt(1, 1));
    }

    @Test
    public void shrinkingColumnsReflowsOverflowTilesWithoutLosingAny() {
        QuickMenuGridState state = QuickMenuGridState.load(prefs);
        state.setColumns(6);
        state.moveOrSwap("clip_up", 0, 4);
        state.moveOrSwap("clip_fetch", 0, 5);
        int countBefore = state.sortedSlots().size();

        state.setColumns(4);
        assertEquals(4, state.cols());
        assertEquals(countBefore, state.sortedSlots().size());
        for (QuickMenuGridState.Slot slot : state.sortedSlots()) {
            assertTrue("column must stay in bounds: " + slot.col, slot.col >= 0 && slot.col < 4);
        }
        assertNotNull(state.slotFor("clip_up"));
        assertNotNull(state.slotFor("clip_fetch"));
    }

    @Test
    public void addHideShowRemoveAndResetWorkCleanly() {
        QuickMenuGridState state = QuickMenuGridState.load(prefs);
        state.removeOrHide("osc");
        assertTrue(state.isHidden("osc"));
        assertFalse(state.contains("osc"));

        state.addTile("sc_usr:custom");
        assertEquals(0, state.slotFor("sc_usr:custom").row);
        assertEquals(3, state.slotFor("sc_usr:custom").col);

        state.showBuiltIn("osc");
        assertFalse(state.isHidden("osc"));
        assertTrue(state.contains("osc"));

        state.removeOrHide("sc_usr:custom");
        assertFalse(state.contains("sc_usr:custom"));
        assertFalse(state.isHidden("sc_usr:custom"));

        state.setColumns(5);
        state.reset();
        assertEquals(4, state.cols());
        assertEquals(8, state.sortedSlots().size());
        assertEquals(2, state.activeRowCount());
        assertEquals("disconnect", state.idAt(0, 0));
        assertEquals("clip_fetch", state.idAt(1, 3));
    }

    @Test
    public void responsiveTileMetricsFitSixColumnsInsideNarrowPortraitPhone() {
        int screenWidthPx = 1080; // ~360-412dp phone at xxhdpi/420dpi
        int cardPadPx = 54;
        int[] metrics = QuickMenuGridState.computeTileMetrics(6, screenWidthPx, 174, 36, 120, 24, cardPadPx);
        int cardWidth = 6 * metrics[0] + 5 * metrics[1] + 2 * cardPadPx;
        assertTrue("tile size stays usable: " + metrics[0], metrics[0] >= 120);
        assertTrue("card width (" + cardWidth + ") must fit 92% of " + screenWidthPx,
                cardWidth <= Math.round(screenWidthPx * 0.92f));
    }
}
