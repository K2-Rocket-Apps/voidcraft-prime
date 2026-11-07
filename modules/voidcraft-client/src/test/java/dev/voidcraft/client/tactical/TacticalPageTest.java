package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071), with the tractor page moved to Operations (ADR-0119): the Tactical pages are Sections,
 * Plot and Banks, and since plan Phase 4b Target, in that order and back to Sections; a page appended to
 * {@link TacticalPage} joins that cycle with no other change to the selector.
 */
class TacticalPageTest {

    @Test
    @DisplayName("the pages are Sections, Plot, Banks, Target and Windows, then back to Sections")
    void theSelectorStepsInOrder() {
        assertEquals(List.of(TacticalPage.SECTIONS, TacticalPage.PLOT, TacticalPage.BANKS, TacticalPage.TARGET,
                TacticalPage.WINDOWS),
                List.of(TacticalPage.values()), "the pages in the order the selector shows them");
        assertEquals(TacticalPage.PLOT, TacticalPage.SECTIONS.next());
        assertEquals(TacticalPage.BANKS, TacticalPage.PLOT.next());
        assertEquals(TacticalPage.TARGET, TacticalPage.BANKS.next());
        assertEquals(TacticalPage.WINDOWS, TacticalPage.TARGET.next());
        assertEquals(TacticalPage.SECTIONS, TacticalPage.WINDOWS.next());
    }

    @Test
    @DisplayName("four pages have tabs; the Windows page shares the Banks tab and its tab order is its ordinal")
    void theTabbedPages() {
        assertEquals(List.of(TacticalPage.SECTIONS, TacticalPage.PLOT, TacticalPage.BANKS, TacticalPage.TARGET),
                TacticalPage.TABBED);
        for (TacticalPage page : TacticalPage.TABBED) {
            assertEquals(page.ordinal(), TacticalPage.TABBED.indexOf(page), "a tab's place is its page's ordinal");
            assertEquals(page, page.tab());
        }
        assertEquals(TacticalPage.BANKS, TacticalPage.WINDOWS.tab());
    }

    @Test
    @DisplayName("from any page, one press per page visits every page once and comes back")
    void everyPageIsOneCycle() {
        int pages = TacticalPage.values().length;
        for (TacticalPage start : TacticalPage.values()) {
            Set<TacticalPage> seen = EnumSet.noneOf(TacticalPage.class);
            TacticalPage page = start;
            for (int press = 0; press < pages; press++) {
                assertTrue(seen.add(page), page + " came round twice before every page was shown");
                page = page.next();
            }
            assertEquals(start, page, "the cycle from " + start + " comes back to it");
            assertEquals(EnumSet.allOf(TacticalPage.class), seen);
        }
    }

    @Test
    @DisplayName("every page but Sections is drawn over the section boxes, and each has its own name")
    void everyOtherPageCoversTheSections() {
        assertFalse(TacticalPage.SECTIONS.coversSections());
        Set<String> names = new HashSet<>();
        for (TacticalPage page : TacticalPage.values()) {
            assertEquals(page != TacticalPage.SECTIONS, page.coversSections(), page.name());
            assertTrue(names.add(page.nameKey()), page + " shares its name with another page");
            assertTrue(page.nameKey().startsWith("voidcraft.tactical.page."), page.nameKey());
        }
    }
}
