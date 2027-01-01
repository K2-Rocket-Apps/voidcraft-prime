package dev.voidcraft.client.hullfield;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.hullfield.HullFieldStateProjection.Section;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the charged armour is told of each section and each hit. */
class HullArmourLookTest {

    private static Section active(HullFieldBand band) {
        return new Section(band == HullFieldBand.DEPLETED ? SectionState.DEPLETED : SectionState.ACTIVE, band);
    }

    private static Map<ShieldRegion, Section> all(Section section) {
        Map<ShieldRegion, Section> sections = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.put(region, section);
        }
        return sections;
    }

    @Test
    @DisplayName("the fuller the band the fuller the look, full only when strong and never quite gone when empty")
    void charge() {
        double before = 0.0;
        for (HullFieldBand band : HullFieldBand.values()) {
            double charge = HullArmourLook.charge(active(band));
            assertTrue(charge > before, band + " looks fuller than the band below");
            before = charge;
        }
        assertEquals(1.0, before);
        assertEquals(0.3, HullArmourLook.charge(null), "a section the state does not name");
    }

    @Test
    @DisplayName("while she is switched on the front has plates to set, and no more than that is made up")
    void spreading() {
        assertEquals(HullArmourLook.SPREADING_CHARGE,
                HullArmourLook.charge(new Section(SectionState.SPREADING, HullFieldBand.DEPLETED)));
        assertEquals(0.7, HullArmourLook.charge(new Section(SectionState.SPREADING, HullFieldBand.FAIR)));
    }

    @Test
    @DisplayName("a section filling up is cold; one whose band fell runs hot until it is full again")
    void worn() {
        boolean worn = HullArmourLook.worn(new Section(SectionState.SPREADING, HullFieldBand.DEPLETED), null, false);
        assertFalse(worn, "switched on, empty");
        worn = HullArmourLook.worn(active(HullFieldBand.LOW), HullFieldBand.DEPLETED, worn);
        assertFalse(worn, "filling");
        worn = HullArmourLook.worn(active(HullFieldBand.STRONG), HullFieldBand.LOW, worn);
        assertFalse(worn, "full");
        worn = HullArmourLook.worn(active(HullFieldBand.FAIR), HullFieldBand.STRONG, worn);
        assertTrue(worn, "hit");
        worn = HullArmourLook.worn(active(HullFieldBand.FAIR), HullFieldBand.FAIR, worn);
        assertTrue(worn, "still hit");
        worn = HullArmourLook.worn(active(HullFieldBand.DEPLETED), HullFieldBand.FAIR, worn);
        assertTrue(worn, "beaten down");
        worn = HullArmourLook.worn(active(HullFieldBand.LOW), HullFieldBand.DEPLETED, worn);
        assertTrue(worn, "coming back, not yet whole");
        worn = HullArmourLook.worn(active(HullFieldBand.STRONG), HullFieldBand.LOW, worn);
        assertFalse(worn, "whole");
        assertTrue(HullArmourLook.worn(active(HullFieldBand.LOW), null, false), "first seen, and low");
        assertFalse(HullArmourLook.worn(null, HullFieldBand.STRONG, true), "not named");
    }

    @Test
    @DisplayName("a hit looks as big as what it took; one that emptied the section never tells how much was left")
    void bite() {
        assertEquals(0.15, HullArmourLook.bite(0, HullFieldBand.STRONG));
        assertEquals(0.15, HullArmourLook.bite(10, HullFieldBand.STRONG));
        assertEquals(1.0, HullArmourLook.bite(Integer.MAX_VALUE, HullFieldBand.STRONG));
        assertEquals(0.6, HullArmourLook.bite(1_000, HullFieldBand.FAIR), 1e-9);
        assertTrue(HullArmourLook.bite(5_000, HullFieldBand.STRONG) > HullArmourLook.bite(500, HullFieldBand.STRONG));
        for (int left : new int[] {1, 40, 900, 30_000}) {
            assertEquals(HullArmourLook.BROKE_THROUGH, HullArmourLook.bite(left, HullFieldBand.DEPLETED),
                    "what an emptied section had left: " + left);
        }
    }

    @Test
    @DisplayName("the idle look fades out before it ends, instead of switching off")
    void near() {
        assertEquals(1.0, HullArmourLook.near(0, 96));
        assertEquals(1.0, HullArmourLook.near(84, 96));
        assertEquals(0.5, HullArmourLook.near(90, 96), 1e-9);
        assertEquals(0.0, HullArmourLook.near(96, 96));
        assertEquals(0.0, HullArmourLook.near(150, 96));
    }

    @Test
    @DisplayName("the plates stay where they are on her when the skin's origin moves")
    void anchored() {
        assertEquals(0, HullArmourLook.PATTERN % 12, "past a whole pattern the seams still meet");
        int crossed = 0;
        for (int origin = -28_672_013; origin < -28_672_013 + 2 * HullArmourLook.PATTERN; origin++) {
            int here = HullArmourLook.anchor(origin);
            assertTrue(here >= 0 && here < HullArmourLook.PATTERN);
            // Where a block of hers 40 from the origin is shown, and where once the skin begins 3 blocks further out.
            int shown = here + 40;
            int moved = HullArmourLook.anchor(origin - 3) + 43;
            if (here >= 3) {
                assertEquals(shown, moved, "origin " + origin);
            } else {
                assertEquals(shown + HullArmourLook.PATTERN, moved, "origin " + origin);
                crossed++;
            }
        }
        assertEquals(6, crossed);
    }

    @Test
    @DisplayName("a section is as its state says when first seen, then eases, each face direction by its own section")
    void sections() {
        HullArmourLook.Sections shown = new HullArmourLook.Sections();
        Map<ShieldRegion, Section> sections = all(active(HullFieldBand.STRONG));
        shown.update(sections, 100);
        assertArrayEquals(new float[] {1, 1, 1, 1, 1, 1}, shown.charge());
        sections.put(ShieldRegion.DORSAL, active(HullFieldBand.DEPLETED));
        sections.put(ShieldRegion.AFT, new Section(SectionState.FAILING, HullFieldBand.STRONG));
        shown.update(sections, 101);
        for (int d = 0; d < 6; d++) {
            ShieldRegion region = HullSkinLook.regionOf(d);
            boolean dorsal = region == ShieldRegion.DORSAL;
            assertEquals(dorsal, shown.charge()[d] < 1.0f, region + " charge");
            assertTrue(shown.charge()[d] > 0.5f, "a tick later it is still on its way");
            assertEquals(dorsal, shown.worn()[d] > 0.0f, region + " worn");
            assertEquals(region == ShieldRegion.AFT, shown.failing()[d] > 0.0f, region + " failing");
        }
        shown.update(sections, 101);
        float[] same = shown.charge();
        shown.update(sections, 101);
        assertArrayEquals(same, shown.charge(), "a second view of the same frame changes nothing");
        for (int tick = 102; tick < 160; tick++) {
            shown.update(sections, tick);
        }
        for (int d = 0; d < 6; d++) {
            boolean dorsal = HullSkinLook.regionOf(d) == ShieldRegion.DORSAL;
            assertEquals(dorsal ? 0.06f : 1.0f, shown.charge()[d], 1e-3f);
            assertEquals(dorsal ? 1.0f : 0.0f, shown.worn()[d], 1e-3f);
        }
        shown.forget();
        shown.update(all(new Section(SectionState.SPREADING, HullFieldBand.DEPLETED)), 500);
        assertArrayEquals(new float[6], shown.worn(), "switched on again she starts cold");
        assertEquals((float) HullArmourLook.SPREADING_CHARGE, shown.charge()[0], 1e-6f);
    }
}
