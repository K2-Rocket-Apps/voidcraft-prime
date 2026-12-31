package dev.voidcraft.domain.survey;

import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.WarpSurvey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * ADR-0193: the pass that surveys the destination of every ship in warp, once a second (master plan R10). It reads the
 * warp through {@link Warps} and her instruments through {@link Instruments}, steps
 * {@link WarpDestinationSurvey} for each ship in transit, and answers what her crew may be shown. It never writes warp
 * state, so warp recovery is untouched.
 */
public final class WarpSurveyPass {

    /** The most ships one pass steps; the rest are stepped on the passes after, and lose nothing by waiting. */
    public static final int SHIPS_PER_PASS = 64;

    /**
     * A ship in transit with a leg, as the warp holds her.
     *
     * @param lane the lane she flies
     * @param toward the system at its end
     * @param arrival where she will come out
     * @param reachedPermille how far along the lane she is, 0 to 1000
     */
    public record Underway(CelestialKey lane, CelestialKey toward, WorldPoint arrival, int reachedPermille) {
        /** Checks the parts. */
        public Underway {
            Objects.requireNonNull(lane, "lane");
            Objects.requireNonNull(toward, "toward");
            Objects.requireNonNull(arrival, "arrival");
        }
    }

    /** What the warp holds, read only. */
    public interface Warps {
        /** @return every ship the warp holds a record for */
        Collection<ShipKey> ships();

        /**
         * @param ship a ship
         * @return where she is in her warp, while she is in transit with a leg
         */
        Optional<Underway> underway(ShipKey ship);
    }

    /** Her working charting instruments. */
    public interface Instruments {
        /**
         * @param ship a ship
         * @return the best working class of each charting kind aboard her
         */
        Map<SurveyInstrument, ComponentGrade> working(ShipKey ship);

        /**
         * Asked only when none works.
         *
         * @param ship a ship
         * @return why none of her charting instruments works: the reason nearest to working
         */
        default SurveyAheadStatus blindness(ShipKey ship) {
            return SurveyAheadStatus.NO_SCANNER;
        }
    }

    /**
     * What her crew may be shown of her survey ahead.
     *
     * @param survey her survey, while she holds one
     * @param underway whether she is in transit on that survey's lane toward its end now
     * @param reading the kinds that read now: none unless she is underway
     * @param finds her finds, newest first
     * @param omittedFinds how many older ones were left out
     * @param status why her instruments read ahead now or do not: {@link SurveyAheadStatus#IDLE} unless she is in
     *     transit with a leg
     */
    public record Sight(Optional<WarpSurvey> survey, boolean underway, Set<SurveyInstrument> reading,
            List<ChartFind> finds, int omittedFinds, SurveyAheadStatus status) {
        /** Nothing to show. */
        public static final Sight NONE =
                new Sight(Optional.empty(), false, Set.of(), List.of(), 0, SurveyAheadStatus.IDLE);

        /** Copies the parts. */
        public Sight {
            Objects.requireNonNull(survey, "survey");
            Objects.requireNonNull(status, "status");
            reading = Set.copyOf(reading);
            finds = List.copyOf(finds);
        }

        /** @return whether there is nothing to show: no survey, no find, and she is not in warp */
        public boolean isEmpty() {
            return survey.isEmpty() && finds.isEmpty() && omittedFinds == 0 && status == SurveyAheadStatus.IDLE;
        }
    }

    private final SpaceSurveyLog log;
    private final Warps warps;
    private final Instruments instruments;
    private final WarpDestinationSurvey survey;
    /** The kinds that read aboard each ship in transit, as of the last pass that stepped her. */
    private final Map<ShipKey, Set<SurveyInstrument>> reading = new HashMap<>();
    /** Why her instruments read or do not, aboard each ship in transit, as of the last pass that stepped her. */
    private final Map<ShipKey, SurveyAheadStatus> status = new HashMap<>();
    /** The last ship stepped, so a pass over more than its cap goes on where the last one stopped. */
    private long cursor = Long.MIN_VALUE;

    /**
     * @param log the survey log
     * @param warps the warp, read only
     * @param instruments her working charting instruments
     */
    public WarpSurveyPass(SpaceSurveyLog log, Warps warps, Instruments instruments) {
        this.log = Objects.requireNonNull(log, "log");
        this.warps = Objects.requireNonNull(warps, "warps");
        this.instruments = Objects.requireNonNull(instruments, "instruments");
        this.survey = new WarpDestinationSurvey(log);
    }

