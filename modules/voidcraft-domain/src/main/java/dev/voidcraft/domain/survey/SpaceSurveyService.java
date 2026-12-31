package dev.voidcraft.domain.survey;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.sensor.SensorPowerPort;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.SpaceObject;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorContribution;
import dev.voidcraft.model.sensor.SensorSuiteMath;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Scanning in space on a running server (plan 8.2 and 8.9, ADR-0184 D1 to D4): once a pass, each ship's working
 * search and survey arrays and space sensors look at the space objects near her, and what they read goes in her
 * survey log. An anomaly a ship's sensor finds is learned by every crew member aboard at that moment (Q5's default),
 * through the same per-player discovery a player gets by flying into it.
 *
 * <p>Bounded: at most {@link Settings#shipsPerPass} ships a pass, taken round-robin so every ship is reached, and at
 * most {@link Settings#objectsPerShip} objects offered to each. Thread ownership: the server game thread.
 */
public final class SpaceSurveyService {

    /** Where the server holds each ship. */
    @FunctionalInterface
    public interface Frames {
        /**
         * @param ship a ship
         * @return her frame, empty when she is not addressable
         */
        Optional<ShipFrame> frameOf(ShipKey ship);
    }

    /** The space objects near a point, from the content index. */
    @FunctionalInterface
    public interface Sky {
        /**
         * @param at where
         * @param radiusMetres how far
         * @param limit the most to return
         * @return the objects, nearest first
         */
        List<SpaceObject> near(WorldPoint at, int radiusMetres, int limit);
    }

    /** The players the server counts aboard a ship. */
    @FunctionalInterface
    public interface Crew {
        /**
         * @param ship a ship
         * @return the players aboard her now
         */
        List<ActorKey> aboard(ShipKey ship);
    }

    /** Where a crew member's discovery of an anomaly is recorded. */
    @FunctionalInterface
    public interface Discoveries {
        /**
         * @param player who learned it
         * @param anomaly what
         */
        void discovered(ActorKey player, CelestialKey anomaly);
    }

    /**
     * @param thresholds the scan floors every sensor shares
     * @param blind where nothing reads or is read: the warp corridor
     * @param anomalyDetection the operator's switch for the space sensor's anomaly finding
     * @param shipsPerPass the most ships one pass surveys
     * @param objectsPerShip the most objects one ship is offered a pass
     */
    public record Settings(ScanThresholds thresholds, Predicate<WorldPoint> blind, BooleanSupplier anomalyDetection,
            int shipsPerPass, int objectsPerShip) {
        public Settings {
            Objects.requireNonNull(thresholds, "thresholds");
            Objects.requireNonNull(blind, "blind");
            Objects.requireNonNull(anomalyDetection, "anomalyDetection");
            if (shipsPerPass < 1 || objectsPerShip < 1) {
                throw new IllegalArgumentException("budgets must be positive");
            }
        }
    }

    /**
     * What one pass did.
     *
     * @param shipsSurveyed ships whose instruments looked
     * @param readings readings recorded
     * @param newRows rows new to a log
     * @param refused readings the log's caps refused
     * @param anomaliesTold crew discoveries recorded
     */
    public record PassReport(int shipsSurveyed, int readings, int newRows, int refused, int anomaliesTold) {
    }

    private final ComponentRegistry registry;
    private final SensorSuiteIndex suites;
    private final Supplier<SensorArrayRuntime> runtime;
    private final SensorPowerPort power;
    private final Frames frames;
    private final Sky sky;
    private final SpaceSurveyPass.Facts facts;
    private final Crew crew;
    private final Discoveries discoveries;
    private final SpaceSurveyLog log;
    private final Settings settings;
    private int cursor;
    private PassReport last = new PassReport(0, 0, 0, 0, 0);

    /**
     * @param registry the component registry
     * @param suites how each array is resolved, as the sweep resolves it
     * @param runtime the sweep's array runtime (mode and heat)
     * @param power whether an instrument is served
     * @param frames where each ship is
     * @param sky the objects near a point
     * @param facts what the server knows of structures
     * @param crew who is aboard
     * @param discoveries where an anomaly's discovery is recorded
     * @param log every ship's survey log
     * @param settings thresholds, the corridor, the switch and the budgets
     */
    public SpaceSurveyService(ComponentRegistry registry, SensorSuiteIndex suites,
            Supplier<SensorArrayRuntime> runtime, SensorPowerPort power, Frames frames, Sky sky,
            SpaceSurveyPass.Facts facts, Crew crew, Discoveries discoveries, SpaceSurveyLog log, Settings settings) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.suites = Objects.requireNonNull(suites, "suites");
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.power = Objects.requireNonNull(power, "power");
        this.frames = Objects.requireNonNull(frames, "frames");
        this.sky = Objects.requireNonNull(sky, "sky");
        this.facts = Objects.requireNonNull(facts, "facts");
        this.crew = Objects.requireNonNull(crew, "crew");
        this.discoveries = Objects.requireNonNull(discoveries, "discoveries");
        this.log = Objects.requireNonNull(log, "log");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** @return every ship's survey log */
    public SpaceSurveyLog log() {
        return log;
    }

    /** @return what the last pass did */
    public PassReport last() {
        return last;
    }

    /**
     * One pass.
     *
     * @param ships the ships the Ship API holds active now
     * @param tick the server tick
     * @return what it did
     */
    public PassReport pass(Collection<ShipKey> ships, long tick) {
        Objects.requireNonNull(ships, "ships");
        List<ShipKey> order = List.copyOf(ships);
        int surveyed = 0;
        int readings = 0;
        int added = 0;
        int refused = 0;
        int told = 0;
        if (!order.isEmpty()) {
            SpaceSurveyPass pass = new SpaceSurveyPass(settings.thresholds(), settings.blind(),
                    settings.anomalyDetection().getAsBoolean());
            int visits = Math.min(order.size(), settings.shipsPerPass());
            for (int i = 0; i < visits; i++) {
                ShipKey ship = order.get(Math.floorMod(cursor + i, order.size()));
                Optional<ShipFrame> frame = frames.frameOf(ship);
                if (frame.isEmpty()) {
                    continue;
                }
                List<SpaceSurveyPass.Eye> eyes = eyesOf(ship, frame.get());
                if (eyes.isEmpty()) {
                    continue;
                }
                surveyed++;
                WorldPoint at = frame.get().worldAnchor();
                double reach = 0;
                for (SpaceSurveyPass.Eye eye : eyes) {
                    reach = Math.max(reach, Math.max(eye.rangeMetres(), eye.anomalyRangeMetres()));
                }
                List<SpaceObject> near = sky.near(at, (int) Math.min(Integer.MAX_VALUE, Math.ceil(reach)),
                        settings.objectsPerShip());
                List<ActorKey> aboard = null;
                for (SurveyReading reading : pass.observe(eyes, near, facts)) {
                    readings++;
                    SpaceSurveyLog.Outcome outcome = log.record(ship, reading, tick);
                    if (outcome == SpaceSurveyLog.Outcome.REFUSED) {
                        refused++;
                        continue;
                    }
                    if (outcome == SpaceSurveyLog.Outcome.NEW) {
                        added++;
                        if (reading.contentClass() == ContentClass.ANOMALY) {
                            if (aboard == null) {
                                aboard = crew.aboard(ship);
                            }
                            for (ActorKey player : aboard) {
                                discoveries.discovered(player, reading.object());
                                told++;
                            }
                        }
                    }
                }
            }
            cursor = Math.floorMod(cursor + visits, order.size());
        }
        last = new PassReport(surveyed, readings, added, refused, told);
        return last;
    }

    /**
     * Her working instruments, as they look now. Arrays are resolved exactly as the sweep resolves them (class,
     * mode, heat, damage, power); a listener has no part here. A space sensor works while it is in service, healthy
     * enough by its tuning, and served.
     *
     * @param ship the ship
     * @param frame where she is
     * @return the eyes
     */
    public List<SpaceSurveyPass.Eye> eyesOf(ShipKey ship, ShipFrame frame) {
        List<SpaceSurveyPass.Eye> eyes = new ArrayList<>();
        for (SensorContribution array : suites.contributionsOf(ship, runtime.get())) {
            if (array.listening()) {
                continue;
            }
            Optional<SensorCapability> capability = SensorSuiteMath.arrayCapability(array);
            if (capability.isEmpty()) {
                continue;
            }
            Optional<ComponentRecord> record = registry.get(array.key(), ship).value();
            if (record.isEmpty()) {
                continue;
            }
            WorldPoint origin = frame.toWorld(centre(array.placement().cell()));
            WorldVector boresight = frame.toWorld(array.placement().forward());
            SensorCapability look = capability.get();
            eyes.add(record.get().typeId().equals(SensorTypes.SURVEY_ARRAY)
                    ? SpaceSurveyPass.Eye.surveyArray(origin, boresight, look.arcDegrees(), look.rangeMetres(),
                            record.get().grade())
                    : SpaceSurveyPass.Eye.searchArray(origin, boresight, look.arcDegrees(), look.rangeMetres(),
                            record.get().grade()));
        }
        for (ComponentRecord record : registry.byCapability(ship, SurveyInstrumentTypes.SURVEY_INSTRUMENT)) {
            if (!record.typeId().equals(SurveyInstrumentTypes.SPACE_SENSOR) || !working(ship, record)) {
                continue;
            }
            eyes.add(SpaceSurveyPass.Eye.spaceSensor(frame.toWorld(centre(record.placement().cell())),
                    record.grade()));
        }
        return List.copyOf(eyes);
    }

    /**
     * What her working charting instruments add to her charts (ADR-0184 D5): the best of each part over them all.
     * Bounded by the instruments she carries.
     *
     * @param ship the ship
     * @return her reach; {@link dev.voidcraft.domain.navigation.InstrumentReach#NONE} with none working
     */
    public dev.voidcraft.domain.navigation.InstrumentReach reachOf(ShipKey ship) {
        dev.voidcraft.domain.navigation.InstrumentReach reach = dev.voidcraft.domain.navigation.InstrumentReach.NONE;
        for (ComponentRecord record : registry.byCapability(ship, SurveyInstrumentTypes.SURVEY_INSTRUMENT)) {
            Optional<SurveyInstrumentTypes.Row> row = SurveyInstrumentTypes.rowOf(record);
            if (row.isPresent() && working(ship, record)) {
                reach = reach.max(SurveyInstrumentTypes.reachOf(record.typeId(), row.get()));
            }
        }
        return reach;
    }

    /**
     * ADR-0193: the best class of each charting kind working aboard her now, which is what surveys ahead of her in
     * warp. Bounded by the instruments she carries.
     *
     * @param ship the ship
     * @return each working charting kind's best class; empty with none working
     */
    public Map<SurveyInstrument, ComponentGrade> chartingGrades(ShipKey ship) {
        Map<SurveyInstrument, ComponentGrade> best = new EnumMap<>(SurveyInstrument.class);
        for (ComponentRecord record : registry.byCapability(ship, SurveyInstrumentTypes.SURVEY_INSTRUMENT)) {
            Optional<SurveyInstrument> kind = WarpDestinationSurvey.instrumentOf(record.typeId());
            if (kind.isEmpty() || !working(ship, record)) {
                continue;
            }
            best.merge(kind.get(), record.grade(), (a, b) -> a.atLeast(b) ? a : b);
        }
        return Map.copyOf(best);
    }

    /**
     * Why her planet, far planet and solar system scanners read ahead in warp or do not (ADR-0193): reading when any
     * works, else the reason nearest to working among those she carries, so a crew whose scanner is only unpowered is
     * told so, not that it is broken.
     *
     * @param ship the ship
     * @return {@link SurveyAheadStatus#READING}, or why none reads
     */
    public SurveyAheadStatus chartingBlindness(ShipKey ship) {
        SurveyAheadStatus nearest = SurveyAheadStatus.NO_SCANNER;
        for (ComponentRecord record : registry.byCapability(ship, SurveyInstrumentTypes.SURVEY_INSTRUMENT)) {
            if (WarpDestinationSurvey.instrumentOf(record.typeId()).isEmpty()) {
                continue;
            }
            if (working(ship, record)) {
                return SurveyAheadStatus.READING;
            }
            SurveyAheadStatus why;
            if (record.operatingState() == ComponentOperatingState.DESTROYED) {
                why = SurveyAheadStatus.DESTROYED;
            } else if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                    || SurveyInstrumentTypes.rowOf(record).map(row -> healthPermille(record.health())
                            < row.tuning().minimumHealthPermille()).orElse(true)) {
                why = SurveyAheadStatus.DAMAGED;
            } else {
                why = SurveyAheadStatus.UNPOWERED;
            }
            if (nearest == SurveyAheadStatus.NO_SCANNER || rank(why) < rank(nearest)) {
                nearest = why;
            }
        }
        return nearest;
    }

    /** How near working a blind scanner is: lower is nearer. */
    private static int rank(SurveyAheadStatus why) {
        return switch (why) {
            case UNPOWERED -> 0;
            case DAMAGED -> 1;
            default -> 2;
        };
    }

    /**
     * Her survey log as her crew read it (ADR-0184 D6), measured from where the server holds her, with what her
     * instruments have read ahead of her in warp from the charts (master plan R10).
     *
     * @param ship the ship
     * @param limit the most rows
     * @return the report
     */
    public SurveyReport report(ShipKey ship, int limit) {
        return SurveyReport.of(log.entries(ship), frames.frameOf(ship).map(ShipFrame::worldAnchor), reachOf(ship),
                flareHorizonTicks(ship), limit,
                SurveyReport.Ahead.of(log.warpSurvey(ship), log.finds(ship), limit));
    }

    /**
     * How far ahead her working solar system scanners see a flare coming (plan 8.7).
     *
     * @param ship the ship
     * @return the longest horizon, in ticks; 0 with none working
     */
    public long flareHorizonTicks(ShipKey ship) {
        long horizon = 0;
        for (ComponentRecord record : registry.byCapability(ship, SurveyInstrumentTypes.SURVEY_INSTRUMENT)) {
            if (!record.typeId().equals(SurveyInstrumentTypes.STELLAR_SCANNER) || !working(ship, record)) {
                continue;
            }
            horizon = Math.max(horizon, SurveyInstrumentTypes.rowOf(record).orElseThrow().flareWarningTicks());
        }
        return horizon;
    }

    /**
     * @param ship the ship
     * @param record a survey instrument
     * @return whether it works now: in service, healthy enough, and served
     */
    public boolean working(ShipKey ship, ComponentRecord record) {
        if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                || record.operatingState() == ComponentOperatingState.DESTROYED) {
            return false;
        }
        Optional<SurveyInstrumentTypes.Row> row = SurveyInstrumentTypes.rowOf(record);
        if (row.isEmpty() || healthPermille(record.health()) < row.get().tuning().minimumHealthPermille()) {
            return false;
        }
        return power.powered(ship, record.key());
    }

    private static int healthPermille(ComponentHealth health) {
        return health.maximum() <= 0 ? 0 : (int) ((long) health.current() * 1000L / health.maximum());
    }

    private static ModelPoint centre(BlockCell cell) {
        return new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }
}
