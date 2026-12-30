package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerAllocationView;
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