    /**
     * One pass: up to {@link #SHIPS_PER_PASS} ships in transit, going on from where the last pass stopped. A ship
     * left for a later pass loses nothing: her survey's clock is how far along the lane she is, not how many passes
     * reached her.
     *
     * @param navigation the charts
     * @param serverTick the server tick
     * @return what was found this pass
     */
    public List<ChartFind> tick(NavigationService navigation, long serverTick) {
        Objects.requireNonNull(navigation, "navigation");
        List<ShipKey> ships = new ArrayList<>(warps.ships());
        ships.sort(Comparator.comparingLong(ShipKey::value));
        reading.keySet().retainAll(Set.copyOf(ships));
        status.keySet().retainAll(Set.copyOf(ships));
        int first = 0;
        while (first < ships.size() && ships.get(first).value() <= cursor) {
            first++;
        }
        List<ChartFind> found = new ArrayList<>();
        int stepped = 0;
        for (int i = 0; i < ships.size() && stepped < SHIPS_PER_PASS; i++) {
            ShipKey ship = ships.get((first + i) % ships.size());
            Optional<Underway> underway = warps.underway(ship);
            if (underway.isEmpty()) {
                reading.remove(ship);
                status.remove(ship);
                continue;
            }
            stepped++;
            cursor = ship.value();
            Underway at = underway.get();
            Map<SurveyInstrument, ComponentGrade> working = instruments.working(ship);
            found.addAll(survey.step(navigation, ship, new WarpDestinationSurvey.Transit(at.lane(), at.toward(),
                    at.arrival(), Math.max(0, Math.min(1000, at.reachedPermille()))), working, serverTick));
            Set<SurveyInstrument> kinds = EnumSet.noneOf(SurveyInstrument.class);
            for (SurveyInstrument kind : WarpDestinationSurvey.CHARTING) {
                if (working.containsKey(kind)) {
                    kinds.add(kind);
                }
            }
            reading.put(ship, Set.copyOf(kinds));
            status.put(ship, kinds.isEmpty() ? instruments.blindness(ship) : readAll(ship, kinds)
                    ? SurveyAheadStatus.READ_ALL : SurveyAheadStatus.READING);
        }
        return List.copyOf(found);
    }

    /** Whether every kind that works has read all its class can of the end of her lane. */
    private boolean readAll(ShipKey ship, Set<SurveyInstrument> kinds) {
        Optional<WarpSurvey> held = log.warpSurvey(ship);
        if (held.isEmpty()) {
            return false;
        }
        int done = 0;
        for (WarpSurvey.Track track : held.get().tracks()) {
            if (kinds.contains(track.instrument()) && WarpDestinationSurvey.donePermille(track) >= 1000) {
                done++;
            }
        }
        return done == kinds.size();
    }

    /**
     * @param ship a ship
     * @param limit the most finds
     * @return what her crew may be shown
     */
    public Sight sightOf(ShipKey ship, int limit) {
        Objects.requireNonNull(ship, "ship");
        if (limit < 0) {
            throw new IllegalArgumentException("limit must not be negative");
        }
        Optional<WarpSurvey> held = log.warpSurvey(ship);
        List<ChartFind> finds = log.finds(ship);
        Optional<Underway> transit = warps.underway(ship);
        if (held.isEmpty() && finds.isEmpty() && transit.isEmpty()) {
            return Sight.NONE;
        }
        boolean underway = held.isPresent() && transit.filter(at -> at.lane().equals(held.get().lane())
                && at.toward().equals(held.get().toward())).isPresent();
        Set<SurveyInstrument> now = underway ? reading.getOrDefault(ship, Set.of()) : Set.of();
        // A ship in transit the pass has not stepped yet is told what her instruments are now.
        SurveyAheadStatus why = transit.isEmpty() ? SurveyAheadStatus.IDLE : Optional.ofNullable(status.get(ship))
                .orElseGet(() -> instruments.working(ship).keySet().stream()
                        .anyMatch(WarpDestinationSurvey.CHARTING::contains) ? SurveyAheadStatus.READING
                                : instruments.blindness(ship));
        List<ChartFind> newest = new ArrayList<>(finds);
        Collections.reverse(newest);
        int kept = Math.min(limit, newest.size());
        return new Sight(held, underway, now, newest.subList(0, kept), newest.size() - kept, why);
    }
}
