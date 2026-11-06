package dev.voidcraft.client.schematic;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Air;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDefense;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.power.ReactorMode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The status chips down the left of the Master Systems Display: one per system, each a single
 * large figure, a gauge, and one short line saying what matters most about it. They are what
 * replaces the old wall of panels — the whole ship readable in six numbers — and each is also the
 * way into its mode.
 *
 * <p>Every figure is the projection's. A system the server did not describe reads as a dash in the
 * disabled state, never as a healthy figure.
 */
public final class SystemsDisplayChips {

    private SystemsDisplayChips() {
    }

    /**
     * One chip.
     *
     * @param mode the mode it opens and whose system it reports
     * @param value its large figure
     * @param detail its one line of detail
     * @param permille how full its gauge is
     * @param state the state its figure, gauge and edge are drawn in
     */
    public record Chip(SystemsDisplayMode mode, ConsoleText value, ConsoleText detail, int permille,
            ConsoleState state) {

        public Chip {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(state, "state");
            permille = Math.max(0, Math.min(ShipSystemsProjection.FULL_PERMILLE, permille));
        }

        /** @return the translation key of the chip's own label */
        public String labelKey() {
            return SystemsDisplayPresentation.keyOf("voidcraft.systems.chip", mode);
        }
    }

    /**
     * The chips for a hull, one per mode after the overview, in tab order.
     *
     * @param projection the hull
     * @param shownCharges each shield face's charge as the display currently shows it, eased
     * @param contacts how many contacts the seat's own report puts on the display, empty with no report
     * @return the chips
     */
    public static List<Chip> of(ShipSystemsProjection projection, int[] shownCharges, Optional<Integer> contacts) {
        Objects.requireNonNull(projection, "projection");
        Objects.requireNonNull(contacts, "contacts");
        return List.of(shields(projection, shownCharges), power(projection), weapons(projection), hull(projection),
                air(projection), sensors(projection, contacts), defense(projection));
    }

    /**
     * ADR-0158: the stealth field while it does anything, else the plating's weakest section, with the emitters and
     * breach fields under it.
     */
    private static Chip defense(ShipSystemsProjection projection) {
        if (projection.defense().isEmpty()) {
            return none(SystemsDisplayMode.DEFENSE, ConsoleText.of("voidcraft.systems.defense.none"));
        }
        SystemsHullDefense defense = projection.defense().get();
        SystemsHullDefense.Stealth stealth = defense.stealth();
        int emitters = defense.emitters().size() + defense.omittedEmitters();
        int fields = defense.fieldsUp();
        boolean tripped = false;
        for (SystemsHullDefense.Emitter emitter : defense.emitters()) {
            tripped |= emitter.tripped();
        }
        if (stealth.engaged() && stealth.mode() != StealthMode.OFF) {
            boolean holding = stealth.phase() == StealthPhase.ACTIVE;
            return new Chip(SystemsDisplayMode.DEFENSE,
                    ConsoleText.of(stealth.mode() == StealthMode.CLOAK ? "voidcraft.systems.chip.cloak"
                            : "voidcraft.systems.chip.camo"),
                    HullDefensePresentation.phaseName(stealth.phase()),
                    holding ? stealth.concealmentPermille() : stealth.progressPermille(),
                    HullDefensePresentation.stealthState(stealth));
        }
        ConsoleText detail = ConsoleText.of("voidcraft.systems.chip.defense_detail", defense.emittersOnline(),
                emitters, fields);
        boolean depleted = false;
        for (SystemsHullDefense.Section section : defense.sections()) {
            depleted |= section.state() == SectionState.DEPLETED;
        }
        if (!defense.polarized()) {
            ConsoleState state = tripped ? ConsoleState.WARNING : ConsoleState.DISABLED;
            return new Chip(SystemsDisplayMode.DEFENSE, ConsoleText.of("voidcraft.systems.chip.off"), detail, 0,
                    state);
        }
        int lowest = defense.lowestCharge().orElse(0);
        ConsoleState state = depleted ? ConsoleState.CRITICAL
                : tripped ? ConsoleState.WARNING : SystemsDisplayPresentation.chargeState(lowest);
        return new Chip(SystemsDisplayMode.DEFENSE, percent(lowest), detail, lowest, state);
    }

