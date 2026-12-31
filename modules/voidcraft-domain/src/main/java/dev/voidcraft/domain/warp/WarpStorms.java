package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.warp.WarpHazards.Kind;
import dev.voidcraft.domain.warp.WarpHazards.Planned;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * The turbulence each ship in transit meets, tick by tick (the owner's order of 2026-12-29): warned of, struck three
 * times, and got through, by {@link WarpTurbulence}'s timeline. A ship of a group is timed by the group's leader, so
 * every ship of it is warned on the same tick with the same seed.
 *
 * <p>Held in memory. A turbulence is met once: its warning is given on its own tick, or not at all. One whose warning
 * tick was at or before the clock a save was loaded at is never met again ({@link Beat#LOST}), so a restart cannot
 * strike twice; its blows that landed before the save are in her saved heat, and the rest do not land. A blow not
 * stepped on its tick (her chunk was slow) lands on the next tick that is, so a turbulence met is always all its heat.
 *
 * <p>Pure; no Minecraft or engine type.
 */
public final class WarpStorms {

    /** What happens on a tick. */
    public enum Beat {
        /** Her crew are warned it is ahead. */
        WARN,
        /** One of its blows lands, with its share of the heat. */
        BLOW,
        /** Nothing of it is left. */
        THROUGH,
        /** Her trip is too short for it: it is left out. */
        LEFT_OUT,
        /** Its warning's tick went by unmet (a restart, or she was not stepped on it): it is not met. */
        LOST
    }

    /**
     * @param beat what happens
     * @param hazard the hazard's id
     * @param storm its timeline and seed; for {@link Beat#LEFT_OUT}, one at tick 0 with its seed and heat
     * @param blow which blow, for {@link Beat#BLOW}; -1 otherwise
     * @param heat the heat that lands now, millionths of the coils' limit; zero but for a blow
     */
    public record Moment(Beat beat, String hazard, WarpTurbulence.Storm storm, int blow, int heat) {
        public Moment {
            Objects.requireNonNull(beat, "beat");
            Objects.requireNonNull(hazard, "hazard");
            Objects.requireNonNull(storm, "storm");
        }
    }

    private record Met(ShipKey ship, long request, String hazard) {
    }

    private static final class Running {
        private final String hazard;
        private final WarpTurbulence.Storm storm;
        private int landed;

        private Running(String hazard, WarpTurbulence.Storm storm) {
            this.hazard = hazard;
            this.storm = storm;
        }
    }

    private final Set<Met> met = new HashSet<>();
    private final Map<ShipKey, List<Running>> running = new HashMap<>();
    private long loadedAt = Long.MIN_VALUE;

    /**
     * A save was loaded: every turbulence whose warning tick is at or before its clock is not met again.
     *
     * @param clock the saved clock
     */
    public void loaded(long clock) {
        loadedAt = clock;
    }

    /**
     * @param ship the ship
     * @param timedBy the record she is timed by: her own, or her group leader's
     * @param lastSnap the tick the last ship timed by it snapped into the lane
     * @param plan the hazards planned on that record's lane, from its request
     * @param clock the tick
     * @return what happens to her on this tick, in order
     */
    public List<Moment> tick(ShipKey ship, WarpRecord timedBy, long lastSnap, List<Planned> plan, long clock) {
        Objects.requireNonNull(ship, "ship");
        List<Moment> moments = new ArrayList<>();
        for (Planned hazard : plan) {
            if (hazard.spec().kind() != Kind.TURBULENCE) {
                continue;
            }
            Met key = new Met(ship, timedBy.request(), hazard.spec().id());
            if (met.contains(key)) {
                continue;
            }
            long seed = WarpTurbulence.seed(timedBy.request(), hazard.spec().id());
            OptionalLong warn = warnTick(timedBy, lastSnap, hazard);
            if (warn.isEmpty()) {
                met.add(key);
                moments.add(new Moment(Beat.LEFT_OUT, hazard.spec().id(), new WarpTurbulence.Storm(0, seed,
                        hazard.spec().magnitude()), -1, 0));
                continue;
            }
            WarpTurbulence.Storm storm = new WarpTurbulence.Storm(warn.getAsLong(), seed, hazard.spec().magnitude());
            if (warn.getAsLong() <= loadedAt || warn.getAsLong() < clock) {
                met.add(key);
                moments.add(new Moment(Beat.LOST, hazard.spec().id(), storm, -1, 0));
            } else if (warn.getAsLong() == clock) {
                met.add(key);
                running.computeIfAbsent(ship, k -> new ArrayList<>()).add(new Running(hazard.spec().id(), storm));
                moments.add(new Moment(Beat.WARN, hazard.spec().id(), storm, -1, 0));
            }
        }
        strike(ship, clock, moments);
        return moments;
    }

    private void strike(ShipKey ship, long clock, List<Moment> moments) {
        List<Running> hers = running.get(ship);
        if (hers == null) {
            return;
        }
        for (Iterator<Running> it = hers.iterator(); it.hasNext();) {
            Running r = it.next();
            while (r.landed < WarpTurbulence.blows() && r.storm.blowTick(r.landed) <= clock) {
                moments.add(new Moment(Beat.BLOW, r.hazard, r.storm, r.landed, r.storm.heat(r.landed)));
                r.landed++;
            }
            if (r.landed == WarpTurbulence.blows() && clock >= r.storm.endTick()) {
                moments.add(new Moment(Beat.THROUGH, r.hazard, r.storm, -1, 0));
                it.remove();
            }
        }
        if (hers.isEmpty()) {
            running.remove(ship);
        }
    }

    private static OptionalLong warnTick(WarpRecord timedBy, long lastSnap, Planned hazard) {
        long drop = timedBy.transitStartTick() + Math.max(1, timedBy.transitTicks());
        return WarpTurbulence.warnTick(WarpTurbulence.tickAt(timedBy, hazard.atPermille()), lastSnap, drop);
    }

    /**
     * @param ship the ship
     * @param timedBy the record she is timed by
     * @param lastSnap the tick the last ship timed by it snapped into the lane
     * @param plan the hazards planned on that record's lane
     * @return whether turbulence can still heat her coils: one still to be warned of, or a blow still to land
     */
    public boolean ahead(ShipKey ship, WarpRecord timedBy, long lastSnap, List<Planned> plan) {
        for (Running r : running.getOrDefault(ship, List.of())) {
            if (r.landed < WarpTurbulence.blows()) {
                return true;
            }
        }
        for (Planned hazard : plan) {
            if (hazard.spec().kind() == Kind.TURBULENCE
                    && !met.contains(new Met(ship, timedBy.request(), hazard.spec().id()))
                    && warnTick(timedBy, lastSnap, hazard).isPresent()) {
                return true;
            }
        }
        return false;
    }

    /**
     * An operator's turbulence: warned of now.
     *
     * @param ship the ship
     * @param timedBy the record she is timed by
     * @param id what to call it
     * @param magnitude its whole heat
     * @param seed its seed
     * @param clock the tick
     * @return its timeline; empty when she is already in turbulence, or it would not be over
     *     {@link WarpTurbulence#BEFORE_DROP_TICKS} before she drops out
     */
    public Optional<WarpTurbulence.Storm> beginNow(ShipKey ship, WarpRecord timedBy, String id, int magnitude,
            long seed, long clock) {
        Objects.requireNonNull(id, "id");
        WarpTurbulence.Storm storm = new WarpTurbulence.Storm(clock, seed, magnitude);
        long drop = timedBy.transitStartTick() + Math.max(1, timedBy.transitTicks());
        if (running.containsKey(ship) || storm.endTick() > drop - WarpTurbulence.BEFORE_DROP_TICKS) {
            return Optional.empty();
        }
        running.computeIfAbsent(ship, k -> new ArrayList<>()).add(new Running(id, storm));
        return Optional.of(storm);
    }

    /**
     * Her warp ended: whatever turbulence she was in is gone.
     *
     * @param ship the ship
     */
    public void ended(ShipKey ship) {
        running.remove(ship);
        met.removeIf(m -> m.ship().equals(ship));
    }
}
