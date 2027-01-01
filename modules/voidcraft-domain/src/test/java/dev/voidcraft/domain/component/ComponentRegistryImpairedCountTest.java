package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.function.Predicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The registry's count of impaired components (a console reads it every tick) is the count its full scan gives, after
 * every kind of mutation the registry has: register, update, damage and its rollback, relocation, removal, ownership
 * transfer, a dropped and restored ship, a retired ship and abandoned live state.
 */
class ComponentRegistryImpairedCountTest {

    private static final ShipKey A = new ShipKey(1L);
    private static final ShipKey B = new ShipKey(2L);
    private static final List<CapabilityId> CAPABILITIES = List.of(ProbeTypes.LOCATABLE, ProbeTypes.INSPECTABLE);
    private static final Predicate<ComponentRecord> IMPAIRED = record ->
            record.operatingState() != ComponentOperatingState.OPERATIONAL || !record.health().isIntact();
    private static final ComponentOperatingState[] STATES = ComponentOperatingState.values();

    @Test
    @DisplayName("the impaired count equals the full scan's after 4,000 random mutations of every kind")
    void theImpairedCountIsTheScansCount() {
        for (long seed = 1; seed <= 4; seed++) {
            Random random = new Random(seed);
            ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
            for (int step = 0; step < 1_000; step++) {
                mutate(registry, random, new TickStamp(step));
                for (ShipKey ship : List.of(A, B)) {
                    for (CapabilityId capability : CAPABILITIES) {
                        assertEquals(registry.countByCapability(ship, capability, IMPAIRED),
                                registry.countImpairedByCapability(ship, capability),
                                "seed " + seed + " step " + step + " " + ship + " " + capability);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("each capability's list, remembered between changes, is the list a fresh build gives after 4,000 "
            + "random mutations of every kind")
    void theRememberedCapabilityListIsAFreshOne() {
        for (long seed = 1; seed <= 4; seed++) {
            Random random = new Random(seed);
            ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
            for (int step = 0; step < 1_000; step++) {
                mutate(registry, random, new TickStamp(step));
                for (int ask = 0; ask < 2; ask++) {
                    for (ShipKey ship : List.of(A, B)) {
                        for (CapabilityId capability : CAPABILITIES) {
                            List<ComponentRecord> fresh = registry.recordsOf(ship).stream()
                                    .filter(record -> registry.hasCapability(ship, record.key(), capability))
                                    .toList();
                            assertEquals(fresh, registry.byCapability(ship, capability),
                                    "seed " + seed + " step " + step + " " + ship + " " + capability);
                        }
                    }
                }
            }
        }
    }

    private static void mutate(ComponentRegistry registry, Random random, TickStamp tick) {
        ShipKey ship = random.nextBoolean() ? A : B;
        List<ComponentRecord> live = registry.recordsOf(ship);
        int choice = random.nextInt(100);
        if (live.isEmpty() || choice < 30) {
            boolean probe = random.nextBoolean();
            ComponentHealth health = health(random);
            registry.register(ship, probe ? ProbeTypes.PROBE : ProbeTypes.MARKER,
                    new ComponentPlacement(cell(random), new ModelVector(1, 0, 0)), health, state(random, health),
                    probe ? Optional.of(new ProbeExtension(7)) : Optional.empty(), ComponentCause.FIXTURE, tick);
            return;
        }
        ComponentRecord record = live.get(random.nextInt(live.size()));
        if (choice < 50) {
            ComponentHealth health = health(random);
            registry.update(record.key(), ship, record.revision(), health, state(random, health), record.extension(),
                    ComponentCause.EXPLICIT_MUTATION, tick);
        } else if (choice < 60) {
            int removed = 1 + random.nextInt(Math.max(1, record.health().current()));
            ComponentStrike strike = new ComponentStrike(record.key(), record.placement().cell(), record.health(),
                    ComponentStrike.healthAfterCellDamage(record.health(), removed, random.nextBoolean()));
            Optional<List<ComponentEvent.Updated>> batch = registry.applyDamageBatch(
                    List.of(record), List.of(strike), tick);
            if (batch.isPresent() && random.nextBoolean()) {
                registry.rollbackDamageBatch(batch.get());
            } else {
                batch.ifPresent(registry::publishDamageBatch);
            }
        } else if (choice < 70) {
            registry.relocate(record.key(), ship, record.revision(),
                    new ComponentPlacement(cell(random), new ModelVector(0, 1, 0)), ComponentCause.EXPLICIT_MUTATION,
                    tick);
        } else if (choice < 82) {
            registry.remove(record.key(), ship, record.revision(), ComponentCause.EXPLICIT_MUTATION, tick);
        } else if (choice < 92) {
            registry.transferOwnership(record.key(), ship, record.revision(), ship.equals(A) ? B : A,
                    ComponentCause.OWNERSHIP_RECONCILIATION, tick);
        } else if (choice < 97) {
            List<ComponentRecord> dropped = registry.dropLiveState(ship);
            if (random.nextBoolean()) {
                registry.restoreShip(ship, new ArrayList<>(dropped));
            }
        } else if (choice < 99) {
            registry.retireShip(ship);
        } else {
            registry.abandonLiveState(registry.nextKeyValue());
        }
    }

    private static BlockCell cell(Random random) {
        return new BlockCell(random.nextInt(40) - 20, random.nextInt(8), random.nextInt(40) - 20);
    }

    /** A state the record allows with this health, every allowed one as likely. */
    private static ComponentOperatingState state(Random random, ComponentHealth health) {
        while (true) {
            ComponentOperatingState state = STATES[random.nextInt(STATES.length)];
            try {
                ComponentRecord.requireConsistent(health, state);
                return state;
            } catch (IllegalArgumentException refused) {
                // draw again
            }
        }
    }

    private static ComponentHealth health(Random random) {
        return new ComponentHealth(random.nextInt(4) == 0 ? random.nextInt(10) : 10, 10);
    }
}
