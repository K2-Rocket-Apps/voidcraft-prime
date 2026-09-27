package dev.voidcraft.contract.systems;

import dev.voidcraft.model.component.ComponentOperatingState;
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
                damage, Integer.MAX_VALUE, ShieldColour.VIOLET);
    }
}
