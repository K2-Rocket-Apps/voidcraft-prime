package dev.voidcraft.domain.ewar;

import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.sensor.SensorCandidate;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SensorWorldView;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ewar.EwarEmitterTuning;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A whole electronic-warfare world, assembled from the real systems rather than from doubles.
 *
 * <p>The registry, the catalog and the command pipeline here are the production classes. Only the
 * two things a headless test cannot have — a Valkyrien Skies frame and a spatial query over a live
 * level — are scripted, and both are scripted behind the same {@link SensorWorldView} the
 * production adapter implements.
 */
public final class EwarFixtures {

    /** The hull carrying the emitters. */
    public static final ShipKey JAMMER_SHIP = new ShipKey(100L);

    /** The hull being interfered with. */
    public static final ShipKey VICTIM_SHIP = new ShipKey(200L);

    /** A third hull, for asserting that one ship's state is not another ship's. */
    public static final ShipKey BYSTANDER_SHIP = new ShipKey(300L);

    /** A seat aboard {@link #VICTIM_SHIP}. */
    public static final ObserverId VICTIM_SEAT = new ObserverId(11L);

    /** A second seat aboard {@link #VICTIM_SHIP}. */
    public static final ObserverId VICTIM_SECOND_SEAT = new ObserverId(12L);

    public static final DimensionKey DIMENSION = new DimensionKey("voidcraft", "space");

    /**
     * A tuning that deliberately diverges: 200 heat a tick against 1 of cooling, into a 500 limit.
     * Nothing shipped is tuned this way — {@code EwarTypesTest} asserts that — and it exists so the
     * thermal trip can be exercised rather than argued about.
     */
    public static final EwarEmitterTuning RUNAWAY_TUNING =
            new EwarEmitterTuning(1500, 180, 800, 200, 200, 1, 500, 240, 300);

