package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorMode;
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
 * <p>The map is bounded by {@link #retainOnly}: arrays that no longer exist are forgotten on the
 * sweep's own schedule, so a server that has destroyed and rebuilt a thousand dishes does not
 * accumulate a thousand dead entries.
 */
public final class SensorArrayRuntime {

    private final Map<ComponentKey, SensorArrayState> states = new LinkedHashMap<>();

    /**
     * The live state of one array, seeded cool and ready in its commanded mode when first seen.
     *
     * @param array the array
     * @param commanded the mode its persisted extension carries
     * @return the live state
     */
    public SensorArrayState stateOf(ComponentKey array, SensorMode commanded) {
        Objects.requireNonNull(array, "array");
        Objects.requireNonNull(commanded, "commanded");
        SensorArrayState held = states.get(array);
        if (held == null) {
            SensorArrayState seeded = SensorArrayState.idle(commanded);
            states.put(array, seeded);
            return seeded;
        }
        if (held.mode() == commanded) {
            return held;
        }
        SensorArrayState remoded = held.inMode(commanded);
        states.put(array, remoded);
        return remoded;
    }

    /**
     * Replaces one array's live state.
     *
     * @param array the array
     * @param state the new state
     */
    public void put(ComponentKey array, SensorArrayState state) {
        Objects.requireNonNull(array, "array");
        Objects.requireNonNull(state, "state");
        states.put(array, state);
    }

    /**
     * Drops every array that is not in the live set.
     *
     * @param live the arrays that still exist
     * @return how many entries were dropped
     */
    public int retainOnly(Set<ComponentKey> live) {
        Objects.requireNonNull(live, "live");
        int before = states.size();
        states.keySet().retainAll(live);
        return before - states.size();
    }

    /**
     * Forgets one array.
     *
     * @param array the array
     */
    public void forget(ComponentKey array) {
        Objects.requireNonNull(array, "array");
        states.remove(array);
    }

    /** @return how many arrays are currently tracked */
    public int size() {
        return states.size();
    }
}
