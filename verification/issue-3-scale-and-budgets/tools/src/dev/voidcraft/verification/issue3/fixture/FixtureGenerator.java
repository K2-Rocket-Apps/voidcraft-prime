package dev.voidcraft.verification.issue3.fixture;

import dev.voidcraft.verification.issue3.harness.SplitMix64;
import dev.voidcraft.verification.issue3.spec.Spec;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Deterministic fixture generation.
 *
 * <p>Every choice comes from one {@link SplitMix64} stream whose seed is derived
 * from the inputs that are allowed to change the fixture: the specification
 * digest, the fixture revision, the tier, the workload, the declared seed, and
 * the block scale. Nothing reads the clock, the environment, the file system
 * order, or a hash container's iteration order. Maps that feed generation are
 * {@link TreeMap}s so a rename cannot silently reorder a fixture.</p>
 *
 * <p>The declared seed is recorded in the fixture body and in every profiling
 * report, which is the acceptance criterion's alternative to determinism:
 * generation here is fully deterministic, and the seed is archived anyway so a
 * future generator that admits a nondeterministic input still has to name
 * it.</p>
 */
public final class FixtureGenerator {

    /**
     * Fixture format revision. A change here changes every digest, which is why
     * the regression gate refuses to compare runs whose fixture revisions differ.
     */
    public static final String REVISION = "1.0.0";

    private FixtureGenerator() {
    }

    public static Fixture generate(Spec spec, String specDigest, String tierId, String workloadId,
                                   long declaredSeed) {
        return generate(spec, specDigest, tierId, workloadId, declaredSeed, 1);
    }

    /**
     * Generates a fixture.
     *
     * @param blockScale multiplies the declared authored block count only. Every
     *                   other structure is untouched, which is what lets the
     *                   {@code block-independence} scenario prove that no
     *                   measured work is proportional to block count.
     */
    public static Fixture generate(Spec spec, String specDigest, String tierId, String workloadId,
                                   long declaredSeed, int blockScale) {
        Spec.Tier tier = spec.tiers().get(tierId);
        if (tier == null) {
            throw new IllegalArgumentException("unknown tier: " + tierId);
        }
        if (blockScale <= 0) {
            throw new IllegalArgumentException("blockScale must be positive: " + blockScale);
        }
        // blockScale is deliberately absent from the seed. It multiplies one
        // declared number and nothing else, so a scaled fixture must carry the
        // identical component, compartment, conduit, and observer structure; that
        // is what lets the block-independence scenario attribute any difference in
        // measured work to the block count rather than to a different random draw.
        String seedSource = specDigest + "|" + REVISION + "|" + tierId + "|" + workloadId
                + "|" + declaredSeed;
        long derivedSeed = Digest.seedOf(Digest.ofText(seedSource));
        SplitMix64 random = new SplitMix64(derivedSeed);

        List<Fixture.Ship> ships = new ArrayList<>();
        List<Fixture.Pathology> pathologies = new ArrayList<>();
        int shipIndex = 0;
        int componentId = 0;

        // TreeMap: the ship mix is walked in sorted class order, never hash order.
        for (Map.Entry<String, Integer> mix
                : new TreeMap<>(spec.tierShips().getOrDefault(tierId, Map.of())).entrySet()) {
            Spec.ShipClass shipClass = spec.shipClasses().get(mix.getKey());
            if (shipClass == null) {
                throw new IllegalArgumentException("unknown ship class: " + mix.getKey());
            }
            Map<String, Integer> kinds = new TreeMap<>(spec.systemKinds().getOrDefault(mix.getKey(), Map.of()));
            for (int copy = 0; copy < mix.getValue(); copy++) {
                ships.add(buildShip(random, shipIndex, shipClass, kinds, blockScale, componentId));
                componentId += shipClass.components();
                pathologies.addAll(buildPathologies(random, shipIndex, shipClass));
                shipIndex++;
            }
        }

        List<Fixture.Observer> observers = buildObservers(random, spec, tier, ships);
        List<Fixture.Schedule> schedules = buildSchedules(spec);

        List<String> body = render(tierId, workloadId, declaredSeed, derivedSeed, specDigest,
                blockScale, ships, observers, pathologies, schedules);
        return new Fixture(tierId, workloadId, REVISION, declaredSeed, derivedSeed, specDigest,
                blockScale, ships, observers, pathologies, schedules, body, Digest.ofLines(body));
    }

