package dev.voidcraft.adapter.fake.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code dev.voidcraft.domain.damage.DamageThreatTest}'s origin-refusal pattern for {@link
 * LauncherSystem}: a {@code CLIENT} origin must be refused before any launcher or magazine state is
 * read, let alone mutated.
 *
 * <p>Asserted by "no state changed" rather than a counting spy, exactly like {@code
 * DamageThreatTest.clientRefusedBeforeHull} does for {@code DamageEngine}: {@link ComponentRegistry}
 * is a concrete class, not an interface, so there is no seam to intercept reads at without either
 * modifying production code or hand-rolling a throwaway subclass whose read-counting would itself
 * need trusting. Registering a real launcher and magazine with a known, distinctive state and
 * proving neither field moved is the more direct proof given the actual API, per this task's brief.
 */
class LauncherThreatTest {

    private static final ModelVector FORWARD = new ModelVector(1, 0, 0);

    @Test
    @DisplayName("CLIENT origin is refused before any launcher or magazine state is read")
    void clientOriginRefusedBeforeAnyStateRead() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        LauncherTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
        ProjectileRegistry projectiles = new ProjectileRegistry();
        LauncherSystem launchers = new LauncherSystem(registry, allocation, projectiles, world.state());

        LauncherExtension launcherExtension = new LauncherExtension(
                LauncherTypes.LAUNCHER_MOUNT, MunitionKind.MISSILE,
                new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true));
        ComponentRecord launcher = registry.register(
                ship, LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(new BlockCell(-10, 8, 0), FORWARD),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(launcherExtension), ComponentCause.FIXTURE, world.tick()).orElseThrow();
        MagazineExtension magazineExtension = new MagazineExtension(
                LauncherTypes.MAGAZINE, Optional.of(launcher.key()), MunitionKind.MISSILE,
                new MagazineState(3, 0, MunitionKind.MISSILE));
        ComponentRecord magazine = registry.register(
                ship, LauncherTypes.MAGAZINE,
                new ComponentPlacement(new BlockCell(-10, 7, 0), FORWARD),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(magazineExtension), ComponentCause.FIXTURE, world.tick()).orElseThrow();
        ShipHandle handle = world.handleOf(ship);

        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.CLIENT, handle, launcher.key(), Optional.of(new TargetRef(new ShipKey(99L))),
                FORWARD, 1L, world.tick());

        assertFalse(result.isAvailable(), "a CLIENT-origin launch request must be refused");
        LauncherExtension launcherAfter =
                (LauncherExtension) registry.get(launcher.key(), ship).orElseThrow().extension().orElseThrow();
        assertEquals(0, launcherAfter.state().heat(), "the refused request must not have touched launcher heat");
        assertEquals(0, launcherAfter.state().cooldownRemainingTicks());
        MagazineExtension magazineAfter =
                (MagazineExtension) registry.get(magazine.key(), ship).orElseThrow().extension().orElseThrow();
        assertEquals(3, magazineAfter.state().roundsLoaded(),
                "the refused request must not have consumed a round");
    }
}
