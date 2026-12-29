package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The live thermal and cadence state of every sensor array the server is currently sweeping.
 *
 * <p>This is the state {@code SensorExtension} deliberately does not persist: heat and the revisit
 * countdown change every tick, and writing them back through the component registry would bump a
 * revision and dirty a ship twenty times a second for every dish on every hull. Holding them here
 * costs one small map entry per array and no persistence traffic at all.
 *
 * <p>Entries are seeded from the array's commanded mode the first time the sweep sees it, and a
 * mode change replaces the entry's mode without shedding its heat — switching to
 * {@link SensorMode#PASSIVE} and back must not be a way to dump heat, or the thermal budget
 * becomes a button-mashing exercise rather than a decision.
 *
 * <p>The store is bounded by {@link #retainOnly}, which the sweep calls for every hull it visits
 * with that hull's live array set. Without it the map grows by one entry every time a dish is
 * destroyed and rebuilt — a server-side store a player can grow simply by playing. Scoping it by
 * ship is what makes that retention safe: a sweep only ever sees one hull's arrays at a time, so a
 * global retain would evict every other ship's state on every tick.
 */
public final class SensorArrayRuntime {

    private final Map<ShipKey, Map<ComponentKey, SensorArrayState>> states = new LinkedHashMap<>();
    private final SurveyArrayLoans loans = new SurveyArrayLoans();

    /** The sweep's transient survey reservations, lost on restart like heat and cadence. */
    public SurveyArrayLoans surveyLoans() {
        return loans;
    }

    /**
     * The live state of one array, seeded cool and ready in its commanded mode when first seen.
     *
     * @param ship the hull the array is installed on
     * @param array the array
     * @param commanded the mode its persisted extension carries
     * @return the live state
     */
    public SensorArrayState stateOf(ShipKey ship, ComponentKey array, SensorMode commanded) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(array, "array");
        Objects.requireNonNull(commanded, "commanded");
        if (loans.borrowed(array)) {
            commanded = SensorMode.FOCUSED;
        }
        Map<ComponentKey, SensorArrayState> hull =
                states.computeIfAbsent(ship, key -> new LinkedHashMap<>());
        SensorArrayState held = hull.get(array);
        if (held == null) {
            SensorArrayState seeded = SensorArrayState.idle(commanded);
            hull.put(array, seeded);
            return seeded;
        }
        if (held.mode() == commanded) {
            return held;
        }
        SensorArrayState remoded = held.inMode(commanded);
        hull.put(array, remoded);
        return remoded;
    }

    /**
     * One array's live state as the sweep last left it, without seeding one: for a reader such as
     * {@code inspect sensors}, which must not change what the next sweep sees.
     *
     * @param ship the hull the array is installed on
     * @param array the array
     * @return its state, or empty when no sweep has resolved it yet
     */
    public java.util.Optional<SensorArrayState> peek(ShipKey ship, ComponentKey array) {
        Map<ComponentKey, SensorArrayState> hull = states.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? java.util.Optional.empty()
                : java.util.Optional.ofNullable(hull.get(Objects.requireNonNull(array, "array")));
    }

    /**
     * Replaces one array's live state.
     *
     * @param ship the hull the array is installed on
     * @param array the array
     * @param state the new state
     */
    public void put(ShipKey ship, ComponentKey array, SensorArrayState state) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(array, "array");
        Objects.requireNonNull(state, "state");
        states.computeIfAbsent(ship, key -> new LinkedHashMap<>()).put(array, state);
    }

    /**
     * Drops every array of one hull that is no longer installed on it.
     *
     * @param ship the hull the sweep has just resolved
     * @param live the arrays that still exist on it
     * @return how many entries were dropped
     */
    public int retainOnly(ShipKey ship, Set<ComponentKey> live) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(live, "live");
        Map<ComponentKey, SensorArrayState> hull = states.get(ship);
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
     * Forgets a whole hull's arrays, for a ship that is no longer addressable at all.
     *
     * @param ship the hull
     * @return how many entries were dropped
     */
    public int forgetShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        loans.forgetShip(ship);
        Map<ComponentKey, SensorArrayState> hull = states.remove(ship);
        return hull == null ? 0 : hull.size();
    }

    /** @return how many arrays are currently tracked, across every hull */
    public int size() {
        int size = 0;
        for (Map<ComponentKey, SensorArrayState> hull : states.values()) {
            size += hull.size();
        }
        return size;
    }
}