    private static Fixture.Ship buildShip(SplitMix64 random, int shipIndex, Spec.ShipClass shipClass,
                                          Map<String, Integer> kinds, int blockScale, int firstComponentId) {
        int compartmentCount = shipClass.compartments();
        List<Fixture.Compartment> compartments = new ArrayList<>(compartmentCount);
        // Ship-local extent is derived from the compartment count, not the block
        // count: fixture generation must not become proportional to blocks.
        int extent = Math.max(8, (int) Math.cbrt(compartmentCount) * 8);
        for (int index = 0; index < compartmentCount; index++) {
            int volume = 32 + random.nextInt(512);
            int doors = 1 + random.nextInt(4);
            int sealEdges = doors + random.nextInt(8);
            int neighbours = 1 + random.nextInt(Math.min(6, Math.max(1, compartmentCount - 1)));
            compartments.add(new Fixture.Compartment(shipIndex, index, volume, doors, sealEdges, neighbours));
        }

        List<Fixture.Component> components = new ArrayList<>(shipClass.components());
        List<String> kindPool = expandKinds(kinds, shipClass.components());
        for (int index = 0; index < shipClass.components(); index++) {
            components.add(new Fixture.Component(
                    shipIndex,
                    firstComponentId + index,
                    kindPool.get(index),
                    random.nextInt(extent) - extent / 2,
                    random.nextInt(extent) - extent / 2,
                    random.nextInt(extent * 2) - extent,
                    compartmentCount == 0 ? -1 : random.nextInt(compartmentCount),
                    1000));
        }

        List<Fixture.Conduit> conduits = new ArrayList<>();
        for (int index = 1; index < components.size(); index++) {
            // A spanning chain plus a bounded number of alternate routes: enough
            // structure for a routing benchmark, still linear in components.
            conduits.add(new Fixture.Conduit(shipIndex, components.get(index - 1).componentId(),
                    components.get(index).componentId(), 16 + random.nextInt(240)));
            if (random.nextInt(8) == 0) {
                int alternate = random.nextInt(components.size());
                conduits.add(new Fixture.Conduit(shipIndex, components.get(index).componentId(),
                        components.get(alternate).componentId(), 16 + random.nextInt(240)));
            }
        }

        return new Fixture.Ship(shipIndex, String.format(Locale.ROOT, "ship-%04d", shipIndex),
                shipClass.id(), shipClass.blocks() * blockScale, shipClass.activeSystems(),
                components, compartments, conduits);
    }

    private static List<String> expandKinds(Map<String, Integer> kinds, int componentCount) {
        List<String> pool = new ArrayList<>(componentCount);
        if (kinds.isEmpty()) {
            for (int index = 0; index < componentCount; index++) {
                pool.add("unclassified");
            }
            return pool;
        }
        int declared = kinds.values().stream().mapToInt(Integer::intValue).sum();
        for (Map.Entry<String, Integer> entry : kinds.entrySet()) {
            int share = Math.max(1, (int) Math.round((double) entry.getValue() / declared * componentCount));
            for (int index = 0; index < share && pool.size() < componentCount; index++) {
                pool.add(entry.getKey());
            }
        }
        String last = kinds.keySet().iterator().next();
        while (pool.size() < componentCount) {
            pool.add(last);
        }
        return pool.subList(0, componentCount);
    }

    private static List<Fixture.Pathology> buildPathologies(SplitMix64 random, int shipIndex,
                                                            Spec.ShipClass shipClass) {
        // The Issue #3 scope names these explicitly: long conduit loops,
        // bridge-heavy graphs, checkerboard seal edits, repeated split/merge
        // candidates, dense components, and many doors.
        List<Fixture.Pathology> pathologies = new ArrayList<>();
        int scale = Math.max(1, shipClass.compartments() / 30);
        pathologies.add(new Fixture.Pathology(shipIndex, "long-conduit-loop",
                shipClass.components() / 4 + random.nextInt(16)));
        pathologies.add(new Fixture.Pathology(shipIndex, "bridge-heavy-graph",
                scale * 3 + random.nextInt(8)));
        pathologies.add(new Fixture.Pathology(shipIndex, "checkerboard-seal-patch",
                scale * 16 + random.nextInt(32)));
        pathologies.add(new Fixture.Pathology(shipIndex, "split-merge-candidate",
                scale + random.nextInt(4)));
        pathologies.add(new Fixture.Pathology(shipIndex, "dense-component-cluster",
                shipClass.components() / 10 + random.nextInt(16)));
        pathologies.add(new Fixture.Pathology(shipIndex, "door-cluster",
                shipClass.compartments() / 2 + random.nextInt(16)));
        return pathologies;
    }