    private EwarFixtures() {
    }

    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        EwarTypes.registerInto(catalog);
        SensorTypes.registerInto(catalog);
        return catalog;
    }

    public static WorldPoint origin() {
        return new WorldPoint(0, 64, 0);
    }

    /** A point {@code metres} dead ahead of {@link #origin()}, which is negative Z. */
    public static WorldPoint ahead(double metres) {
        return new WorldPoint(0, 64, -metres);
    }

    public static ShipFrame frameAt(WorldPoint anchor) {
        return new ShipFrame(DIMENSION, ModelPoint.ORIGIN, anchor, Rotation.IDENTITY, 1.0);
    }

    public static SensorCandidate hull(ShipKey ship, WorldPoint position) {
        return new SensorCandidate(ship, position, WorldVector.ZERO, 48.0, EmissionProfile.SILENT);
    }

    public static ComponentRecord install(
            ComponentRegistry registry,
            ShipKey ship,
            ComponentTypeId typeId,
            BlockCell cell,
            ModelVector forward,
            ComponentHealth health,
            Optional<ComponentExtension> extension) {
        return registry.register(
                ship,
                typeId,
                new ComponentPlacement(cell, forward),
                health,
                health.isIntact()
                        ? ComponentOperatingState.OPERATIONAL
                        : ComponentOperatingState.DESTROYED,
                extension,
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1L)).orElseThrow();
    }

    /** One undamaged jammer array facing dead ahead, in the given mode. */
    public static ComponentRecord jammer(ComponentRegistry registry, ShipKey ship, EwarMode mode) {
        return jammer(registry, ship, mode, new ComponentHealth(100, 100));
    }

    /** One jammer array facing dead ahead, in the given mode, at the given health. */
    public static ComponentRecord jammer(
            ComponentRegistry registry, ShipKey ship, EwarMode mode, ComponentHealth health) {
        return install(registry, ship, EwarTypes.JAMMER_ARRAY, new BlockCell(0, 0, 0),
                new ModelVector(0, 0, -1), health,
                Optional.of(new EwarExtension(EwarTypes.JAMMER_ARRAY, mode)));
    }

    /** One undamaged decoy launcher, in the given mode. */
    public static ComponentRecord decoyLauncher(
            ComponentRegistry registry, ShipKey ship, EwarMode mode) {
        return install(registry, ship, EwarTypes.DECOY_LAUNCHER, new BlockCell(0, 2, 0),
                new ModelVector(0, 1, 0), new ComponentHealth(100, 100),
                Optional.of(new EwarExtension(EwarTypes.DECOY_LAUNCHER, mode)));
    }

    /** A world the test scripts directly, behind the interface the production adapter binds. */
    public static final class ScriptedWorld implements SensorWorldView {

        private final Map<ShipKey, ShipFrame> frames = new HashMap<>();
        private final List<SensorCandidate> candidates = new ArrayList<>();

        public int candidateQueries;

        public ScriptedWorld at(ShipKey ship, WorldPoint anchor) {
            frames.put(ship, frameAt(anchor));
            return this;
        }

        /**
         * A ship whose model space is a Valkyrien Skies shipyard: {@code modelAnchor} is where its
         * body origin sits in model space, tens of millions of metres from where it flies.
         */
        public ScriptedWorld at(ShipKey ship, WorldPoint anchor, ModelPoint modelAnchor) {
            frames.put(ship, new ShipFrame(DIMENSION, modelAnchor, anchor, Rotation.IDENTITY, 1.0));
            return this;
        }

        public ScriptedWorld lose(ShipKey ship) {
            frames.remove(ship);
            return this;
        }

        public ScriptedWorld present(SensorCandidate candidate) {
            candidates.add(candidate);
            return this;
        }

        @Override
        public Optional<ShipFrame> frameOf(ShipKey ship) {
            return Optional.ofNullable(frames.get(ship));
        }

        @Override
        public List<SensorCandidate> candidatesNear(
                ShipKey observer, WorldPoint origin, double radiusMetres, int limit) {
            candidateQueries++;
            List<SensorCandidate> near = new ArrayList<>();
            for (SensorCandidate candidate : candidates) {
                if (near.size() >= limit) {
                    break;
                }
                if (candidate.ship().equals(observer)) {
                    continue;
                }
                if (origin.distanceTo(candidate.position()) <= radiusMetres) {
                    near.add(candidate);
                }
            }
            return List.copyOf(near);
        }
    }

    /** A power network the test drives directly: every emitter served unless it is shed. */
    public static final class ScriptedPower implements EwarPowerPort {

        private final Map<ComponentKey, Integer> served = new HashMap<>();

        public ScriptedPower serve(ComponentKey emitter, int watts) {
            served.put(emitter, watts);
            return this;
        }

        @Override
        public int servedWatts(ShipKey ship, ComponentKey emitter) {
            return served.getOrDefault(emitter, Integer.MAX_VALUE);
        }
    }

    /** Everything wired together, the way the composition root will wire it. */
    public static final class World {

        public final ComponentRegistry registry = new ComponentRegistry(catalog());
        public final ComponentCommands commands = new ComponentCommands(registry);
        public final ScriptedPower power = new ScriptedPower();
        public final ScriptedWorld world = new ScriptedWorld();
        public final Map<ShipKey, List<ObserverId>> seats = new HashMap<>();

        /** The tuning every jammer array in this world resolves with. */
        public EwarEmitterTuning jammerTuning = EwarTypes.JAMMER_TUNING;

        public final EwarSystem system = new EwarSystem(
                registry,
                commands,
                power,
                world,
                ship -> seats.getOrDefault(ship, List.of()),
                typeId -> typeId.equals(EwarTypes.JAMMER_ARRAY)
                        ? Optional.of(jammerTuning)
                        : EwarTypes.tuningOf(typeId),
                EwarSystem.DEFAULT_AFFECTED_HULLS_PER_EMITTER);

        /** Places the jamming hull at the origin and the victim {@code metres} dead ahead. */
        public World laidOut(double metres) {
            world.at(JAMMER_SHIP, origin());
            world.at(VICTIM_SHIP, ahead(metres));
            world.present(hull(VICTIM_SHIP, ahead(metres)));
            seats.put(VICTIM_SHIP, List.of(VICTIM_SEAT));
            return this;
        }

        /** The live record behind a key, which is how a revision is re-read after a solve. */
        public ComponentRecord reread(ComponentKey key) {
            return registry.get(key).orElseThrow();
        }
    }
}
