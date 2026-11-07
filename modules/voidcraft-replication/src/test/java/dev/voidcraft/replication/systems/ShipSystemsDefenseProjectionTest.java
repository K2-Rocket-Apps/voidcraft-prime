package dev.voidcraft.replication.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsHullDefense;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.hullfield.HullFieldPresentation;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0158: the Captain's systems display carries the hull's defenses: the Defense console's own report at display
 * resolution, each emitter's reach and each breach field's box from the hull-field presentation, and nothing for a
 * hull without the hardware.
 */
class ShipSystemsDefenseProjectionTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final BlockCell EMITTER = new BlockCell(0, 0, -9);
    private static final BlockCell DEVICE = new BlockCell(-1, 1, -7);

    private static HullFieldReport report(List<HullFieldReport.Emitter> emitters, List<HullFieldReport.Field> fields,
            HullFieldReport.Stealth stealth) {
        Map<ShieldRegion, HullFieldReport.Section> sections = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.put(region, new HullFieldReport.Section(SectionState.ACTIVE,
                    region == ShieldRegion.PORT ? 333 : 1_000, 1_000, 2.0, region == ShieldRegion.PORT, 90, 100));
        }
        return new HullFieldReport(SHIP, true, 4, sections, emitters,
                List.of(new HullFieldReport.Device(DEVICE, ComponentGrade.STANDARD, true, 137, false, 4_000, 4_000)),
                fields, stealth, 12_345, 12_001, 600, false, List.of());
    }

    private static HullFieldReport.Stealth cloak() {
        return new HullFieldReport.Stealth(StealthMode.CLOAK, StealthPhase.ACTIVE, 1_000, 1_234, 487, 913, 840_000.0,
                true, "UNSTABLE");
    }

    private static ShipSystemsSources.DefenseSource source(HullFieldReport report, HullFieldPresentation drawn) {
        return new ShipSystemsSources.DefenseSource() {
            @Override
            public Optional<HullFieldReport> report(ShipKey ship) {
                return ship.equals(SHIP) ? Optional.of(report) : Optional.empty();
            }

            @Override
            public Optional<HullFieldPresentation> presentation(ShipKey ship) {
                return ship.equals(SHIP) ? Optional.ofNullable(drawn) : Optional.empty();
            }
        };
    }

    private static HullFieldPresentation presentation(int fieldId, List<BlockCell> cells) {
        Map<BlockCell, Integer> delays = new LinkedHashMap<>();
        for (BlockCell cell : cells) {
            delays.put(cell, 0);
        }
        return new HullFieldPresentation(SHIP, StealthMode.CLOAK, StealthPhase.ACTIVE, 0L, 0, true, Map.of(),
                List.of(new HullFieldPresentation.Emitter(EMITTER, ComponentGrade.STANDARD, true, 0L, 18)),
                List.of(new HullFieldPresentation.Field(fieldId, 1L, BreachFieldPhase.STABLE, HullFieldBand.STRONG,
                        EMITTER, cells.get(0), 0L, 10, 4, delays)));
    }

    @Test
    @DisplayName("the report reaches the Captain at display resolution, with reach and field boxes, faults by code")
    void reportProjected() {
        HullFieldReport report = report(
                List.of(new HullFieldReport.Emitter(EMITTER, ComponentGrade.STANDARD, true, 413, false, 9_000,
                        9_000, 400, 1)),
                List.of(new HullFieldReport.Field(3, BreachFieldPhase.STABLE, 6, 70, 100, 0, EMITTER, ""),
                        new HullFieldReport.Field(4, BreachFieldPhase.COLLAPSED, 2, 0, 100, 161, EMITTER,
                                "INTEGRITY_EXHAUSTED")),
                cloak());
        ShipSystemsFixture fixture = new ShipSystemsFixture();
        fixture.defense = source(report, presentation(3, List.of(new BlockCell(4, 2, -3), new BlockCell(5, 3, -3))));
        Optional<SystemsHullDefense> projected = ShipSystemsProjector.defenseOf(fixture.sources(), SHIP);
        assertTrue(projected.isPresent());
        SystemsHullDefense defense = projected.get();
        assertTrue(defense.polarized());
        assertEquals(4, defense.powerLevel());
        SystemsHullDefense.Section port = defense.sections().get(ShieldRegion.PORT.ordinal());
        assertEquals(ShieldRegion.PORT, port.region());
        assertEquals(340, port.chargePermille(), "a third, in 20-permille steps");
        assertTrue(port.paused());
        assertEquals(900, port.coveragePermille());
        SystemsHullDefense.Emitter emitter = defense.emitters().get(0);
        assertEquals(18, emitter.reach(), "the reach comes from the presentation");
        assertEquals(420, emitter.heatPermille(), "heat in display steps");
        assertEquals(1, emitter.fields());
        assertEquals(Optional.of(BlockRegion.between(new BlockCell(4, 2, -3), new BlockCell(5, 3, -3))),
                defense.fields().get(0).bounds());
        assertEquals(700, defense.fields().get(0).integrityPermille());
        SystemsHullDefense.Field down = defense.fields().get(1);
        assertEquals(9, down.recoverSeconds(), "161 ticks round up to 9 seconds");
        assertEquals(Optional.empty(), down.bounds(), "a field the presentation does not draw has no box");
        SystemsHullDefense.Stealth stealth = defense.stealth();
        assertEquals(1_240, stealth.loadPermille());
        assertEquals(480, stealth.stabilityPermille());
        assertEquals(920, stealth.concealmentPermille());
        assertEquals(840, stealth.ratingKilonewtons());
        assertEquals(Optional.of(HullFieldFaultCode.UNSTABLE), stealth.lastFault());
        assertEquals(12_300, defense.demandWatts());
        assertEquals(12_000, defense.servedWatts());
        assertEquals(1, defense.devices().size());
        assertEquals(140, defense.devices().get(0).heatPermille());
    }

    @Test
    @DisplayName("a hull with no emitter, device or field carries no defense, and the projection says none")
    void noHardwareNoDefense() {
        HullFieldReport bare = new HullFieldReport(SHIP, false, 3, Map.of(), List.of(), List.of(), List.of(),
                new HullFieldReport.Stealth(StealthMode.OFF, StealthPhase.OFF, 0, 0, 1_000, 0, 0.0, false, ""), 0, 0,
                0, false, List.of());
        ShipSystemsFixture fixture = new ShipSystemsFixture();
        fixture.defense = source(bare, null);
        assertFalse(ShipSystemsProjector.defenseOf(fixture.sources(), SHIP).isPresent());
        assertFalse(ShipSystemsProjector.defenseOf(new ShipSystemsFixture().sources(), SHIP).isPresent(),
                "a server with no hull field system");
        ShipSystemsProjection whole = new ShipSystemsProjector().project(fixture.sources(), SHIP, 1L);
        assertFalse(whole.defense().isPresent());
    }

    @Test
    @DisplayName("lists stop at their ceilings and count the rest, standing fields first; an unknown fault is none")
    void ceilings() {
        List<HullFieldReport.Emitter> emitters = new ArrayList<>();
        for (int index = 0; index < SystemsHullDefense.MAXIMUM_EMITTERS + 5; index++) {
            emitters.add(new HullFieldReport.Emitter(new BlockCell(index, 0, 0), ComponentGrade.LIGHT, true, 5_000,
                    false, 100, 100, 1, 0));
        }
        List<HullFieldReport.Field> fields = new ArrayList<>();
        for (int index = 0; index < SystemsHullDefense.MAXIMUM_FIELDS + 3; index++) {
            fields.add(new HullFieldReport.Field(index, index < 3 ? BreachFieldPhase.COLLAPSED
                    : BreachFieldPhase.STABLE, 400, 1, 2, 0, EMITTER, ""));
        }
        HullFieldReport report = report(emitters, fields, new HullFieldReport.Stealth(StealthMode.OFF,
                StealthPhase.OFF, 0, 0, 1_000, 0, 0.0, false, "SOMETHING_A_LATER_BUILD_NAMES"));
        ShipSystemsFixture fixture = new ShipSystemsFixture();
        fixture.defense = source(report, null);
        SystemsHullDefense defense = ShipSystemsProjector.defenseOf(fixture.sources(), SHIP).orElseThrow();
        assertEquals(SystemsHullDefense.MAXIMUM_EMITTERS, defense.emitters().size());
        assertEquals(5, defense.omittedEmitters());
        assertEquals(SystemsHullDefense.MAXIMUM_OVER_PERMILLE, defense.emitters().get(0).heatPermille());
        assertEquals(SystemsHullDefense.MAXIMUM_FIELDS, defense.fields().size());
        assertEquals(3, defense.omittedFields());
        assertTrue(defense.fields().stream().allMatch(field -> field.phase() == BreachFieldPhase.STABLE),
                "the fields that stand come first; the collapsed ones are the ones counted");
        assertEquals(SystemsHullDefense.MAXIMUM_SMALL, defense.fields().get(0).cells());
        assertEquals(Optional.empty(), defense.stealth().lastFault());
    }
}