    private static List<Fixture.Observer> buildObservers(SplitMix64 random, Spec spec, Spec.Tier tier,
                                                         List<Fixture.Ship> ships) {
        List<String> roles = List.of("captain", "helm", "tactical", "engineering", "science", "spectator");
        Spec.NetworkBudget network = spec.network().get(tier.id());
        int interestMax = network == null ? 256 : network.interestSetMax();
        List<Fixture.Observer> observers = new ArrayList<>(tier.observers());
        for (int index = 0; index < tier.observers(); index++) {
            int ship = ships.isEmpty() ? -1 : index % ships.size();
            observers.add(new Fixture.Observer(index, ship, roles.get(index % roles.size()),
                    random.nextInt(256) - 128, random.nextInt(128) - 64, random.nextInt(256) - 128,
                    1 + random.nextInt(interestMax)));
        }
        return observers;
    }

    private static List<Fixture.Schedule> buildSchedules(Spec spec) {
        // Cadences are a property of the system kind, not of a random draw: an
        // idle ship must be skippable and a reader must be able to predict when
        // the bounded refresh runs.
        Map<String, Integer> cadences = new TreeMap<>();
        for (Map<String, Integer> kinds : spec.systemKinds().values()) {
            for (String kind : kinds.keySet()) {
                cadences.putIfAbsent(kind, cadenceOf(kind));
            }
        }
        List<Fixture.Schedule> schedules = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : cadences.entrySet()) {
            schedules.add(new Fixture.Schedule(entry.getKey(), entry.getValue()));
        }
        return schedules;
    }

    private static int cadenceOf(String kind) {
        return switch (kind) {
            case "power-network", "reactor" -> 1;
            case "shield-quadrant", "thruster-group" -> 1;
            case "weapon-mount" -> 2;
            case "life-support-unit", "coolant-loop" -> 4;
            case "sensor-array" -> 10;
            case "bulkhead-controller" -> 20;
            default -> 5;
        };
    }

    private static List<String> render(String tierId, String workloadId, long declaredSeed,
                                       long derivedSeed, String specDigest, int blockScale,
                                       List<Fixture.Ship> ships, List<Fixture.Observer> observers,
                                       List<Fixture.Pathology> pathologies,
                                       List<Fixture.Schedule> schedules) {
        List<String> body = new ArrayList<>();
        body.add("# voidcraft benchmark fixture");
        body.add("fixture-id " + tierId + "/" + workloadId);
        body.add("fixture-revision " + REVISION);
        body.add("tier " + tierId);
        body.add("workload " + workloadId);
        body.add("block-scale " + blockScale);
        body.add("declared-seed " + declaredSeed);
        body.add("derived-seed " + Long.toUnsignedString(derivedSeed, 16));
        body.add("spec-digest " + specDigest);
        for (Fixture.Ship ship : ships) {
            body.add(String.format(Locale.ROOT, "ship %d %s %s %d %d %d %d",
                    ship.index(), ship.shipId(), ship.classId(), ship.blocks(),
                    ship.components().size(), ship.compartments().size(), ship.activeSystems()));
        }
        for (Fixture.Ship ship : ships) {
            for (Fixture.Compartment compartment : ship.compartments()) {
                body.add(String.format(Locale.ROOT, "compartment %d %d %d %d %d %d",
                        compartment.shipIndex(), compartment.compartmentId(), compartment.volume(),
                        compartment.doors(), compartment.sealEdges(), compartment.neighbours()));
            }
            for (Fixture.Component component : ship.components()) {
                body.add(String.format(Locale.ROOT, "component %d %d %s %d %d %d %d %d",
                        component.shipIndex(), component.componentId(), component.kind(),
                        component.x(), component.y(), component.z(), component.compartment(),
                        component.healthPermille()));
            }
            for (Fixture.Conduit conduit : ship.conduits()) {
                body.add(String.format(Locale.ROOT, "conduit %d %d %d %d",
                        conduit.shipIndex(), conduit.from(), conduit.to(), conduit.capacity()));
            }
        }
        for (Fixture.Pathology pathology : pathologies) {
            body.add(String.format(Locale.ROOT, "pathology %d %s %d",
                    pathology.shipIndex(), pathology.kind(), pathology.size()));
        }
        for (Fixture.Observer observer : observers) {
            body.add(String.format(Locale.ROOT, "observer %d %d %s %d %d %d %d",
                    observer.observerId(), observer.shipIndex(), observer.role(),
                    observer.x(), observer.y(), observer.z(), observer.interestSize()));
        }
        for (Fixture.Schedule schedule : schedules) {
            body.add("schedule " + schedule.systemKind() + " " + schedule.cadenceTicks());
        }
        return body;
    }
}
