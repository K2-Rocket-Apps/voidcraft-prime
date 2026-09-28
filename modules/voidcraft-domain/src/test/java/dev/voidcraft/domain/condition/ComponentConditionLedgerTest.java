package dev.voidcraft.domain.condition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.condition.SystemFamily;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0068's per-family tallies: built once from the registry, then kept by its commit events, so a
 * ship's condition never walks its components.
 */
class ComponentConditionLedgerTest {

    private static final ShipKey SHIP = new ShipKey(3L);

    @Test
    @DisplayName("damage, repair and removal move a component between tallies without a rebuild")
    void eventsKeepTheTally() {
        ComponentRegistry registry = registry();
        ComponentConditionLedger ledger = new ComponentConditionLedger(registry);
        registry.addCommitListener(ledger);
        ComponentRecord generator = register(registry, PowerTypes.GENERATOR, 0);
        register(registry, PowerTypes.CONDUIT, 1);

        ComponentConditionLedger.FamilyCondition power = ledger.families(SHIP).get(SystemFamily.POWER);
        assertEquals(2, power.installed());
        assertEquals(1, power.coreInstalled());
        assertTrue(power.impaired().isEmpty());
        assertEquals(1, ledger.rebuilds(), "built once, on the first question");

        ComponentRecord hit = registry.update(generator.key(), SHIP, generator.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED, generator.extension(), ComponentCause.DAMAGE, new TickStamp(2L))
                .orElseThrow();
        power = ledger.families(SHIP).get(SystemFamily.POWER);
        assertTrue(power.capabilityLost(), "the only generator is gone");
        assertEquals(1, power.lostCount());

        ComponentRecord fixed = registry.update(hit.key(), SHIP, hit.revision(), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, hit.extension(), ComponentCause.REPAIR, new TickStamp(3L))
                .orElseThrow();
        power = ledger.families(SHIP).get(SystemFamily.POWER);
        assertFalse(power.capabilityLost());
        assertTrue(power.impaired().isEmpty());

        registry.remove(fixed.key(), SHIP, fixed.revision(), ComponentCause.DISCOVERY, new TickStamp(4L)).orElseThrow();
        assertEquals(1, ledger.families(SHIP).get(SystemFamily.POWER).installed());
        assertEquals(1, ledger.rebuilds(), "every change arrived as an event");
    }

    @Test
    @DisplayName("a registry change the ledger did not hear about is caught by the count and rebuilt from")
    void silentChangesAreRebuilt() {
        ComponentRegistry registry = registry();
        ComponentConditionLedger ledger = new ComponentConditionLedger(registry);
        register(registry, PowerTypes.GENERATOR, 0);
        assertEquals(1, ledger.families(SHIP).get(SystemFamily.POWER).installed());
        // Not subscribed: this registration is silent to the ledger, as a restore is.
        register(registry, PowerTypes.GENERATOR, 1);
        assertEquals(2, ledger.families(SHIP).get(SystemFamily.POWER).installed());
        assertEquals(2, ledger.rebuilds());
    }

    @Test
    @DisplayName("families are read from the type id's prefix; core equipment is what the capability needs")
    void familiesAndCore() {
        assertEquals(SystemFamily.WEAPONS, SystemFamily.of(new dev.voidcraft.model.component.ComponentTypeId(
                "voidcraft", "pointdefense/mount")));
        assertFalse(SystemFamily.core(PowerTypes.CONDUIT));
        assertTrue(SystemFamily.core(PowerTypes.GENERATOR));
        // ADR-0072: fire control operates the emitter, so its damage reaches that station, but
        // losing it loses no armament.
        assertEquals(SystemFamily.WEAPONS, SystemFamily.of(dev.voidcraft.domain.tractor.TractorTypes.EMITTER));
        assertFalse(SystemFamily.core(dev.voidcraft.domain.tractor.TractorTypes.EMITTER));
        assertEquals(SystemFamily.SYSTEMS, SystemFamily.of(new dev.voidcraft.model.component.ComponentTypeId(
                "othermod", "weapon/laser")), "another mod's prefix means what that mod says");
    }

    private static ComponentRegistry registry() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        return new ComponentRegistry(types);
    }

    private static ComponentRecord register(ComponentRegistry registry,
            dev.voidcraft.model.component.ComponentTypeId type, int x) {
        return registry.register(SHIP, type, new ComponentPlacement(new BlockCell(x, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND,
                        PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true)),
                ComponentCause.FIXTURE, new TickStamp(1L)).orElseThrow();
    }
}
