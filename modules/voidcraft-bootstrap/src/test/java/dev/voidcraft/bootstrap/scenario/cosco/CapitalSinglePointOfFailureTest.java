package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.LifeSupportMath;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldEmitterSupport;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * No single point of failure (Issue #279): her two buses, and the sweep that takes each pressure zone and
 * each plant out of her in turn, run on the power systems the game runs.
 *
 * <p>Her components are authored from her emitted blocks by the production discovery rules and held in a
 * production registry ({@link CoscoPowerTest.Grid}); {@link dev.voidcraft.domain.power.PowerNetworkSystem}
 * builds and publishes her topology and {@link dev.voidcraft.domain.power.PowerAllocationSystem} solves each
 * tick. A zone is lost by building her without any component in it — conduit, reactor core, cross-tie,
 * engine, unit, door; a plant, without any of its reactor cores. After each loss her engineers' answer is the
 * one her grid is built for: every surviving cross-tie is closed, as discovery places them. Then one tick is
 * solved with her steady loads — every engine and thruster
 * at its rated draw, every life-support unit pumping, every shield emitter recharging, every sensor array,
 * gravity generator and hull camera running — and the test asks what the issue asks:
 *
 * <ul>
 *   <li>a working command set: one of her two bridges with all eight consoles outside the loss, its own
 *       zone still breathing;
 *   <li>at least half her intact thrust along every one of the six directions, counting each engine at the
 *       share of its demand it was actually served;
 *   <li>life support in every zone outside the loss: a unit there served all it asked for;
 *   <li>a sensor array served;
 *   <li>a served shield emitter on every face of her field;
 *   <li>and, beneath all of those, no articulation point: every engine, unit, gravity generator, array and
 *       emitter outside the loss draws from a network that still has a generator &mdash; except the loads
 *       her plan itself names as ones it could not keep fed through that loss
 *       ({@code CoscoSystems#unrepaired}), which {@link #thePlanNamesOnlyAFewLiftEnginesItCannotKeepFed}
 *       holds to two lift engines of her 718. Each sits in a pocket of her saucer's skin that her other
 *       bus's trunk fences in, so its one run of its own bus crosses the neighbouring zone; losing that
 *       zone costs her that one engine, and the thrust rule above still has to hold with it gone.
 * </ul>
 *
 * <p>The sweep's numbers go to {@code build/reports/cosco/spof.csv}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class CapitalSinglePointOfFailureTest {

    /** @return the hull this run holds to the rule */
    abstract HullProfile profile();

    private CoscoRaster raster;
    private CoscoLayout layout;
    private ShieldFieldGeometry field;
    private final Map<BlockCell, Integer> zoneOfCell = new HashMap<>();
    /** The loads her plan names as cut off by a loss: cell to "zone N" or "plant". */
    private final Map<BlockCell, Set<String>> named = new HashMap<>();
    private List<CoscoSystems.Terminal> unrepaired;
    private long tick = 10L;

    /** The grid under test, rebuilt for each loss. */
    private CoscoPowerTest.Grid grid;

    @BeforeAll
    void build() {
        raster = CoscoRaster.of(profile());
        layout = raster.hull.layout();
        field = ShieldFieldGeometry.fittedTo(raster.hull.bounds(), ShieldFieldGeometry.standard());
        for (CoscoComponents.Found f : CoscoPowerTest.found(profile())) {
            zoneOfCell.put(f.cell(), layout.systemZoneOf(f.cell().x(), f.cell().y(), f.cell().z()));
        }
        unrepaired = raster.hull.systems().unrepaired();
        for (CoscoSystems.Terminal t : unrepaired) {
            int at = t.what().lastIndexOf(" without ");
            String loss = t.what().substring(at + " without ".length());
            named.computeIfAbsent(t.cell(), c -> new TreeSet<>()).add(loss.equals("a plant") ? "plant" : loss);
        }
    }

    // ------------------------------------------------------------------ what the plan says it cannot do

    @Test
    void thePlanNamesOnlyAFewLiftEnginesItCannotKeepFed() {
        assertTrue(unrepaired.size() <= HullExpectations.of(profile()).maxUnrepaired(),
                "the plan's unrepaired loads: " + unrepaired);
        for (CoscoSystems.Terminal t : unrepaired) {
            assertTrue(t.what().startsWith("LIFT_ENGINE "), "only a lift engine may be left: " + t);
        }
    }

    private int zoneOf(ComponentRecord r) {
        return zoneOfCell.get(r.placement().cell());
    }

    // ------------------------------------------------------------------ the buses

    @Test
    void sheRunsOnTwoBusesThatNeverTouchWithEveryCrossTieOpen() {
        grid = new CoscoPowerTest.Grid(profile());
        Map<String, Integer> census = new TreeMap<>();
        for (ComponentRecord r : grid.records) {
            census.merge(r.typeId().path(), 1, Integer::sum);
        }
        System.out.println(profile() + " SPOF components " + grid.records.size() + " " + census);
        List<ComponentKey> ties = ofType(PowerTypes.BREAKER);
        assertTrue(ties.size() >= layout.zones().size(), "a cross-tie in every zone: " + ties.size());
        for (ComponentKey tie : ties) {
            assertTrue(grid.power.setBreaker(grid.handle, tie, false, new TickStamp(++tick)).isAvailable(),
                    "her engineers open cross-tie " + tie);
        }
        try {
            PowerPublishedView view = pump();
            Map<PowerNetworkId, Set<Integer>> busesOf = new HashMap<>();
            Map<BlockCell, Integer> bankBus = bankBuses();
            for (Map.Entry<PowerNodeId, PowerNodeContribution> e : view.contributions().entrySet()) {
                Integer bus = bankBus.get(e.getValue().cell());
                PowerNetworkId network = view.networkOf().get(e.getKey());
                if (bus != null && network != null) {
                    busesOf.computeIfAbsent(network, n -> new TreeSet<>()).add(bus);
                }
            }
            for (Map.Entry<PowerNetworkId, Set<Integer>> e : busesOf.entrySet()) {
                assertEquals(1, e.getValue().size(), "network " + e.getKey() + " holds banks of both buses");
            }
            List<PowerNetworkAggregates> buses = new ArrayList<>();
            for (PowerNetworkAggregates a : view.aggregates().values()) {
                if (a.nodeCount() > a.breakerCount()) {
                    buses.add(a);
                } else {
                    assertEquals(1, a.nodeCount(), "an open cross-tie stands alone: " + a);
                }
            }
            assertEquals(2, buses.size(), "bus A and bus B, each one network: " + buses);
            for (PowerNetworkAggregates a : buses) {
                assertTrue(a.generationCapacity() > 0, "each bus has generation: " + a);
            }
            assertTrue(view.isolated().isEmpty(), "no node is isolated: " + view.isolated().size());

            // Each load touches its own bus only, and her critical loads are split across both.
            Map<BlockCell, PowerNetworkId> cells = cellNetworks(view);
            Map<String, int[]> split = new TreeMap<>();
            Map<Integer, Set<PowerNetworkId>> lifeSupportByZone = new TreeMap<>();
            Map<ShieldRegion, Set<PowerNetworkId>> emittersByFace = new EnumMap<>(ShieldRegion.class);
            Set<PowerNetworkId> sensors = new TreeSet<>((a, b) -> Long.compare(a.value(), b.value()));
            Map<PowerNetworkId, double[]> thrust = new HashMap<>();
            List<String> both = new ArrayList<>();
            for (ComponentRecord r : grid.records) {
                if (!critical(r)) {
                    continue;
                }
                Set<PowerNetworkId> touching = touching(cells, r.placement().cell());
                if (touching.size() != 1) {
                    both.add(r.typeId().path() + " at " + r.placement().cell() + " touches " + touching);
                    continue;
                }
                PowerNetworkId bus = touching.iterator().next();
                split.computeIfAbsent(r.typeId().path(), k -> new int[2])[busIndex(view, bus, bankBus)]++;
                if (r.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)) {
                    lifeSupportByZone.computeIfAbsent(zoneOf(r), z -> new TreeSet<>(
                            (a, b) -> Long.compare(a.value(), b.value()))).add(bus);
                } else if (r.typeId().equals(ShieldEmitterTypes.EMITTER)) {
                    emittersByFace.computeIfAbsent(faceOf(r), f -> new TreeSet<>(
                            (a, b) -> Long.compare(a.value(), b.value()))).add(bus);
                } else if (SensorTypes.tuningOf(r.typeId()).isPresent()) {
                    sensors.add(bus);
                } else if (ThrusterTypes.isActuatorType(r.typeId())) {
                    double[] t = thrust.computeIfAbsent(bus, b -> new double[6]);
                    addThrust(t, r, 1.0);
                }
            }
            assertTrue(both.isEmpty(), "loads touching both buses: " + both.subList(0, Math.min(10, both.size())));
            lifeSupportByZone.forEach((zone, feeds) -> assertEquals(2, feeds.size(),
                    "zone " + CoscoZones.nameOf(zone) + " has life support on both buses"));
            emittersByFace.forEach((face, feeds) -> assertEquals(2, feeds.size(), face + " has emitters on both"));
            assertEquals(ShieldRegion.values().length, emittersByFace.size(), "every face has emitters");
            assertEquals(2, sensors.size(), "sensors on both buses");
            assertEquals(2, thrust.size(), "engines on both buses");
            double[][] t = thrust.values().toArray(new double[0][]);
            for (int d = 0; d < 6; d++) {
                double total = t[0][d] + t[1][d];
                if (total > 0) {
                    assertTrue(Math.min(t[0][d], t[1][d]) >= 0.3 * total, "thrust " + DIRECTIONS[d]
                            + " is split: " + (long) t[0][d] + " N and " + (long) t[1][d] + " N");
                }
            }
            assertTrue(split.get("atmosphere/life_support")[0] > 0 && split.get("atmosphere/life_support")[1] > 0,
                    "life support on both buses: " + split.keySet());

            // Each bus carries its own half of everything at once, nothing shed.
            PowerAllocationView solved = solveSteady(r -> false);
            List<String> shed = shed(solved);
            assertTrue(shed.isEmpty(), "loads shed with the buses apart: " + shed);
        } finally {
            grid = null;
        }
    }

    // ------------------------------------------------------------------ the sweep

    @Test
    void noZoneAndNoPlantIsASinglePointOfFailure() throws IOException {
        grid = new CoscoPowerTest.Grid(profile());
        double[] intact = thrustServed(solveSteady(r -> false));
        for (double v : intact) {
            assertTrue(v > 0, "she has thrust on every axis intact: " + java.util.Arrays.toString(intact));
        }
        List<String> rows = new ArrayList<>();
        rows.add("loss,thrust_+x,thrust_-x,thrust_+y,thrust_-y,thrust_+z,thrust_-z,bridge,zones_breathing,"
                + "sensors,faces,cut_off,named_by_plan");
        List<String> failures = new ArrayList<>();
        Set<Integer> zones = new TreeSet<>();
        for (CoscoLayout.Zone zone : layout.zones()) {
            zones.add(zone.id());
        }
        for (int zone : zones) {
            String loss = "zone " + zone + " (" + CoscoZones.nameOf(zone) + ")";
            sweep(loss, f -> zoneOfCell.get(f.cell()) == zone, zone, intact, rows, failures);
        }
        Map<String, List<BlockCell>> plants = plants();
        for (Map.Entry<String, List<BlockCell>> plant : plants.entrySet()) {
            Set<BlockCell> cores = Set.copyOf(plant.getValue());
            sweep("plant " + plant.getKey(), f -> f.component().typeId().equals(PowerTypes.GENERATOR)
                    && cores.contains(f.cell()), -1, intact, rows, failures);
        }
        grid = null;
        Path report = Path.of("build", "reports", "cosco",
                profile() == HullProfile.COSCO ? "spof.csv" : profile().id() + "-spof.csv");
        Files.createDirectories(report.getParent());
        Files.write(report, rows);
        assertTrue(plants.size() >= HullExpectations.of(profile()).minPlants(),
                "her reactor plants and the warp core: " + plants.keySet());
        assertTrue(failures.isEmpty(), failures.size() + " losses leave her short (" + report + "): "
                + failures.subList(0, Math.min(8, failures.size())));
    }

    private void sweep(String loss, Predicate<CoscoComponents.Found> lost, int zone, double[] intact,
            List<String> rows, List<String> failures) {
        grid = new CoscoPowerTest.Grid(profile(), lost.negate());
        {
            PowerPublishedView view = grid.view;
            PowerAllocationView solved = solveSteady(r -> false);
            List<String> problems = new ArrayList<>();

            double[] thrust = thrustServed(solved);
            StringBuilder row = new StringBuilder(loss.replace(',', ';'));
            for (int d = 0; d < 6; d++) {
                double ratio = thrust[d] / intact[d];
                row.append(',').append(String.format("%.3f", ratio));
                if (ratio < 0.5) {
                    problems.add("thrust " + DIRECTIONS[d] + " at " + String.format("%.0f%%", 100 * ratio));
                }
            }

            Map<Integer, Boolean> breathing = new TreeMap<>();
            int sensors = 0;
            Map<ShieldRegion, Integer> faces = new EnumMap<>(ShieldRegion.class);
            List<String> cutOff = new ArrayList<>();
            List<String> named = new ArrayList<>();
            String here = zone >= 0 ? "zone " + zone : "plant";
            Map<BlockCell, PowerNetworkId> cells = cellNetworks(view);
            for (ComponentRecord r : grid.records) {
                if (!critical(r)) {
                    continue;
                }
                PowerConsumerShare share = solved.attached().get(r.key());
                boolean served = share != null && share.demand() > 0 && share.served() >= share.demand();
                if (r.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)) {
                    breathing.merge(zoneOf(r), served, Boolean::logicalOr);
                } else if (SensorTypes.tuningOf(r.typeId()).isPresent() && served) {
                    sensors++;
                } else if (r.typeId().equals(ShieldEmitterTypes.EMITTER) && served) {
                    faces.merge(faceOf(r), 1, Integer::sum);
                }
                PowerNetworkId attached = attachedNetwork(cells, r.placement().cell());
                PowerNetworkAggregates a = attached == null ? null : view.aggregates().get(attached);
                if (a == null || a.generationCapacity() == 0) {
                    (this.named.getOrDefault(r.placement().cell(), Set.of()).contains(here) ? named : cutOff)
                            .add(r.typeId().path() + " at " + r.placement().cell());
                }
            }
            breathing.remove(zone);
            List<Integer> suffocating = new ArrayList<>();
            breathing.forEach((z, ok) -> {
                if (!ok) {
                    suffocating.add(z);
                }
            });
            if (!suffocating.isEmpty()) {
                problems.add("no life support in zones " + suffocating);
            }
            String bridge = commandSet(zone, breathing);
            if (bridge == null) {
                problems.add("no command set");
            }
            if (sensors == 0) {
                problems.add("no sensor");
            }
            for (ShieldRegion face : ShieldRegion.values()) {
                if (faces.getOrDefault(face, 0) == 0) {
                    problems.add("no emitter on " + face);
                }
            }
            if (!cutOff.isEmpty()) {
                problems.add(cutOff.size() + " loads cut off from generation, e.g. " + cutOff.get(0));
            }
            row.append(',').append(bridge).append(',').append(breathing.size() - suffocating.size()).append('/')
                    .append(breathing.size()).append(',').append(sensors).append(',').append(faces.size())
                    .append(',').append(cutOff.size()).append(',').append(named.size());
            rows.add(row.toString());
            if (!problems.isEmpty()) {
                failures.add(loss + ": " + problems);
            }
        }
    }

    /** A bridge with every console outside the lost zone and its own zone breathing, or null. */
    private String commandSet(int zone, Map<Integer, Boolean> breathing) {
        Map<String, List<BlockCell>> bridges = new TreeMap<>();
        for (CoscoLayout.Reservation r : layout.reservations(CoscoLayout.ReservationKind.CONSOLE)) {
            bridges.computeIfAbsent(r.group(), g -> new ArrayList<>()).add(r.cell());
        }
        for (Map.Entry<String, List<BlockCell>> bridge : bridges.entrySet()) {
            // Seven consoles a bridge until the Lumen computer fit-out added a Computer Station to each (ADR-0136).
            boolean intact = bridge.getValue().size() == 8;
            Set<Integer> zones = new TreeSet<>();
            for (BlockCell c : bridge.getValue()) {
                int z = layout.systemZoneOf(c.x(), c.y(), c.z());
                zones.add(z);
                intact &= z != zone;
            }
            for (int z : zones) {
                intact &= breathing.getOrDefault(z, false);
            }
            if (intact) {
                return bridge.getKey();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ helpers

    private static final String[] DIRECTIONS = {"+x", "-x", "+y", "-y", "+z", "-z"};

    private static boolean critical(ComponentRecord r) {
        return ThrusterTypes.isActuatorType(r.typeId()) || r.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)
                || r.typeId().equals(ShieldEmitterTypes.EMITTER) || SensorTypes.tuningOf(r.typeId()).isPresent()
                || r.typeId().path().startsWith("gravity/");
    }

    private List<ComponentKey> ofType(dev.voidcraft.model.component.ComponentTypeId type) {
        List<ComponentKey> keys = new ArrayList<>();
        for (ComponentRecord r : grid.records) {
            if (r.typeId().equals(type)) {
                keys.add(r.key());
            }
        }
        return keys;
    }

    private PowerPublishedView pump() {
        for (int i = 0; i < 100_000; i++) {
            PowerPublishedView published = grid.power.published(grid.handle.ship()).orElse(null);
            if (published != null && !published.dirty() && !grid.power.dirty(grid.handle.ship())) {
                return published;
            }
            grid.power.pumpTopology();
        }
        throw new AssertionError("her topology never settled");
    }

    /**
     * One tick with her steady loads: engines at their rated draw (the allocator asks it of them),
     * arrays, gravity and cameras running (likewise), and every life-support unit and shield emitter
     * asking for its pumping and recharge watts.
     */
    private PowerAllocationView solveSteady(Predicate<ComponentRecord> lost) {
        AtmosphereTuning atmosphere = AtmosphereTuning.defaults();
        int perEmitter = ShieldTuning.defaults().perEmitterRechargeWatts();
        for (ComponentRecord r : grid.records) {
            if (lost.test(r)) {
                continue;
            }
            int watts = 0;
            if (r.typeId().equals(AtmosphereTypes.LIFE_SUPPORT)) {
                watts = LifeSupportMath.wattsFor(atmosphere, r.grade());
            } else if (r.typeId().equals(ShieldEmitterTypes.EMITTER)) {
                watts = (int) (perEmitter * ShieldEmitterSupport.weightPermille(r.grade()) / 1000L);
            }
            if (watts > 0) {
                assertTrue(grid.allocation.reserveTransient(grid.handle, r.key(), watts).isAvailable());
            }
        }
        return grid.allocation.solve(grid.handle, new TickStamp(++tick)).orElseThrow();
    }

    private List<String> shed(PowerAllocationView solved) {
        List<String> shed = new ArrayList<>();
        for (Map.Entry<ComponentKey, PowerConsumerShare> e : solved.attached().entrySet()) {
            if (e.getValue().served() < e.getValue().demand() && shed.size() < 10) {
                ComponentRecord r = grid.registry.get(e.getKey(), grid.handle.ship()).orElseThrow();
                shed.add(r.typeId().path() + " at " + r.placement().cell() + " " + e.getValue());
            }
        }
        return shed;
    }

    /** Thrust along each direction, each engine counted at the share of its demand it was served. */
    private double[] thrustServed(PowerAllocationView solved) {
        double[] t = new double[6];
        for (ComponentRecord r : grid.records) {
            if (!ThrusterTypes.isActuatorType(r.typeId())) {
                continue;
            }
            PowerConsumerShare share = solved.attached().get(r.key());
            if (share == null || share.demand() == 0) {
                continue;
            }
            addThrust(t, r, Math.min(1.0, (double) share.served() / share.demand()));
        }
        return t;
    }

    private static void addThrust(double[] t, ComponentRecord r, double fraction) {
        ThrusterExtension ext = (ThrusterExtension) r.extension().orElseThrow();
        ModelVector f = r.placement().forward();
        double n = ext.maxThrustNewtons() * fraction;
        t[0] += Math.max(0, f.x()) * n;
        t[1] += Math.max(0, -f.x()) * n;
        t[2] += Math.max(0, f.y()) * n;
        t[3] += Math.max(0, -f.y()) * n;
        t[4] += Math.max(0, f.z()) * n;
        t[5] += Math.max(0, -f.z()) * n;
    }

    private ShieldRegion faceOf(ComponentRecord r) {
        ModelPoint centre = r.placement().modelCentre();
        return ShieldClassifier.classifyLocalPoint(field, centre).orElseThrow();
    }

    private static Map<BlockCell, PowerNetworkId> cellNetworks(PowerPublishedView view) {
        Map<BlockCell, PowerNetworkId> cells = new HashMap<>();
        for (Map.Entry<PowerNodeId, PowerNodeContribution> e : view.contributions().entrySet()) {
            PowerNetworkId network = view.networkOf().get(e.getKey());
            if (network != null) {
                cells.put(e.getValue().cell(), network);
            }
        }
        return cells;
    }

    private static Set<PowerNetworkId> touching(Map<BlockCell, PowerNetworkId> cells, BlockCell c) {
        Set<PowerNetworkId> out = new TreeSet<>((a, b) -> Long.compare(a.value(), b.value()));
        for (BlockCell n : List.of(c.offset(1, 0, 0), c.offset(-1, 0, 0), c.offset(0, 1, 0), c.offset(0, -1, 0),
                c.offset(0, 0, 1), c.offset(0, 0, -1))) {
            PowerNetworkId network = cells.get(n);
            if (network != null) {
                out.add(network);
            }
        }
        return out;
    }

    /** The network the allocator attaches a load to: the lowest-numbered one it touches (ADR-0016). */
    private static PowerNetworkId attachedNetwork(Map<BlockCell, PowerNetworkId> cells, BlockCell c) {
        Set<PowerNetworkId> touching = touching(cells, c);
        return touching.isEmpty() ? null : touching.iterator().next();
    }

    /** Every reactor core's bus, from the plan's banks. */
    private Map<BlockCell, Integer> bankBuses() {
        Map<BlockCell, Integer> buses = new HashMap<>();
        for (CoscoSystems.Bank bank : raster.hull.systems().banks()) {
            bank.cells().forEach(c -> buses.put(c, bank.bus()));
        }
        return buses;
    }

    private int busIndex(PowerPublishedView view, PowerNetworkId network, Map<BlockCell, Integer> bankBus) {
        for (Map.Entry<PowerNodeId, PowerNodeContribution> e : view.contributions().entrySet()) {
            Integer bus = bankBus.get(e.getValue().cell());
            if (bus != null && network.equals(view.networkOf().get(e.getKey()))) {
                return bus;
            }
        }
        throw new AssertionError("network " + network + " has no bank");
    }

    /** Every plant's reactor cores, the warp core's included. */
    private Map<String, List<BlockCell>> plants() {
        Map<String, List<BlockCell>> plants = new TreeMap<>();
        for (CoscoSystems.Bank bank : raster.hull.systems().banks()) {
            for (BlockCell c : bank.cells()) {
                if (raster.at(c) == CoscoBlocks.Block.REACTOR_CORE) {
                    plants.computeIfAbsent(bank.plant(), p -> new ArrayList<>()).add(c);
                }
            }
        }
        return plants;
    }
}
