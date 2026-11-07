package dev.voidcraft.contract.systems;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldFaultCode;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The hull's own defenses as the Captain's systems display shows them (ADR-0158): hull polarization section by section,
 * the emitters and cloaking devices where they sit, every breach field, and the stealth field.
 *
 * <p>It is the Defense console's {@code HullFieldReport} at display resolution, as ADR-0061 D2 gives the Captain every
 * other station's state: charges, integrity, heat, load, stability and concealment in
 * {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps, watts at three significant figures, a fault as its code,
 * never free text. Every list has a ceiling and counts what it could not carry.
 *
 * @param polarized whether the crew have polarization switched on
 * @param powerLevel the crew's polarization power level, 1 to 4
 * @param sections the six hull sections, in {@link ShieldRegion} order
 * @param emitters the hull field emitters, at most {@link #MAXIMUM_EMITTERS}
 * @param omittedEmitters emitters beyond the ceiling
 * @param devices the cloaking devices, at most {@link #MAXIMUM_DEVICES}
 * @param omittedDevices devices beyond the ceiling
 * @param fields the breach fields, at most {@link #MAXIMUM_FIELDS}
 * @param omittedFields fields beyond the ceiling
 * @param stealth the stealth field
 * @param demandWatts what the emitters and devices asked for
 * @param servedWatts what they were given
 */
public record SystemsHullDefense(
        boolean polarized,
        int powerLevel,
        List<Section> sections,
        List<Emitter> emitters,
        int omittedEmitters,
        List<Device> devices,
        int omittedDevices,
        List<Field> fields,
        int omittedFields,
        Stealth stealth,
        int demandWatts,
        int servedWatts) {

    /** The most emitters one projection carries. */
    public static final int MAXIMUM_EMITTERS = 12;

    /** The most cloaking devices one projection carries. */
    public static final int MAXIMUM_DEVICES = 6;

    /** The most breach fields one projection carries. */
    public static final int MAXIMUM_FIELDS = 12;

    /** The highest power level. */
    public static final int MAXIMUM_POWER_LEVEL = 4;

    /** Heat, load and the like are reported up to twice their limit; past that the figure means nothing more. */
    public static final int MAXIMUM_OVER_PERMILLE = 2_000;

    /** The longest recovery countdown a field reports, in seconds. */
    public static final int MAXIMUM_RECOVER_SECONDS = 255;

    /** The largest reach or cell count one row reports. */
    public static final int MAXIMUM_SMALL = 255;

    public SystemsHullDefense {
        sections = List.copyOf(Objects.requireNonNull(sections, "sections"));
        emitters = List.copyOf(Objects.requireNonNull(emitters, "emitters"));
        devices = List.copyOf(Objects.requireNonNull(devices, "devices"));
        fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
        Objects.requireNonNull(stealth, "stealth");
        ShipSystemsProjection.requireRange(powerLevel, 1, MAXIMUM_POWER_LEVEL, "powerLevel");
        if (sections.size() != ShieldRegion.values().length) {
            throw new IllegalArgumentException("hull defense reports every section");
        }
        for (int index = 0; index < sections.size(); index++) {
            if (sections.get(index).region() != ShieldRegion.values()[index]) {
                throw new IllegalArgumentException("sections must be in region order");
            }
        }
        ShipSystemsProjection.requireRange(emitters.size(), 0, MAXIMUM_EMITTERS, "emitter rows");
        ShipSystemsProjection.requireRange(devices.size(), 0, MAXIMUM_DEVICES, "device rows");
        ShipSystemsProjection.requireRange(fields.size(), 0, MAXIMUM_FIELDS, "field rows");
        ShipSystemsProjection.requireRange(omittedEmitters, 0, ShipSystemsProjection.MAXIMUM_COUNT,
                "omittedEmitters");
        ShipSystemsProjection.requireRange(omittedDevices, 0, ShipSystemsProjection.MAXIMUM_COUNT, "omittedDevices");
        ShipSystemsProjection.requireRange(omittedFields, 0, ShipSystemsProjection.MAXIMUM_COUNT, "omittedFields");
        if (omittedEmitters > 0 && emitters.size() < MAXIMUM_EMITTERS
                || omittedDevices > 0 && devices.size() < MAXIMUM_DEVICES
                || omittedFields > 0 && fields.size() < MAXIMUM_FIELDS) {
            throw new IllegalArgumentException("a list only omits rows once it is full");
        }
        ShipSystemsProjection.requireRange(demandWatts, 0, Integer.MAX_VALUE, "demandWatts");
        ShipSystemsProjection.requireRange(servedWatts, 0, Integer.MAX_VALUE, "servedWatts");
    }

    /**
     * The lowest charge of any section that holds polarization now, the figure the display leads with.
     *
     * @return the lowest charge in permille, or empty when no section is polarized
     */
    public Optional<Integer> lowestCharge() {
        int lowest = Integer.MAX_VALUE;
        for (Section section : sections) {
            if (section.state() != SectionState.OFF) {
                lowest = Math.min(lowest, section.chargePermille());
            }
        }
        return lowest == Integer.MAX_VALUE ? Optional.empty() : Optional.of(lowest);
    }

    /** @return how many emitters are working */
    public int emittersOnline() {
        int count = 0;
        for (Emitter emitter : emitters) {
            if (emitter.online()) {
                count++;
            }
        }
        return count;
    }

    /** @return how many breach fields stand in her hull now: forming, holding or unstable */
    public int fieldsUp() {
        int count = 0;
        for (Field field : fields) {
            if (field.phase().hasBlocks()) {
                count++;
            }
        }
        return count;
    }

    /**
     * One hull section.
     *
     * @param region the section, named as the shield faces are
     * @param state what it is doing
     * @param chargePermille its charge against its capacity now
     * @param paused whether a recent hit has paused its restoring
     * @param coveragePermille how much of its exterior a working emitter reaches
     */
    public record Section(ShieldRegion region, SectionState state, int chargePermille, boolean paused,
            int coveragePermille) {

        public Section {
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(state, "state");
            ShipSystemsProjection.requirePermille(chargePermille, "chargePermille");
            ShipSystemsProjection.requirePermille(coveragePermille, "coveragePermille");
        }
    }

    /**
     * One hull field emitter.
     *
     * @param cell its ship-local cell
     * @param grade its class
     * @param online whether it is working
     * @param tripped whether it has shut itself off to cool
     * @param heatPermille its heat on its ladder's 0 to 1,000 scale (it trips before 1,000)
     * @param reach how far over the hull it reaches, in blocks
     * @param fields how many breach fields it holds up
     */
    public record Emitter(BlockCell cell, ComponentGrade grade, boolean online, boolean tripped, int heatPermille,
            int reach, int fields) {

        public Emitter {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(grade, "grade");
            ShipSystemsProjection.requireRange(heatPermille, 0, MAXIMUM_OVER_PERMILLE, "heatPermille");
            ShipSystemsProjection.requireRange(reach, 0, MAXIMUM_SMALL, "reach");
            ShipSystemsProjection.requireRange(fields, 0, MAXIMUM_SMALL, "fields");
        }
    }

    /**
     * One cloaking device.
     *
     * @param cell its ship-local cell
     * @param grade its class
     * @param online whether it is working
     * @param tripped whether it has shut itself off to cool
     * @param heatPermille its heat on its ladder's 0 to 1,000 scale (it trips before 1,000)
     */
    public record Device(BlockCell cell, ComponentGrade grade, boolean online, boolean tripped, int heatPermille) {

        public Device {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(grade, "grade");
            ShipSystemsProjection.requireRange(heatPermille, 0, MAXIMUM_OVER_PERMILLE, "heatPermille");
        }
    }

    /**
     * One breach field.
     *
     * @param id its id on the ship
     * @param phase where it is in its life
     * @param cells how many cells it holds, capped at {@link #MAXIMUM_SMALL}
     * @param integrityPermille its integrity against its full integrity
     * @param recoverSeconds for a collapsed field, the seconds until it may form again; otherwise 0
     * @param bounds the box its cells fill, when it has cells to place
     */
    public record Field(int id, BreachFieldPhase phase, int cells, int integrityPermille, int recoverSeconds,
            Optional<BlockRegion> bounds) {

        public Field {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(bounds, "bounds");
            ShipSystemsProjection.requireRange(id, 0, ShipSystemsProjection.MAXIMUM_COUNT, "id");
            ShipSystemsProjection.requireRange(cells, 0, MAXIMUM_SMALL, "cells");
            ShipSystemsProjection.requirePermille(integrityPermille, "integrityPermille");
            ShipSystemsProjection.requireRange(recoverSeconds, 0, MAXIMUM_RECOVER_SECONDS, "recoverSeconds");
        }
    }

    /**
     * The stealth field.
     *
     * @param mode its mode
     * @param phase its phase
     * @param progressPermille how far through a timed phase
     * @param loadPermille the engines' load on it against the devices' rating
     * @param stabilityPermille how stable it is
     * @param concealmentPermille how much of a sensor return it takes away
     * @param ratingKilonewtons the summed rating of its working devices
     * @param weaponsLocked whether weapons are refused now
     * @param lastFault why it last dropped or was refused, when it has
     */
    public record Stealth(StealthMode mode, StealthPhase phase, int progressPermille, int loadPermille,
            int stabilityPermille, int concealmentPermille, int ratingKilonewtons, boolean weaponsLocked,
            Optional<HullFieldFaultCode> lastFault) {

        public Stealth {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(lastFault, "lastFault");
            ShipSystemsProjection.requirePermille(progressPermille, "progressPermille");
            ShipSystemsProjection.requireRange(loadPermille, 0, MAXIMUM_OVER_PERMILLE, "loadPermille");
            ShipSystemsProjection.requirePermille(stabilityPermille, "stabilityPermille");
            ShipSystemsProjection.requirePermille(concealmentPermille, "concealmentPermille");
            ShipSystemsProjection.requireRange(ratingKilonewtons, 0, ShipSystemsProjection.MAXIMUM_COUNT,
                    "ratingKilonewtons");
        }

        /** @return whether the field is doing anything: any phase but OFF */
        public boolean engaged() {
            return phase != StealthPhase.OFF;
        }

        /** The field when there is none. */
        public static Stealth off() {
            return new Stealth(StealthMode.OFF, StealthPhase.OFF, 0, 0, ShipSystemsProjection.FULL_PERMILLE, 0, 0,
                    false, Optional.empty());
        }
    }
}
