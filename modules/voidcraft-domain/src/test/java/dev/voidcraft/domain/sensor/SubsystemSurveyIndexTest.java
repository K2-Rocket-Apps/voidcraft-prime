package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SubsystemSurveyIndexTest {

    private static final ShipKey HULL = SweepFixtures.TARGET_SHIP;
    private static final ShipKey SPLIT = new ShipKey(30L);
    private static final TickStamp NOW = new TickStamp(10L);
    private final ComponentRegistry registry = SweepFixtures.registry();
    private final ComponentTruthContributor truth = new ComponentTruthContributor(registry, SubsystemCatalog.builtIn());

    @Test
    void aLongConduitRunCannotHideWeaponsOrReactorsBeyondTheReadLimit() {
        for (int i = 0; i < 256; i++) {
            SweepFixtures.install(registry, HULL, PowerTypes.CONDUIT, new BlockCell(10, 1, i),
                    new ModelVector(1, 0, 0), new ComponentHealth(100, 100),
                    Optional.of(new PowerLinkExtension(PowerTypes.CONDUIT, 0, 16, true)));
        }
        SweepFixtures.equipTarget(registry, HULL);
        List<SubsystemIdentity> scan = truth.subsystemsOf(HULL);
        assertEquals(List.of(SubsystemClass.WEAPON, SubsystemClass.SHIELD_EMITTER,
                        SubsystemClass.POWER_PLANT, SubsystemClass.PROPULSION, SubsystemClass.SENSOR),
                scan.stream().limit(5).map(SubsystemIdentity::subsystemClass).toList());
        assertEquals(1L, scan.get(5).component().value());
        assertEquals(scan, new ComponentTruthContributor(registry, SubsystemCatalog.builtIn()).subsystemsOf(HULL));
    }

    @Test
    void splitMergeMoveUnloadAndRestoreKeepOneLiveOwner() {
        ComponentRecord weapon = SweepFixtures.equipTarget(registry, HULL).get(0);
        ComponentRecord split = registry.transferOwnership(weapon.key(), HULL, weapon.revision(), SPLIT,
                ComponentCause.FIXTURE, NOW).orElseThrow();
        assertTrue(truth.subsystemsOf(HULL).stream().noneMatch(entry -> entry.component().equals(weapon.key())));
        assertEquals(weapon.key(), truth.subsystemsOf(SPLIT).get(0).component());
        ComponentRecord merged = registry.transferOwnership(split.key(), SPLIT, split.revision(), HULL,
                ComponentCause.FIXTURE, NOW).orElseThrow();
        assertTrue(truth.subsystemsOf(SPLIT).isEmpty());
        BlockCell destination = new BlockCell(0, 8, 100);
        registry.relocate(merged.key(), HULL, merged.revision(),
                new ComponentPlacement(destination, weapon.placement().forward()), ComponentCause.FIXTURE, NOW)
                .orElseThrow();
        assertEquals(destination, truth.subsystemsOf(HULL).get(0).cell());
        List<ComponentRecord> saved = registry.dropLiveState(HULL);
        assertTrue(truth.subsystemsOf(HULL).isEmpty());
        registry.restoreShip(HULL, saved).orElseThrow();
        assertEquals(destination, truth.subsystemsOf(HULL).get(0).cell());
        registry.retireShip(HULL);
        assertTrue(truth.subsystemsOf(HULL).isEmpty());
    }
}
