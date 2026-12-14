package dev.zorve.chunkdust.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.zorve.chunkdust.trim.TrimService;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;

class MenuLogicTest {

    @Test
    void numberClicksFollowTheSharedRules() {
        assertEquals(1, new Click(ClickType.LEFT).delta(1, 10));
        assertEquals(-1, new Click(ClickType.RIGHT).delta(1, 10));
        assertEquals(10, new Click(ClickType.SHIFT_LEFT).delta(1, 10));
        assertEquals(-10, new Click(ClickType.SHIFT_RIGHT).delta(1, 10));
    }

    @Test
    void otherClicksDontChangeNumbers() {
        for (ClickType type : new ClickType[]{ClickType.MIDDLE, ClickType.DROP, ClickType.CONTROL_DROP,
                ClickType.NUMBER_KEY, ClickType.DOUBLE_CLICK, ClickType.SWAP_OFFHAND}) {
            assertEquals(0, new Click(type).delta(1, 10), type.name());
        }
    }

    @Test
    void dropKeyIsRecognised() {
        assertTrue(new Click(ClickType.DROP).drop());
        assertTrue(new Click(ClickType.CONTROL_DROP).drop());
        assertFalse(new Click(ClickType.LEFT).drop());
        assertTrue(new Click(ClickType.SHIFT_LEFT).left());
        assertTrue(new Click(ClickType.SHIFT_RIGHT).right());
        assertTrue(new Click(ClickType.SHIFT_RIGHT).shift());
        assertFalse(new Click(ClickType.RIGHT).shift());
    }

    @Test
    void ratioBarOnlyShowsOneColorWhenThatsTheWholeShare() {
        assertEquals(0, ReportView.redPanes(0, 0));
        assertEquals(0, ReportView.redPanes(100, 0));
        assertEquals(7, ReportView.redPanes(100, 100));
        // A single chunk to delete still shows one red pane, and a single kept chunk one lime pane.
        assertEquals(1, ReportView.redPanes(10_000, 1));
        assertEquals(6, ReportView.redPanes(10_000, 9_999));
        assertEquals(4, ReportView.redPanes(100, 50));
    }

    @Test
    void trimProblemsMapToMenuText() {
        assertEquals("gui.wizard.problem.nothing", Wizard.problemKey(new TrimService.Problem("trim.nothing", null)));
        assertEquals("gui.wizard.problem.already-queued",
                Wizard.problemKey(new TrimService.Problem("trim.already-queued", null)));
    }

    @Test
    void longWarningsWrapAtSpaces() {
        assertEquals(java.util.List.of("GriefDefender couldn't read world", "nether_old"),
                Lore.wrap("GriefDefender couldn't read world nether_old", 33));
        assertEquals(java.util.List.of("abcde", "fgh"), Lore.wrap("abcdefgh", 5));
        assertEquals(java.util.List.of("short"), Lore.wrap("short", 40));
        assertEquals(java.util.List.of(""), Lore.wrap("", 40));
    }
}
