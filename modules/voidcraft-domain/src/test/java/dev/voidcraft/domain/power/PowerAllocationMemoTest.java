package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The power solve's memo changes nothing: two identical worlds, one remembering its last solve and its last actuator
 * writes and one solving and writing every tick, are driven by the same random script of builds, removals, damage,
 * breaker flips, transient demand, priorities and quiet stretches, and must agree on every tick's allocation, every
 * component record (so every actuator's power fraction and revision) and every component event. The remembering
 * world must also have solved less often, or the memo was never used.
 */
class PowerAllocationMemoTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ShipKey SHIP = new ShipKey(1L);
    private static final ComponentTypeId[] NODES = {
        PowerTypes.GENERATOR, PowerTypes.STORAGE, PowerTypes.CONSUMER, PowerTypes.CONDUIT, PowerTypes.BREAKER};

    @Test
    @DisplayName("with and without the memo, every tick's allocation, record and event is the same, over 6 scripts "
            + "of 1,500 ticks, and the memo saves most solves while nothing changes")
    void theMemoChangesNothing() {
        for (long seed = 1; seed <= 6; seed++) {
            World remembering = new World(true);
            World solving = new World(false);
            Random random = new Random(seed);
            for (int step = 0; step < 1_500; step++) {
                long draw = random.nextLong();
                remembering.act(new Random(draw));
                solving.act(new Random(draw));
                Optional<PowerAllocationView> a = remembering.solve();
                Optional<PowerAllocationView> b = solving.solve();
                String at = "seed " + seed + " step " + step;
                assertEquals(b, a, at);
                assertEquals(solving.registry.recordsOf(SHIP), remembering.registry.recordsOf(SHIP), at);
                assertEquals(solving.events, remembering.events, at);
            }
            assertEquals(1_500, solving.allocation.solves(), "seed " + seed);
            assertTrue(remembering.allocation.solves() < 1_500 / 2,
                    "seed " + seed + ": the memo solved " + remembering.allocation.solves() + " of 1,500 ticks");
            assertEquals(1_500, solving.allocation.loadBuilds(), "seed " + seed);
            assertTrue(remembering.allocation.loadBuilds() < 1_500 / 2, "seed " + seed + ": the loads were built "
                    + remembering.allocation.loadBuilds() + " times in 1,500 ticks");
        }
    }

    @Test
    @DisplayName("on two ships, with a ramping governor, pips, combat mode, shield draw and a persisted install, "
            + "the memo still changes nothing over 6 scripts of 1,500 ticks")
    void theMemoChangesNothingOnTwoShipsWithEveryInput() {
        for (long seed = 1; seed <= 6; seed++) {
            Fleet remembering = new Fleet(true);
            Fleet solving = new Fleet(false);
            Random random = new Random(seed);
            for (int step = 0; step < 1_500; step++) {
                long draw = random.nextLong();
                remembering.act(new Random(draw));
                solving.act(new Random(draw));
                for (ShipKey ship : Fleet.SHIPS) {
                    String at = "seed " + seed + " step " + step + " ship " + ship.value();
                    assertEquals(solving.solve(ship), remembering.solve(ship), at);
                    assertEquals(solving.registry.recordsOf(ship), remembering.registry.recordsOf(ship), at);
                }
                assertEquals(solving.events, remembering.events, "seed " + seed + " step " + step);
            }
            assertEquals(2 * 1_500, solving.allocation.solves(), "seed " + seed);
            assertTrue(remembering.allocation.solves() < 1_500,
                    "seed " + seed + ": the memo solved " + remembering.allocation.solves() + " of 3,000");
            assertEquals(2 * 1_500, solving.allocation.loadBuilds(), "seed " + seed);
            assertTrue(remembering.allocation.loadBuilds() < 1_500, "seed " + seed + ": the loads were built "
                    + remembering.allocation.loadBuilds() + " times in 3,000 solves");
        }
    }

    @Test
    @DisplayName("tractor v2: an emitter's standby answer that changes while nothing else does changes the loads, "
            + "and a ship with no emitter is never asked")
    void aStandbyAnswerIsPartOfTheLoads() {
        for (boolean memo : new boolean[] {true, false}) {
            World world = new World(memo);
            java.util.concurrent.atomic.AtomicBoolean standing = new java.util.concurrent.atomic.AtomicBoolean(true);
            java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
            world.allocation.useTractorStandby((ship, emitter) -> {
                asked.incrementAndGet();
                return standing.get();
            });
            world.registry.register(SHIP, PowerTypes.GENERATOR, new ComponentPlacement(new BlockCell(0, 5, 0), UP),
                    new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 64, 16, true)),
                    ComponentCause.FIXTURE, world.stamp());
            world.topology.pumpTopology();
            world.solve();
            world.solve();
            assertEquals(0, asked.get(), "memo " + memo + ": a ship with no tractor emitter is never asked");

            ComponentRecord emitter = world.registry.register(SHIP, TractorTypes.EMITTER,
                    new ComponentPlacement(new BlockCell(1, 5, 0), UP), new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(TractorEmitterExtension.initial(TractorTypes.EMITTER)),
                    ComponentCause.FIXTURE, world.stamp()).orElseThrow();
            world.topology.pumpTopology();
            assertTrue(world.solve().orElseThrow().attached().containsKey(emitter.key()),
                    "memo " + memo + ": a cold emitter stands by");
            assertTrue(world.solve().orElseThrow().attached().containsKey(emitter.key()),
                    "memo " + memo + ": and goes on standing by");

            standing.set(false);
            assertFalse(world.solve().orElseThrow().attached().containsKey(emitter.key()),
                    "memo " + memo + ": switched off, tripped or browned out, it draws nothing, though no record, "
                            + "reservation, rank or pip changed");
            standing.set(true);
            assertTrue(world.solve().orElseThrow().attached().containsKey(emitter.key()),
                    "memo " + memo + ": switched on again, it stands by again");
        }
    }

    @Test
    @DisplayName("abandoning the registry's live state moves every ship's change stamp on")
    void abandoningLiveStateMovesEveryStamp() {
        Fleet fleet = new Fleet(true);
        long first = fleet.registry.changeStamp(Fleet.SHIPS.get(0));
        long second = fleet.registry.changeStamp(Fleet.SHIPS.get(1));
        long never = fleet.registry.changeStamp(new ShipKey(99L));
        fleet.registry.abandonLiveState(1_000L);
        assertTrue(fleet.registry.changeStamp(Fleet.SHIPS.get(0)) > first);
        assertTrue(fleet.registry.changeStamp(Fleet.SHIPS.get(1)) > second);
        assertTrue(fleet.registry.changeStamp(new ShipKey(99L)) > never);
    }

    /**
     * Two ships' power in one registry, with every input the solve reads besides the components: a governor whose
     * ceilings ramp, the Helm's pips, the emergency mode (COMBAT raises shield draw), and persisted state installed
     * over a live ship.
     */
    private static final class Fleet {
        static final List<ShipKey> SHIPS = List.of(new ShipKey(1L), new ShipKey(2L));
        final ComponentRegistry registry;
        final PowerNetworkSystem topology;
        final PowerAllocationSystem allocation;
        final List<ComponentEvent> events = new ArrayList<>();
        final java.util.Map<ShipKey, java.util.Map<PowerNodeId, Integer>> ceilings = new java.util.HashMap<>();
        final java.util.Map<ShipKey, PowerDistribution> pips = new java.util.HashMap<>();
        long tick = 1L;

        Fleet(boolean memo) {
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            PowerTypes.registerInto(catalog);
            AtmosphereTypes.registerInto(catalog);
            ThrusterTypes.registerInto(catalog);
            catalog.register(ShieldEmitterTypes.emitterDescriptor());
            registry = new ComponentRegistry(catalog);
            topology = new PowerNetworkSystem(registry,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
            allocation.memoize(memo);
            allocation.governGeneration(ship -> new java.util.LinkedHashMap<>(
                    ceilings.getOrDefault(ship, java.util.Map.of())));
            allocation.useDistribution(ship -> pips.getOrDefault(ship, PowerDistribution.BALANCED));
            registry.addListener(topology);
            registry.addListener(allocation);
            registry.addListener(events::add);
            for (ShipKey ship : SHIPS) {
                admit(ship);
            }
        }

        void act(Random random) {
            ShipKey ship = SHIPS.get(random.nextInt(SHIPS.size()));
            int choice = random.nextInt(80);
            List<ComponentRecord> live = registry.recordsOf(ship);
            if (choice < 3 || live.size() < 4) {
                ComponentTypeId type = NODES[random.nextInt(NODES.length)];
                registry.register(ship, type, new ComponentPlacement(cell(random), UP), new ComponentHealth(100, 100),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(new PowerLinkExtension(type, 8 + random.nextInt(64), 16 + random.nextInt(64),
                                true)),
                        ComponentCause.FIXTURE, stamp());
            } else if (choice < 5) {
                ComponentTypeId type = random.nextBoolean() ? ThrusterTypes.MANEUVERING_THRUSTER
                        : ThrusterTypes.MAIN_ENGINE;
                registry.register(ship, type, new ComponentPlacement(cell(random), new ModelVector(0, 0, 1)),
                        new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                        Optional.of(new ThrusterExtension(type, 100.0, ActuatorControlState.ENABLED,
                                random.nextDouble(), 0.0, Optional.empty())),
                        ComponentCause.FIXTURE, stamp());
            } else if (choice == 5) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                registry.remove(record.key(), ship, record.revision(), ComponentCause.EXPLICIT_MUTATION, stamp());
            } else if (choice == 6) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                boolean broken = random.nextBoolean();
                registry.update(record.key(), ship, record.revision(),
                        broken ? new ComponentHealth(0, 100) : new ComponentHealth(40, 100),
                        broken ? ComponentOperatingState.DESTROYED : ComponentOperatingState.DEGRADED,
                        record.extension(), ComponentCause.EXPLICIT_MUTATION, stamp());
            } else if (choice == 7) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                allocation.reserveTransient(handle(ship), record.key(), random.nextInt(40));
            } else if (choice == 8) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                PowerPriority[] bands = PowerPriority.values();
                allocation.setPriority(handle(ship), record.key(), bands[random.nextInt(bands.length)]);
            } else if (choice < 12) {
                // The governor ramps one generator's ceiling up or down, or lets it go to declared capacity.
                List<ComponentRecord> generators = live.stream()
                        .filter(record -> record.typeId().equals(PowerTypes.GENERATOR)).toList();
                if (!generators.isEmpty()) {
                    PowerNodeId node = PowerNodeId.ofComponent(
                            generators.get(random.nextInt(generators.size())).key());
                    java.util.Map<PowerNodeId, Integer> map =
                            ceilings.computeIfAbsent(ship, key -> new java.util.LinkedHashMap<>());
                    if (random.nextInt(4) == 0) {
                        map.remove(node);
                    } else {
                        map.put(node, random.nextInt(80));
                    }
                }
            } else if (choice == 12) {
                int engines = PowerDistribution.MIN_PIPS + random.nextInt(7);
                int rest = PowerDistribution.TOTAL - engines;
                int low = Math.max(PowerDistribution.MIN_PIPS, rest - PowerDistribution.MAX_PIPS);
                int high = Math.min(PowerDistribution.MAX_PIPS, rest - PowerDistribution.MIN_PIPS);
                int shields = low + random.nextInt(high - low + 1);
                pips.put(ship, new PowerDistribution(engines, shields, rest - shields));
            } else if (choice == 13) {
                EmergencyPowerMode[] modes = EmergencyPowerMode.values();
                topology.emergency().configure(handle(ship), modes[random.nextInt(modes.length)]);
            } else if (choice == 14) {
                registry.register(ship, ShieldEmitterTypes.EMITTER, new ComponentPlacement(cell(random), UP),
                        new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                        ComponentCause.FIXTURE, stamp());
            } else if (choice < 18) {
                for (ComponentRecord record : live) {
                    if (record.typeId().equals(ShieldEmitterTypes.EMITTER)) {
                        allocation.reserveTransient(handle(ship), record.key(), 1 + random.nextInt(30));
                    }
                }
            } else if (choice == 18) {
                // Persisted state installed over the live ship, as a load does: its stored energy and ranks.
                java.util.Map<PowerNodeId, Integer> stored = new java.util.LinkedHashMap<>();
                java.util.Map<PowerNodeId, PowerPriority> ranks = new java.util.LinkedHashMap<>();
                PowerPriority[] bands = PowerPriority.values();
                for (ComponentRecord record : live) {
                    PowerNodeId node = PowerNodeId.ofComponent(record.key());
                    if (record.typeId().equals(PowerTypes.STORAGE)) {
                        stored.put(node, random.nextInt(60));
                    }
                    if (random.nextInt(3) == 0) {
                        ranks.put(node, bands[random.nextInt(bands.length)]);
                    }
                }
                allocation.install(new PowerAllocationPersistState(ship, stored, ranks));
            } else if (choice == 19) {
                for (ComponentRecord record : live) {
                    if (record.extension().orElse(null) instanceof PowerLinkExtension link
                            && record.typeId().equals(PowerTypes.BREAKER)) {
                        registry.update(record.key(), ship, record.revision(), record.health(),
                                record.operatingState(),
                                Optional.of(new PowerLinkExtension(record.typeId(), link.declaredCapacity(),
                                        link.linkCapacity(), !link.closed())),
                                ComponentCause.EXPLICIT_MUTATION, stamp());
                        break;
                    }
                }
            }
            topology.pumpTopology();
        }

        Optional<PowerAllocationView> solve(ShipKey ship) {
            return allocation.solve(handle(ship), stamp());
        }

        private void admit(ShipKey ship) {
            ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
            ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
            ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
            ShipLifecycleTransition appear = new ShipLifecycleTransition(untracked, discovered,
                    ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
            ShipLifecycleTransition activate = new ShipLifecycleTransition(discovered, active,
                    ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED,
                    stamp());
            topology.onLifecycleTransition(appear);
            topology.onLifecycleTransition(activate);
            allocation.onLifecycleTransition(appear);
            allocation.onLifecycleTransition(activate);
        }

        private ShipHandle handle(ShipKey ship) {
            return new ShipHandle(ship, topology.scheduler().epoch(ship));
        }

        private TickStamp stamp() {
            return new TickStamp(tick++);
        }

        private static BlockCell cell(Random random) {
            return new BlockCell(random.nextInt(12), random.nextInt(2), random.nextInt(2));
        }
    }

    /** One ship's power: its registry, topology and allocation, driven by a script. */
    private static final class World {
        final ComponentRegistry registry;
        final PowerNetworkSystem topology;
        final PowerAllocationSystem allocation;
        final List<ComponentEvent> events = new ArrayList<>();
        long tick = 1L;

        World(boolean memo) {
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            PowerTypes.registerInto(catalog);
            AtmosphereTypes.registerInto(catalog);
            ThrusterTypes.registerInto(catalog);
            TractorTypes.registerInto(catalog);
            registry = new ComponentRegistry(catalog);
            topology = new PowerNetworkSystem(registry,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            allocation = new PowerAllocationSystem(registry, topology, Optional.empty());
            allocation.memoize(memo);
            registry.addListener(topology);
            registry.addListener(allocation);
            registry.addListener(events::add);
            admit();
        }

        /** About one tick in eight changes something; the rest are the quiet ticks a parked ship has. */
        void act(Random random) {
            int choice = random.nextInt(64);
            List<ComponentRecord> live = registry.recordsOf(SHIP);
            if (choice < 3 || live.size() < 4) {
                ComponentTypeId type = NODES[random.nextInt(NODES.length)];
                registry.register(SHIP, type, new ComponentPlacement(cell(random), UP), new ComponentHealth(100, 100),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(new PowerLinkExtension(type, 8 + random.nextInt(64), 16 + random.nextInt(64),
                                true)),
                        ComponentCause.FIXTURE, stamp());
            } else if (choice < 5) {
                ComponentTypeId type = random.nextBoolean() ? ThrusterTypes.MANEUVERING_THRUSTER
                        : ThrusterTypes.MAIN_ENGINE;
                registry.register(SHIP, type, new ComponentPlacement(cell(random), new ModelVector(0, 0, 1)),
                        new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                        Optional.of(new ThrusterExtension(type, 100.0, ActuatorControlState.ENABLED,
                                random.nextDouble(), 0.0, Optional.empty())),
                        ComponentCause.FIXTURE, stamp());
            } else if (choice == 5) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                registry.remove(record.key(), SHIP, record.revision(), ComponentCause.EXPLICIT_MUTATION, stamp());
            } else if (choice == 6) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                boolean broken = random.nextBoolean();
                registry.update(record.key(), SHIP, record.revision(),
                        broken ? new ComponentHealth(0, 100) : new ComponentHealth(40, 100),
                        broken ? ComponentOperatingState.DESTROYED : ComponentOperatingState.DEGRADED,
                        record.extension(), ComponentCause.EXPLICIT_MUTATION, stamp());
            } else if (choice == 7) {
                for (ComponentRecord record : live) {
                    if (record.extension().orElse(null) instanceof PowerLinkExtension link
                            && record.typeId().equals(PowerTypes.BREAKER)) {
                        registry.update(record.key(), SHIP, record.revision(), record.health(),
                                record.operatingState(),
                                Optional.of(new PowerLinkExtension(record.typeId(), link.declaredCapacity(),
                                        link.linkCapacity(), !link.closed())),
                                ComponentCause.EXPLICIT_MUTATION, stamp());
                        break;
                    }
                }
            } else if (choice == 8) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                allocation.reserveTransient(handle(), record.key(), random.nextInt(40));
            } else if (choice == 9) {
                ComponentRecord record = live.get(random.nextInt(live.size()));
                PowerPriority[] bands = PowerPriority.values();
                allocation.setPriority(handle(), record.key(), bands[random.nextInt(bands.length)]);
            }
            topology.pumpTopology();
        }

        Optional<PowerAllocationView> solve() {
            return allocation.solve(handle(), stamp());
        }

        private void admit() {
            ShipHandle untracked = new ShipHandle(SHIP, ShipEpoch.INITIAL);
            ShipHandle discovered = new ShipHandle(SHIP, untracked.epoch().next());
            ShipHandle active = new ShipHandle(SHIP, discovered.epoch().next());
            ShipLifecycleTransition appear = new ShipLifecycleTransition(untracked, discovered,
                    ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
            ShipLifecycleTransition activate = new ShipLifecycleTransition(discovered, active,
                    ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED,
                    stamp());
            topology.onLifecycleTransition(appear);
            topology.onLifecycleTransition(activate);
            allocation.onLifecycleTransition(appear);
            allocation.onLifecycleTransition(activate);
        }

        private ShipHandle handle() {
            return new ShipHandle(SHIP, topology.scheduler().epoch(SHIP));
        }

        private TickStamp stamp() {
            return new TickStamp(tick++);
        }

        private static BlockCell cell(Random random) {
            return new BlockCell(random.nextInt(12), random.nextInt(2), random.nextInt(2));
        }
    }
}
