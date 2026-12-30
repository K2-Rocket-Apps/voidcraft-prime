package dev.voidcraft.domain.survey;

import dev.voidcraft.domain.navigation.InstrumentReach;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.NavigationSurvey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.WarpSurvey;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Surveying the destination during warp (master plan R10; Q13 "yes, charts only"). A ship in transit whose planet,
 * far planet or solar system scanner works learns from the charts what is at the end of her lane before she is
 * there: what that instrument would read from where she will come out, by its class (B9, the reach ADR-0184 D5 gives
 * it there), and nothing else. Only chart levels in her own knowledge rise: never a space object or its state, never
 * a ship, never a {@code hidden} feature (no chart level discloses one). The corridor stays blind to everything else.
 *
 * <p>Each kind of instrument surveys on its own clock, which is the lane itself: what she travels along it while that
 * kind works, led by its best working class, which is done after {@link #shareOfTripPermille} of the trip. A longer
 * trip takes longer; a better class finishes sooner. Its finds come in order, nearest where she comes out first, item
 * i of n once its progress passes (i + 1) / n, so a ship that drops out keeps what she has learned. The survey is
 * named by lane and destination: a RESUME down the same lane goes on from where it was, a warp anywhere else starts a
 * new one. Every find is a row of her survey log with the sensor that found it and when.
 *
 * <p>Pure: it reads the warp only through {@link Transit} and writes no warp state, so warp recovery is untouched.
 * Bounded by her instruments (three kinds) and one system's places and the systems two lanes out. Thread ownership:
 * the server game thread.
 */
public final class WarpDestinationSurvey {

    /** The kinds of instrument that chart ahead, in the order they are worked. */
    public static final List<SurveyInstrument> CHARTING = List.of(SurveyInstrument.PLANET_SCANNER,
            SurveyInstrument.DEEP_PLANET_SCANNER, SurveyInstrument.STELLAR_SCANNER);

    /**
     * One pass's look at a ship in transit.
     *
     * @param lane the lane she is flying
     * @param toward the system at its end
     * @param arrival where she will come out there
     * @param reachedPermille how far along the lane she is now, 0 to 1000
     */
    public record Transit(CelestialKey lane, CelestialKey toward, WorldPoint arrival, int reachedPermille) {
        public Transit {
            Objects.requireNonNull(lane, "lane");
            Objects.requireNonNull(toward, "toward");
            Objects.requireNonNull(arrival, "arrival");
            if (reachedPermille < 0 || reachedPermille > 1000) {
                throw new IllegalArgumentException("reached must be 0 to 1000 permille, got " + reachedPermille);
            }
        }
    }

    private final SpaceSurveyLog log;

    /** @param log the survey log her finds and survey are kept in */
    public WarpDestinationSurvey(SpaceSurveyLog log) {
        this.log = Objects.requireNonNull(log, "log");
    }

    /**
     * How much of the trip a class needs to read all it can of the destination.
     *
     * @param grade the instrument's class
     * @return the share, in permille of the trip
     */
    public static int shareOfTripPermille(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> 900;
            case STANDARD -> 750;
            case CAPITAL -> 600;
            case SUPERCAPITAL -> 450;
            case STRATEGIC -> 300;
        };
    }

    /**
     * @param track one kind of instrument's share of a survey
     * @return how far it has got, in permille of all it can read
     */
    public static int donePermille(WarpSurvey.Track track) {
        int share = shareOfTripPermille(track.grade());
        return (int) Math.min(1000L, track.travelledPermille() * 1000L / share);
    }

    /**
     * @param instrument a kind of instrument
     * @return its component type, for the charting kinds
     */
    public static Optional<ComponentTypeId> typeOf(SurveyInstrument instrument) {
        return switch (Objects.requireNonNull(instrument, "instrument")) {
            case PLANET_SCANNER -> Optional.of(SurveyInstrumentTypes.PLANET_SCANNER);
            case DEEP_PLANET_SCANNER -> Optional.of(SurveyInstrumentTypes.DEEP_PLANET_SCANNER);
            case STELLAR_SCANNER -> Optional.of(SurveyInstrumentTypes.STELLAR_SCANNER);
            default -> Optional.empty();
        };
    }

    /**
     * @param type a component type
     * @return the charting kind it is, if it is one
     */
    public static Optional<SurveyInstrument> instrumentOf(ComponentTypeId type) {
        Objects.requireNonNull(type, "type");
        for (SurveyInstrument kind : CHARTING) {
            if (typeOf(kind).orElseThrow().equals(type)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }

    /**
     * One pass over a ship in transit.
     *
     * @param navigation her charts
     * @param ship the ship
     * @param transit where she is in her warp
     * @param working the best class of each kind of instrument working aboard her now; other kinds are ignored
     * @param serverTick the server tick, which every find is stamped with
     * @return what she found this pass, in order
     */
    public List<ChartFind> step(NavigationService navigation, ShipKey ship, Transit transit,
            Map<SurveyInstrument, ComponentGrade> working, long serverTick) {
        Objects.requireNonNull(navigation, "navigation");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(transit, "transit");
        Objects.requireNonNull(working, "working");
        Map<SurveyInstrument, ComponentGrade> charting = new EnumMap<>(SurveyInstrument.class);
        for (SurveyInstrument kind : CHARTING) {
            ComponentGrade grade = working.get(kind);
            if (grade != null) {
                charting.put(kind, grade);
            }
        }
        WarpSurvey held = log.warpSurvey(ship).filter(survey -> survey.lane().equals(transit.lane())
                && survey.toward().equals(transit.toward())).orElse(null);
        if (held == null) {
            if (charting.isEmpty()) {
                return List.of();
            }
            held = new WarpSurvey(transit.lane(), transit.toward(), serverTick, -1, List.of());
        }
        // The lane is the clock: what she travelled since the last pass. A later trip down the same lane starts from
        // further back: that pass counts nothing, and the survey goes on from where she is then.
        int travelled = held.lastReachedPermille() < 0 ? 0
                : Math.max(0, transit.reachedPermille() - held.lastReachedPermille());
        Map<SurveyInstrument, WarpSurvey.Track> tracks = new EnumMap<>(SurveyInstrument.class);
        for (WarpSurvey.Track track : held.tracks()) {
            tracks.put(track.instrument(), track);
        }
        for (Map.Entry<SurveyInstrument, ComponentGrade> kind : charting.entrySet()) {
            WarpSurvey.Track before = tracks.get(kind.getKey());
            int done = before == null ? 0 : before.travelledPermille();
            int share = shareOfTripPermille(kind.getValue());
            // Counted up to all this class needs; a better class that took over is already done.
            int next = done >= share ? done : Math.min(share, done + travelled);
            tracks.put(kind.getKey(), new WarpSurvey.Track(kind.getKey(), kind.getValue(), next));
        }
        List<ChartFind> found = new ArrayList<>();
        for (Map.Entry<SurveyInstrument, ComponentGrade> kind : charting.entrySet()) {
            WarpSurvey.Track track = tracks.get(kind.getKey());
            ComponentTypeId type = typeOf(kind.getKey()).orElseThrow();
            Optional<SurveyInstrumentTypes.Row> row = SurveyInstrumentTypes.rowOf(type, kind.getValue());
            if (row.isEmpty()) {
                continue;
            }
            InstrumentReach reach = SurveyInstrumentTypes.reachOf(type, row.get());
            List<NavigationSurvey.Raise> plan = navigation.planAhead(ship, transit.toward(), transit.arrival(), reach);
            int read = (int) ((long) plan.size() * donePermille(track) / 1000L);
            for (NavigationSurvey.Raise rose : navigation.learn(ship, plan.subList(0, read))) {
                ChartFind find = new ChartFind(rose.key(), rose.level(), kind.getKey(), kind.getValue(), serverTick,
                        transit.lane(), transit.toward());
                if (log.recordFind(ship, find) == SpaceSurveyLog.Outcome.NEW) {
                    found.add(find);
                }
            }
        }
        List<WarpSurvey.Track> ordered = new ArrayList<>();
        for (SurveyInstrument kind : CHARTING) {
            WarpSurvey.Track track = tracks.get(kind);
            if (track != null) {
                ordered.add(track);
            }
        }
        log.putWarpSurvey(ship, new WarpSurvey(held.lane(), held.toward(), held.startedTick(),
                transit.reachedPermille(), ordered));
        return List.copyOf(found);
    }
}
