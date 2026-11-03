package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The crew's whole picture of one ship's hull fields (ADR-0148 D9): what the Defense console shows and what
 * {@code /voidcraftdev inspect defense} prints. Never sent to anyone but a seat at her Defense console.
 *
 * @param ship the ship
 * @param polarized whether polarization is on
 * @param powerLevel the crew's power level
 * @param sections each section in detail
 * @param emitters every emitter
 * @param devices every cloaking device
 * @param fields every breach field
 * @param stealth the stealth field
 * @param demandWatts what the emitters and devices asked for this tick
 * @param servedWatts what they were given
 * @param shellCells exterior cells the last scan found, zero before the first
 * @param shellScanning whether the exterior is being rebuilt
 * @param warnings the newest warnings, newest first
 */
public record HullFieldReport(
        ShipKey ship,
        boolean polarized,
        int powerLevel,
        Map<ShieldRegion, Section> sections,
        List<Emitter> emitters,
        List<Device> devices,
        List<Field> fields,
        Stealth stealth,
        int demandWatts,
        int servedWatts,
        int shellCells,
        boolean shellScanning,
        List<String> warnings) {

    public HullFieldReport {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(stealth, "stealth");
        sections = Map.copyOf(Objects.requireNonNull(sections, "sections"));
        emitters = List.copyOf(Objects.requireNonNull(emitters, "emitters"));
        devices = List.copyOf(Objects.requireNonNull(devices, "devices"));
        fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
        warnings = List.copyOf(Objects.requireNonNull(warnings, "warnings"));
    }

    /**
     * One section.
     *
     * @param state its state
     * @param charge its charge
     * @param capacity its capacity now
     * @param regenPerTick what it restores a tick now
     * @param paused whether a recent hit has paused its regeneration
     * @param coveredCells its exterior cells some working emitter covers
     * @param exteriorCells its exterior cells
     */
    public record Section(SectionState state, int charge, int capacity, double regenPerTick, boolean paused,
            int coveredCells, int exteriorCells) {
        public Section {
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * One emitter.
     *
     * @param cell its cell
     * @param grade its class
     * @param online whether it is working
     * @param heat its heat
     * @param tripped whether it has tripped on heat
     * @param demandWatts what it asked for
     * @param servedWatts what it was given
     * @param coveredCells exterior cells it covers
     * @param fields breach fields it is holding
     */
    public record Emitter(BlockCell cell, ComponentGrade grade, boolean online, int heat, boolean tripped,
            int demandWatts, int servedWatts, int coveredCells, int fields) {
        public Emitter {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(grade, "grade");
        }
    }

    /**
     * One cloaking device.
     *
     * @param cell its cell
     * @param grade its class
     * @param online whether it is working
     * @param heat its heat
     * @param tripped whether it has tripped on heat
     * @param demandWatts what it asked for
     * @param servedWatts what it was given
     */
    public record Device(BlockCell cell, ComponentGrade grade, boolean online, int heat, boolean tripped,
            int demandWatts, int servedWatts) {
        public Device {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(grade, "grade");
        }
    }

    /**
     * One breach field.
     *
     * @param id its id
     * @param phase its phase
     * @param cells how many cells it spans
     * @param integrity its integrity
     * @param maxIntegrity its full integrity
     * @param recoverInTicks ticks until a collapsed field may re-form, zero otherwise
     * @param emitter the responsible emitter's cell
     * @param lastFault why it last failed, if it has
     */
    public record Field(int id, BreachFieldPhase phase, int cells, int integrity, int maxIntegrity,
            int recoverInTicks, BlockCell emitter, String lastFault) {
        public Field {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(lastFault, "lastFault");
        }
    }

    /**
     * The stealth field.
     *
     * @param mode its mode
     * @param phase its phase
     * @param progressPermille how far through a timed phase, 0..1000
     * @param loadPermille engine load on it
     * @param stabilityPermille how stable it is
     * @param concealmentPermille how much of a sensor return it takes away
     * @param ratingNewtons the summed rating of its working devices
     * @param weaponsLocked whether weapons are refused now
     * @param lastFault why it last dropped or was refused, empty string when never
     */
    public record Stealth(StealthMode mode, StealthPhase phase, int progressPermille, int loadPermille,
            int stabilityPermille, int concealmentPermille, double ratingNewtons, boolean weaponsLocked,
            String lastFault) {
        public Stealth {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(lastFault, "lastFault");
        }
    }
}