    private static Chip shields(ShipSystemsProjection projection, int[] shownCharges) {
        List<SystemsShieldFace> faces = projection.shields();
        if (faces.isEmpty()) {
            return none(SystemsDisplayMode.SHIELDS, ConsoleText.of("voidcraft.systems.shields.none"));
        }
        int up = 0;
        int down = 0;
        int enabled = 0;
        long sum = 0;
        int weakest = ShipSystemsProjection.FULL_PERMILLE;
        for (int index = 0; index < faces.size(); index++) {
            SystemsShieldFace face = faces.get(index);
            int shown = shownCharges != null && index < shownCharges.length
                    ? shownCharges[index] : face.chargePermille();
            if (face.collapsed()) {
                down++;
                enabled++;
                weakest = 0;
            } else if (face.enabled()) {
                enabled++;
                sum += shown;
                weakest = Math.min(weakest, shown);
                if (shown > 0) {
                    up++;
                }
            }
        }
        if (enabled == 0) {
            return new Chip(SystemsDisplayMode.SHIELDS, ConsoleText.of("voidcraft.systems.chip.off"),
                    ConsoleText.of("voidcraft.systems.chip.shields_lowered"), 0, ConsoleState.DISABLED);
        }
        int mean = (int) (sum / enabled);
        ConsoleState state = down > 0 ? ConsoleState.CRITICAL : SystemsDisplayPresentation.chargeState(weakest);
        ConsoleText detail = down > 0 ? ConsoleText.of("voidcraft.systems.chip.faces_down", down)
                : ConsoleText.of("voidcraft.systems.chip.faces_up", up, faces.size());
        return new Chip(SystemsDisplayMode.SHIELDS, percent(mean), detail, mean, state);
    }

    private static Chip power(ShipSystemsProjection projection) {
        SystemsPowerSummary power = projection.power();
        if (!power.available()) {
            return none(SystemsDisplayMode.POWER, ConsoleText.of("voidcraft.systems.power.none"));
        }
        int served = SystemsDisplayPresentation.servedPermille(power);
        ConsoleState state = SystemsDisplayPresentation.supplyState(served);
        int scrammed = 0;
        for (SystemsReactorRow reactor : projection.reactors()) {
            if (reactor.mode() == ReactorMode.SCRAMMED) {
                scrammed++;
            }
        }
        ConsoleText detail;
        if (scrammed > 0) {
            state = ConsoleState.CRITICAL;
            detail = ConsoleText.of("voidcraft.systems.chip.scrammed", scrammed);
        } else {
            detail = ConsoleText.of("voidcraft.systems.chip.output", SystemsDisplayPresentation.watts(
                    power.generationWatts()), SystemsDisplayPresentation.watts(power.generationCapacityWatts()));
        }
        return new Chip(SystemsDisplayMode.POWER, percent(served), detail, served, state);
    }

    private static Chip weapons(ShipSystemsProjection projection) {
        int total = 0;
        int ready = 0;
        int lost = 0;
        for (SystemsComponentRow row : projection.components()) {
            if (!SystemsDisplayPresentation.isWeapon(projection.typeOf(row))) {
                continue;
            }
            total++;
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (condition == Condition.NOMINAL) {
                ready++;
            } else if (condition == Condition.DESTROYED || condition == Condition.OFFLINE) {
                lost++;
            }
        }
        if (total == 0) {
            return none(SystemsDisplayMode.WEAPONS, ConsoleText.of("voidcraft.systems.weapons.none"));
        }
        ConsoleState state = ready == total ? ConsoleState.NORMAL : ready == 0 ? ConsoleState.CRITICAL
                : ConsoleState.WARNING;
        ConsoleText detail = ready == total ? ConsoleText.of("voidcraft.systems.chip.all_ready")
                : lost > 0 ? ConsoleText.of("voidcraft.systems.chip.weapons_lost", lost)
                : ConsoleText.of("voidcraft.systems.chip.weapons_impaired", total - ready);
        return new Chip(SystemsDisplayMode.WEAPONS, ConsoleText.of("voidcraft.systems.chip.ratio", ready, total),
                detail, SystemsDisplayPresentation.permille(ready, total), state);
    }

    private static Chip hull(ShipSystemsProjection projection) {
        int total = projection.components().size();
        int nominal = 0;
        boolean lost = false;
        boolean hurt = false;
        for (SystemsComponentRow row : projection.components()) {
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (condition == Condition.NOMINAL) {
                nominal++;
            } else if (condition == Condition.DESTROYED) {
                lost = true;
            } else {
                hurt = true;
            }
        }
        int breaches = projection.breaches().size() + projection.omittedBreaches();
        // ADR-0068: a block destroyed outright is hull the ship no longer has — worse than any scratch,
        // and not counted by partial integrity, so it is its own reason the chip is not nominal.
        int destroyed = projection.destroyedBlocks();
        ConsoleState state = breaches > 0 || lost || destroyed > 0 ? ConsoleState.CRITICAL
                : hurt || projection.damagedBlocks() > 0 ? ConsoleState.WARNING : ConsoleState.NORMAL;
        ConsoleText detail = breaches > 0 ? ConsoleText.of("voidcraft.systems.chip.breaches", breaches)
                : destroyed > 0 ? ConsoleText.of("voidcraft.systems.chip.blocks_lost", destroyed)
                : projection.damagedBlocks() > 0
                        ? ConsoleText.of("voidcraft.systems.chip.hits", projection.damagedBlocks())
                : ConsoleText.of("voidcraft.systems.hull.intact");
        if (total == 0) {
            return new Chip(SystemsDisplayMode.DAMAGE, ConsoleText.of("voidcraft.systems.chip.dash"), detail, 0,
                    state == ConsoleState.NORMAL ? ConsoleState.DISABLED : state);
        }
        int permille = SystemsDisplayPresentation.permille(nominal, total);
        return new Chip(SystemsDisplayMode.DAMAGE, percent(permille), detail, permille, state);
    }

