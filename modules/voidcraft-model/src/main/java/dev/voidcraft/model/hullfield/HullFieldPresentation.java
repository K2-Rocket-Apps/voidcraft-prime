package dev.voidcraft.model.hullfield;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a client is told about one ship's hull fields so it can draw them (ADR-0148 D8, D9): only what an observer
 * could see on the hull. Section charge is a coarse band, never a number, and the console's detail is a separate
 * seat-only view.
 *
 * <p>The server builds one per ship; the replication decides who gets which parts (a stealthed ship's breach fields
 * reach only her occupants).
 *
 * @param ship the ship
 * @param stealthMode the stealth field's mode
 * @param stealthPhase its phase
 * @param phaseStartTick the server tick its phase began
 * @param phaseTicks how long the phase lasts, zero when it has no set length
 * @param polarized whether polarization is switched on
 * @param sections each section's state and band
 * @param emitters every working or failing emitter the client draws energy from
 * @param fields every breach field with blocks
 */
public record HullFieldPresentation(
        ShipKey ship,
        StealthMode stealthMode,
        StealthPhase stealthPhase,
        long phaseStartTick,
        int phaseTicks,
        boolean polarized,
        Map<ShieldRegion, Section> sections,
        List<Emitter> emitters,
        List<Field> fields) {

    public HullFieldPresentation {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(stealthMode, "stealthMode");
        Objects.requireNonNull(stealthPhase, "stealthPhase");
        sections = Map.copyOf(Objects.requireNonNull(sections, "sections"));
        emitters = List.copyOf(Objects.requireNonNull(emitters, "emitters"));
        fields = List.copyOf(Objects.requireNonNull(fields, "fields"));
    }

    /**
     * One section as an observer sees it.
     *
     * @param state what it is doing
     * @param band how full it looks
     */
    public record Section(SectionState state, HullFieldBand band) {
        public Section {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(band, "band");
        }
    }

    /**
     * One emitter, for the spread animation.
     *
     * @param cell its ship-local cell
     * @param grade its class
     * @param online whether it is energised and served
     * @param activationTick the server tick its energy began to spread, or {@code -1} when it is not
     * @param radius how far over the hull it reaches
     */
    public record Emitter(BlockCell cell, ComponentGrade grade, boolean online, long activationTick, int radius) {
        public Emitter {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(grade, "grade");
        }
    }

    /**
     * One breach field, for its projection, spread, steady glow and failure.
     *
     * @param id the field's id on its ship
     * @param nonce changes every time the field forms again, so a client restarts the animation
     * @param phase where it is in its life
     * @param band its integrity band
     * @param emitter the responsible emitter's cell, where the projection starts
     * @param arrival the cell the projection reaches first
     * @param formStartTick the server tick formation began
     * @param formTicks how long formation takes in all
     * @param projectionTicks how much of that the projection takes
     * @param cells its cells, each with its spread delay in ticks after the projection arrives
     */
    public record Field(int id, long nonce, BreachFieldPhase phase, HullFieldBand band, BlockCell emitter,
            BlockCell arrival, long formStartTick, int formTicks, int projectionTicks, Map<BlockCell, Integer> cells) {
        public Field {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(band, "band");
            Objects.requireNonNull(emitter, "emitter");
            Objects.requireNonNull(arrival, "arrival");
            cells = Map.copyOf(Objects.requireNonNull(cells, "cells"));
        }
    }

    /**
     * Whether the stealth field hides the ship from outsiders now.
     *
     * @return true when a cloak is past the midpoint of engaging, up, or not yet past the midpoint of dropping
     */
    public boolean hidesHull() {
        return stealthMode != StealthMode.OFF && (stealthPhase == StealthPhase.ENGAGING
                || stealthPhase == StealthPhase.ACTIVE || stealthPhase == StealthPhase.DISENGAGING);
    }
}
