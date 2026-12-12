package dev.voidcraft.client.hullfield;

import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.contract.hullfield.OccupancyProjection;
import dev.voidcraft.contract.hullfield.StealthListProjection;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Everything this client has been told about hull fields (ADR-0148 D10), on the render thread: the stealth list of
 * its dimension, each nearby ship's state, its own occupancy, and the recent moments it is still drawing. It holds and
 * answers; it decides nothing the server did not say.
 *
 * <p>Times arrive as ages; each is turned into this client's own tick at receipt, so a phase or a formation advances
 * here by this client's clock between the server's messages. Every collection is bounded.
 */
public final class HullFieldClientStore {

    /** The most ships whose state is held. */
    public static final int MAX_SHIPS = 128;
    /**
     * The most moments being drawn at once. Each lasts {@link #EFFECT_TICKS}, so this holds more than eight a tick of
     * sustained fire; the renderer draws them in batches on the GPU, so none is dropped for its own cost (Issue #600).
     */
    public static final int MAX_EFFECTS = 256;
    /** How long a moment is drawn. */
    public static final int EFFECT_TICKS = 30;
    /** How long a state the server stopped refreshing is kept: the server sends one every 40 ticks. */
    public static final int STATE_STALE_TICKS = 200;

    /** One stealthed ship, with its phase start in this client's clock. */
    public record Stealth(long engineId, StealthMode mode, StealthPhase phase, long phaseStart, int phaseTicks) {

        /**
         * @param clientTick this client's tick now
         * @return ticks into the phase
         */
        public long phaseAge(long clientTick) {
            return Math.max(0L, clientTick - phaseStart);
        }
    }

    /** One ship's state, with the moments it carries turned into this client's clock. */
    public record State(HullFieldStateProjection projection, long receivedTick) {

        /**
         * @param age an age the projection carries
         * @return the client tick it names
         */
        public long startOf(int age) {
            return receivedTick - age;
        }
    }

    /** One moment being drawn. */
    public record Effect(HullFieldEventProjection event, long startTick) {
    }

    private final Map<Long, Stealth> stealth = new HashMap<>();
    private final LinkedHashMap<Long, State> states = new LinkedHashMap<>(16, 0.75f, true);
    private final List<Effect> effects = new ArrayList<>();
    private OccupancyProjection occupancy = new OccupancyProjection(OptionalLong.empty(), List.of());
    private long changes;

    /**
     * The dimension's stealth list, replacing the last one.
     *
     * @param list the list
     * @param clientTick this client's tick at receipt
     */
    public void onStealth(StealthListProjection list, long clientTick) {
        Objects.requireNonNull(list, "list");
        stealth.clear();
        for (StealthListProjection.Entry entry : list.entries()) {
            stealth.put(entry.engineId(), new Stealth(entry.engineId(), entry.mode(), entry.phase(),
                    clientTick - entry.phaseAge(), entry.phaseTicks()));
        }
        changes++;
    }

    /**
     * One ship's state.
     *
     * @param state the state
     * @param clientTick this client's tick at receipt
     */
    public void onState(HullFieldStateProjection state, long clientTick) {
        Objects.requireNonNull(state, "state");
        states.put(state.engineId(), new State(state, clientTick));
        while (states.size() > MAX_SHIPS) {
            Iterator<Long> eldest = states.keySet().iterator();
            eldest.next();
            eldest.remove();
        }
        // A state also says whether she is stealthed: it corrects the list between its own messages.
        if (state.mode() != StealthMode.OFF && state.phase() != StealthPhase.OFF
                && state.phase() != StealthPhase.SHIELDS_DROPPING && state.phase() != StealthPhase.RECOVERY) {
            stealth.put(state.engineId(), new Stealth(state.engineId(), state.mode(), state.phase(),
                    clientTick - state.phaseAge(), state.phaseTicks()));
        } else {
            stealth.remove(state.engineId());
        }
        changes++;
    }

    /**
     * This player's own occupancy.
     *
     * @param answer the server's answer
     */
    public void onOccupancy(OccupancyProjection answer) {
        occupancy = Objects.requireNonNull(answer, "answer");
        changes++;
    }

    /**
     * One moment to draw.
     *
     * @param event the moment
     * @param clientTick this client's tick at receipt
     */
    public void onEvent(HullFieldEventProjection event, long clientTick) {
        Objects.requireNonNull(event, "event");
        if (effects.size() >= MAX_EFFECTS) {
            effects.remove(0);
        }
        effects.add(new Effect(event, clientTick));
    }

    /**
     * Drops moments that have finished and states the server stopped refreshing.
     *
     * @param clientTick this client's tick now
     */
    public void prune(long clientTick) {
        effects.removeIf(effect -> clientTick - effect.startTick() > EFFECT_TICKS);
        states.values().removeIf(state -> clientTick - state.receivedTick() > STATE_STALE_TICKS);
    }

    /** Forgets everything: a disconnect, or a change of world. */
    public void reset() {
        stealth.clear();
        states.clear();
        effects.clear();
        occupancy = new OccupancyProjection(OptionalLong.empty(), List.of());
        changes++;
    }

    /**
     * @param engineId a ship
     * @return her stealth entry, empty when she is not stealthed
     */
    public Optional<Stealth> stealth(long engineId) {
        return Optional.ofNullable(stealth.get(engineId));
    }

    /** @return every stealthed ship this client knows of */
    public Collection<Stealth> stealthed() {
        return List.copyOf(stealth.values());
    }

    /**
     * @param engineId a ship
     * @return her last state, empty when none is held
     */
    public Optional<State> state(long engineId) {
        return Optional.ofNullable(states.get(engineId));
    }

    /** @return the ships whose state is held */
    public Set<Long> ships() {
        return Set.copyOf(states.keySet());
    }

    /** @return the moments being drawn, oldest first */
    public List<Effect> effects() {
        return List.copyOf(effects);
    }

    /**
     * @param engineId a ship
     * @return whether the server counts this player aboard her
     */
    public boolean aboard(long engineId) {
        return occupancy.aboard().isPresent() && occupancy.aboard().getAsLong() == engineId;
    }

    /** @return the ship the server counts this player aboard, if any */
    public OptionalLong aboard() {
        return occupancy.aboard();
    }

    /**
     * @param engineId a ship
     * @return whether the server lets this player see her outline from outside
     */
    public boolean outlineAuthorised(long engineId) {
        return occupancy.outline().contains(engineId);
    }

    /**
     * How one ship is drawn for this player now.
     *
     * @param engineId the ship
     * @param clientTick this client's tick now
     * @return the mode
     */
    public CloakVisibility.Mode mode(long engineId, long clientTick) {
        Stealth entry = stealth.get(engineId);
        if (entry == null) {
            return CloakVisibility.Mode.NORMAL;
        }
        return CloakVisibility.modeOf(entry.mode(), entry.phase(), entry.phaseAge(clientTick), entry.phaseTicks(),
                aboard(engineId));
    }

    /** @return a count that rises with every change to what is held, so a renderer can tell a frame is stale */
    public long changes() {
        return changes;
    }
}