    private static Chip air(ShipSystemsProjection projection) {
        List<SystemsCompartmentRow> rooms = projection.compartments();
        if (rooms.isEmpty()) {
            return none(SystemsDisplayMode.ATMOSPHERE, ConsoleText.of("voidcraft.systems.atmos.none"));
        }
        int breathable = 0;
        int lowest = Integer.MAX_VALUE;
        ConsoleState worst = ConsoleState.NORMAL;
        for (SystemsCompartmentRow room : rooms) {
            Air air = SystemsDisplayPresentation.airOf(room);
            if (air == Air.BREATHABLE) {
                breathable++;
            }
            ConsoleState state = SystemsDisplayPresentation.airState(air);
            if (state.ordinal() > worst.ordinal()) {
                worst = state;
            }
            lowest = Math.min(lowest, room.pressurePascals());
        }
        int breaches = projection.breaches().size() + projection.omittedBreaches();
        ConsoleText detail = breaches > 0 ? ConsoleText.of("voidcraft.systems.chip.breaches", breaches)
                : ConsoleText.of("voidcraft.systems.chip.lowest", Math.round(lowest / 100.0) / 10.0);
        if (breaches > 0) {
            worst = ConsoleState.CRITICAL;
        }
        return new Chip(SystemsDisplayMode.ATMOSPHERE, ConsoleText.of("voidcraft.systems.chip.ratio", breathable,
                rooms.size()), detail, SystemsDisplayPresentation.permille(breathable, rooms.size()), worst);
    }

    private static Chip sensors(ShipSystemsProjection projection, Optional<Integer> contacts) {
        // ADR-0068: the figure is the contacts drawn, but the chip's state is the arrays' health too:
        // an empty plot from a ship whose arrays are gone does not mean nothing is out there.
        int arrays = 0;
        int lost = 0;
        int impaired = 0;
        for (SystemsComponentRow row : projection.components()) {
            if (!SystemsDisplayPresentation.isSensorArray(projection.typeOf(row))) {
                continue;
            }
            arrays++;
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (condition == Condition.DESTROYED || condition == Condition.OFFLINE) {
                lost++;
            } else if (condition != Condition.NOMINAL) {
                impaired++;
            }
        }
        if (arrays > 0 && lost == arrays) {
            return new Chip(SystemsDisplayMode.SENSORS, ConsoleText.of("voidcraft.systems.chip.dash"),
                    ConsoleText.of("voidcraft.systems.chip.arrays_lost", lost, arrays), 0, ConsoleState.CRITICAL);
        }
        if (contacts.isEmpty()) {
            return none(SystemsDisplayMode.SENSORS, ConsoleText.of("voidcraft.systems.contacts.no_report"));
        }
        int count = contacts.get();
        if (lost > 0 || impaired > 0) {
            return new Chip(SystemsDisplayMode.SENSORS, ConsoleText.of("voidcraft.systems.chip.count", count),
                    ConsoleText.of("voidcraft.systems.chip.arrays_lost", lost + impaired, arrays),
                    Math.min(ShipSystemsProjection.FULL_PERMILLE, count * 125),
                    lost > 0 ? ConsoleState.CRITICAL : ConsoleState.WARNING);
        }
        return new Chip(SystemsDisplayMode.SENSORS, ConsoleText.of("voidcraft.systems.chip.count", count),
                count == 0 ? ConsoleText.of("voidcraft.systems.contacts.none")
                        : ConsoleText.of("voidcraft.systems.chip.contacts", count),
                Math.min(ShipSystemsProjection.FULL_PERMILLE, count * 125),
                count == 0 ? ConsoleState.NORMAL : ConsoleState.WARNING);
    }

    private static Chip none(SystemsDisplayMode mode, ConsoleText detail) {
        return new Chip(mode, ConsoleText.of("voidcraft.systems.chip.dash"), detail, 0, ConsoleState.DISABLED);
    }

    private static ConsoleText percent(int permille) {
        return ConsoleText.of("voidcraft.systems.chip.percent", permille / 10);
    }
}
