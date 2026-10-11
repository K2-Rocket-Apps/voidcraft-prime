package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The live thermal and launch state of every electronic-warfare emitter the server is running.
 *
 * <p>This is the state {@code EwarExtension} deliberately does not persist: heat and the launch
 * cooldown change every tick, and writing them back through the component registry would bump a
 * revision and dirty a ship twenty times a second for every emitter on every hull. Holding them
 * here costs one small map entry per emitter and no persistence traffic at all, and a server that
 * was down is a server whose emitters cooled.
 *
 * <p>Entries are seeded from the emitter's commanded mode the first time the system sees it, and a
 * mode change replaces the entry's mode <em>without shedding its heat</em> — dropping to
 * {@link EwarMode#STANDBY} and back must not be a way to dump heat, or the thermal budget becomes
 * a button-mashing exercise rather than a decision.
 *
 * <p>The store is bounded by {@link #retainOnly}, which {@link EwarSystem#solve} calls for every
 * hull it visits with that hull's live emitter set. Without it the map grows by one entry every
 * time an emitter is destroyed and rebuilt — a server-side store a player grows simply by playing.
 * Scoping the retention by ship is what makes it safe: a solve only ever sees one hull's emitters,
 * so a global retain would evict every other ship's state on every tick. This is the same defect
 * {@code SensorArrayRuntime} was fixed for, and the fix is deliberately the same shape.
 */
public final class EwarEmitterRuntime {

    private final Map<ShipKey, Map<ComponentKey, EmitterState>> states = new LinkedHashMap<>();

    /** Read-only committed presentation; unlike stateOf this neither seeds nor remodes an emitter. */
    public Optional<EmitterState> peek(ShipKey ship, ComponentKey emitter) {
        Map<ComponentKey, EmitterState> hull = states.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? Optional.empty()
                : Optional.ofNullable(hull.get(Objects.requireNonNull(emitter, "emitter")));
    }

    /**
     * One emitter's live state.
     *
     * @param mode the mode it is currently running in
     * @param heat its accumulated heat, non-negative
     * @param lastLaunchAt when it last put a projection out, empty when it never has
     */
    public record EmitterState(EwarMode mode, int heat, Optional<TickStamp> lastLaunchAt) {

        public EmitterState {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(lastLaunchAt, "lastLaunchAt");
            if (heat < 0) {
                throw new IllegalArgumentException("heat must not be negative, got " + heat);
            }
        }

        /**
         * A cool emitter that has never launched anything.
         *
         * @param mode the commanded mode
         * @return the seeded state
         */
        public static EmitterState idle(EwarMode mode) {
            return new EmitterState(mode, 0, Optional.empty());
        }

        /**
         * The same emitter in another mode, carrying its heat and its cooldown across.
         *
         * @param next the newly commanded mode
         * @return the remoded state
         */
        public EmitterState inMode(EwarMode next) {
            Objects.requireNonNull(next, "next");
            return new EmitterState(next, heat, lastLaunchAt);
        }

        /**
         * The same emitter at another heat.
         *
         * @param next the new heat, non-negative
         * @return the reheated state
         */
        public EmitterState withHeat(int next) {
            return new EmitterState(mode, next, lastLaunchAt);
        }

        /**
         * The same emitter, having just launched.
         *
         * @param when the tick the launch happened on
         * @return the state carrying the new cooldown origin
         */
        public EmitterState launchedAt(TickStamp when) {
            Objects.requireNonNull(when, "when");
            return new EmitterState(mode, heat, Optional.of(when));
        }

        /**
         * Whether this emitter's launch cooldown has elapsed.
         *
         * @param now the current tick
         * @param intervalTicks the tuned cooldown between launches, positive
         * @return true when it may launch again
         */
        public boolean readyToLaunchAt(TickStamp now, int intervalTicks) {
            Objects.requireNonNull(now, "now");
            if (intervalTicks < 1) {
                throw new IllegalArgumentException(
                        "intervalTicks must be positive, got " + intervalTicks);
            }
            return lastLaunchAt
                    .map(last -> now.tick() - last.tick() >= intervalTicks)
                    .orElse(true);
        }
    }

    /**
     * One emitter's live state, seeded cool in its commanded mode when first seen.
     *
     * @param ship the hull the emitter is installed on
     * @param emitter the emitter
     * @param commanded the mode its persisted extension carries
     * @return the live state
     */
    public EmitterState stateOf(ShipKey ship, ComponentKey emitter, EwarMode commanded) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(commanded, "commanded");
        Map<ComponentKey, EmitterState> hull =
                states.computeIfAbsent(ship, key -> new LinkedHashMap<>());
        EmitterState held = hull.get(emitter);
        if (held == null) {
            EmitterState seeded = EmitterState.idle(commanded);
            hull.put(emitter, seeded);
            return seeded;
        }
        if (held.mode() == commanded) {
            return held;
        }
        EmitterState remoded = held.inMode(commanded);
        hull.put(emitter, remoded);
        return remoded;
    }

    /**
     * Replaces one emitter's live state.
     *
     * @param ship the hull the emitter is installed on
     * @param emitter the emitter
     * @param state the new state
     */
    public void put(ShipKey ship, ComponentKey emitter, EmitterState state) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(emitter, "emitter");
        Objects.requireNonNull(state, "state");
        states.computeIfAbsent(ship, key -> new LinkedHashMap<>()).put(emitter, state);
    }

    /**
     * Drops every emitter of one hull that is no longer installed on it.
     *
     * @param ship the hull the solve has just resolved
     * @param live the emitters that still exist on it
     * @return how many entries were dropped
     */
    public int retainOnly(ShipKey ship, Set<ComponentKey> live) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(live, "live");
        Map<ComponentKey, EmitterState> hull = states.get(ship);
        if (hull == null) {
            return 0;
        }
        int before = hull.size();
        hull.keySet().retainAll(live);
        if (hull.isEmpty()) {
            states.remove(ship);
        }
        return before - hull.size();
    }

    /**
     * Forgets a whole hull's emitters, for a ship that is no longer addressable at all.
     *
     * @param ship the hull
     * @return how many entries were dropped
     */
    public int forgetShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Map<ComponentKey, EmitterState> hull = states.remove(ship);
        return hull == null ? 0 : hull.size();
    }

    /** @return how many emitters are currently tracked, across every hull */
    public int size() {
        int size = 0;
        for (Map<ComponentKey, EmitterState> hull : states.values()) {
            size += hull.size();
        }
        return size;
    }
}
