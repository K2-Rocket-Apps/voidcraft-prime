package dev.voidcraft.contract.systems;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Projections for the codec and record tests: a small real-looking hull, and every list at its cap. */
final class ShipSystemsFixtures {

    /** A shipyard origin in the tens of millions, as Valkyrien Skies allocates them. */
    static final BlockCell YARD = new BlockCell(28_000_000, 70, -28_000_000);

    private ShipSystemsFixtures() {
    }

    static BlockCell at(int x, int y, int z) {
        return new BlockCell(YARD.x() + x, YARD.y() + y, YARD.z() + z);
    }

    static List<SystemsShieldFace> faces(int chargePermille) {
        List<SystemsShieldFace> faces = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            faces.add(new SystemsShieldFace(region, chargePermille, 4_000, true, false, 2));
        }
        return faces;
    }

    static ShipSystemsProjection frigate() {
        return new ShipSystemsProjection(
                List.of("voidcraft:weapon/beam_mount", "voidcraft:power/generator", "voidcraft:power/conduit"),
                List.of(
                        new SystemsComponentRow(0, at(3, 1, 9), 1_000, ComponentOperatingState.OPERATIONAL,
                                Optional.of(new SystemsPowerFeed(120_000, 1_000, PowerShedReason.NONE))),
                        new SystemsComponentRow(1, at(0, 1, -12), 640, ComponentOperatingState.DEGRADED,
                                Optional.empty()),
                        new SystemsComponentRow(2, at(0, 1, -11), 0, ComponentOperatingState.DESTROYED,
                                Optional.empty())),
                0,
                faces(760),
                new SystemsPowerSummary(true, 2, 1, 900_000, 610_000, 700_000, 610_000, 50_000, 480),
                List.of(new SystemsReactorRow(at(0, 1, -12), ReactorMode.RUNNING, 450_000, 680, 340,
                        ThermalAlarmLevel.NOMINAL)),
                0,
                List.of(new SystemsCompartmentRow(7L, Optional.of(BlockRegion.between(at(-3, 1, 2), at(3, 4, 14))),
                                180, 101_500, 210, false, false),
                        new SystemsCompartmentRow(9L, Optional.empty(), 24, 0, 0, true, true)),
                0,
                List.of(at(4, 2, -3)),
                0,
                List.of(new SystemsHullDamage(at(4, 2, -2), 420), new SystemsHullDamage(at(5, 2, -3), 20)),
                17,
                ShieldColour.GREEN);
    }

    /** Every list at its ceiling, every row as wide as the wire allows. */
    static ShipSystemsProjection atCaps() {
        List<String> types = new ArrayList<>();
        for (int index = 0; index < ShipSystemsProjection.MAXIMUM_TYPES; index++) {
            String prefix = "voidcraft:" + index + "/";
            types.add(prefix + "x".repeat(ShipSystemsProjection.MAXIMUM_TYPE_LENGTH - prefix.length()));
        }
        List<SystemsComponentRow> components = new ArrayList<>();
        for (int index = 0; index < ShipSystemsProjection.MAXIMUM_COMPONENTS; index++) {
            components.add(new SystemsComponentRow(
                    index % ShipSystemsProjection.MAXIMUM_TYPES, at(index, index % 7, -index), 990,
                    ComponentOperatingState.DEGRADED,
                    Optional.of(new SystemsPowerFeed(Integer.MAX_VALUE, 500, PowerShedReason.values()[1]))));
        }
        List<SystemsReactorRow> reactors = new ArrayList<>();
        for (int index = 0; index < ShipSystemsProjection.MAXIMUM_REACTORS; index++) {
            reactors.add(new SystemsReactorRow(at(index, 0, 0), ReactorMode.RUNNING, Integer.MAX_VALUE, 1_000,
                    ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE, ThermalAlarmLevel.values()[1]));
        }
        List<SystemsCompartmentRow> compartments = new ArrayList<>();
        for (int index = 0; index < ShipSystemsProjection.MAXIMUM_COMPARTMENTS; index++) {
            compartments.add(new SystemsCompartmentRow(Long.MAX_VALUE - index,
                    Optional.of(BlockRegion.between(at(0, 0, 0), at(60_000, 300, 60_000))),
                    Integer.MAX_VALUE, ShipSystemsProjection.MAXIMUM_PRESSURE_PASCALS, 1_000, true, true));
        }
        List<BlockCell> breaches = new ArrayList<>();
        for (int index = 0; index < ShipSystemsProjection.MAXIMUM_BREACHES; index++) {
            breaches.add(at(index, 1, 1));
        }
        List<SystemsHullDamage> damage = new ArrayList<>();
        for (int index = 0; index < ShipSystemsProjection.MAXIMUM_DAMAGE; index++) {
            damage.add(new SystemsHullDamage(at(1, index, 1), 980));
        }
        return new ShipSystemsProjection(
                types, components, ShipSystemsProjection.MAXIMUM_COUNT, faces(1_000),
                new SystemsPowerSummary(true, 65_535, 65_535, Integer.MAX_VALUE, Integer.MAX_VALUE,
                        Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, 1_000),
                reactors, ShipSystemsProjection.MAXIMUM_COUNT,
                compartments, ShipSystemsProjection.MAXIMUM_COUNT,
                breaches, ShipSystemsProjection.MAXIMUM_COUNT,
                damage, Integer.MAX_VALUE, ShieldColour.VIOLET, ShipSystemsProjection.MAXIMUM_COUNT,
                Optional.of(defenseAtCaps()));
    }

    /** ADR-0158: a frigate whose hull is polarized, one field holding a hole, and her cloak engaging. */
    static ShipSystemsProjection defendedFrigate() {
        ShipSystemsProjection frigate = frigate();
        List<SystemsHullDefense.Section> sections = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.add(new SystemsHullDefense.Section(region,
                    region == ShieldRegion.PORT ? SectionState.DEPLETED : SectionState.ACTIVE,
                    region == ShieldRegion.PORT ? 0 : 820, region == ShieldRegion.FORWARD, 940));
        }
        SystemsHullDefense defense = new SystemsHullDefense(true, 3, sections,
                List.of(new SystemsHullDefense.Emitter(at(0, 0, -9), ComponentGrade.STANDARD, true, false, 240, 18, 1),
                        new SystemsHullDefense.Emitter(at(0, 0, 9), ComponentGrade.LIGHT, false, true, 820, 10, 0)),
                0,
                List.of(new SystemsHullDefense.Device(at(-1, 1, -7), ComponentGrade.STANDARD, true, false, 120)),
                0,
                List.of(new SystemsHullDefense.Field(3, BreachFieldPhase.STABLE, 6, 760, 0,
                                Optional.of(BlockRegion.between(at(4, 2, -3), at(5, 3, -3)))),
                        new SystemsHullDefense.Field(4, BreachFieldPhase.COLLAPSED, 2, 0, 9, Optional.empty())),
                0,
                new SystemsHullDefense.Stealth(StealthMode.CLOAK, StealthPhase.ENGAGING, 420, 300, 960, 500, 840,
                        true, Optional.of(HullFieldFaultCode.UNSTABLE)),
                8_200, 8_200);
        return new ShipSystemsProjection(frigate.types(), frigate.components(), frigate.omittedComponents(),
                frigate.shields(), frigate.power(), frigate.reactors(), frigate.omittedReactors(),
                frigate.compartments(), frigate.omittedCompartments(), frigate.breaches(), frigate.omittedBreaches(),
                frigate.damage(), frigate.damagedBlocks(), frigate.shieldColour(), 4, Optional.of(defense));
    }

    /** Every defense list at its ceiling, every row as wide as the wire allows. */
    static SystemsHullDefense defenseAtCaps() {
        List<SystemsHullDefense.Section> sections = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            sections.add(new SystemsHullDefense.Section(region, SectionState.ACTIVE, 1_000, true, 1_000));
        }
        List<SystemsHullDefense.Emitter> emitters = new ArrayList<>();
        for (int index = 0; index < SystemsHullDefense.MAXIMUM_EMITTERS; index++) {
            emitters.add(new SystemsHullDefense.Emitter(at(index, 2, index), ComponentGrade.CAPITAL, true, true,
                    SystemsHullDefense.MAXIMUM_OVER_PERMILLE, SystemsHullDefense.MAXIMUM_SMALL,
                    SystemsHullDefense.MAXIMUM_SMALL));
        }
        List<SystemsHullDefense.Device> devices = new ArrayList<>();
        for (int index = 0; index < SystemsHullDefense.MAXIMUM_DEVICES; index++) {
            devices.add(new SystemsHullDefense.Device(at(index, 3, -index), ComponentGrade.CAPITAL, true, true,
                    SystemsHullDefense.MAXIMUM_OVER_PERMILLE));
        }
        List<SystemsHullDefense.Field> fields = new ArrayList<>();
        for (int index = 0; index < SystemsHullDefense.MAXIMUM_FIELDS; index++) {
            fields.add(new SystemsHullDefense.Field(ShipSystemsProjection.MAXIMUM_COUNT - index,
                    BreachFieldPhase.COLLAPSED, SystemsHullDefense.MAXIMUM_SMALL, 1_000,
                    SystemsHullDefense.MAXIMUM_RECOVER_SECONDS,
                    Optional.of(BlockRegion.between(at(0, 0, 0), at(60_000, 300, 60_000)))));
        }
        return new SystemsHullDefense(true, SystemsHullDefense.MAXIMUM_POWER_LEVEL, sections,
                emitters, ShipSystemsProjection.MAXIMUM_COUNT, devices, ShipSystemsProjection.MAXIMUM_COUNT,
                fields, ShipSystemsProjection.MAXIMUM_COUNT,
                new SystemsHullDefense.Stealth(StealthMode.CLOAK, StealthPhase.DISENGAGING, 1_000,
                        SystemsHullDefense.MAXIMUM_OVER_PERMILLE, 1_000, 1_000, ShipSystemsProjection.MAXIMUM_COUNT,
                        true, Optional.of(HullFieldFaultCode.values()[HullFieldFaultCode.values().length - 1])),
                Integer.MAX_VALUE, Integer.MAX_VALUE);
    }
}
