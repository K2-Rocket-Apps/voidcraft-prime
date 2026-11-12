package dev.voidcraft.contract.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0158: the Captain's view of the hull's defenses keeps its shape and its ceilings. */
class SystemsHullDefenseTest {

    private static List<SystemsHullDefense.Section> sections(SectionState state, int charge) {
        List<SystemsHullDefense.Section> sections = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.add(new SystemsHullDefense.Section(region, state, charge, false, 1_000));
        }
        return sections;
    }

    @Test
    @DisplayName("every section is reported, in region order")
    void sectionsInOrder() {
        List<SystemsHullDefense.Section> reversed = new ArrayList<>(sections(SectionState.ACTIVE, 500));
        java.util.Collections.reverse(reversed);
        assertThrows(IllegalArgumentException.class, () -> new SystemsHullDefense(true, 3, reversed, List.of(), 0,
                List.of(), 0, List.of(), 0, SystemsHullDefense.Stealth.off(), 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SystemsHullDefense(true, 3,
                sections(SectionState.ACTIVE, 500).subList(0, 5), List.of(), 0, List.of(), 0, List.of(), 0,
                SystemsHullDefense.Stealth.off(), 0, 0));
    }

    @Test
    @DisplayName("a list omits rows only once it is full, and the power level stays 1 to 4")
    void ceilings() {
        assertThrows(IllegalArgumentException.class, () -> new SystemsHullDefense(true, 3,
                sections(SectionState.ACTIVE, 500), List.of(), 1, List.of(), 0, List.of(), 0,
                SystemsHullDefense.Stealth.off(), 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SystemsHullDefense(true, 5,
                sections(SectionState.ACTIVE, 500), List.of(), 0, List.of(), 0, List.of(), 0,
                SystemsHullDefense.Stealth.off(), 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new SystemsHullDefense.Field(1,
                dev.voidcraft.model.hullfield.BreachFieldPhase.STABLE, 256, 500, 0, Optional.empty()));
    }

    @Test
    @DisplayName("the lowest charge is of the sections that hold polarization, none when every one is off")
    void lowestCharge() {
        List<SystemsHullDefense.Section> mixed = new ArrayList<>(sections(SectionState.OFF, 0));
        mixed.set(2, new SystemsHullDefense.Section(ShieldRegion.values()[2], SectionState.ACTIVE, 640, false, 900));
        mixed.set(4, new SystemsHullDefense.Section(ShieldRegion.values()[4], SectionState.DEPLETED, 0, false, 900));
        SystemsHullDefense defense = new SystemsHullDefense(true, 2, mixed, List.of(), 0, List.of(), 0, List.of(),
                0, SystemsHullDefense.Stealth.off(), 0, 0);
        assertEquals(Optional.of(0), defense.lowestCharge());
        SystemsHullDefense off = new SystemsHullDefense(false, 3, sections(SectionState.OFF, 0), List.of(), 0,
                List.of(), 0, List.of(), 0, SystemsHullDefense.Stealth.off(), 0, 0);
        assertEquals(Optional.empty(), off.lowestCharge());
    }
}
