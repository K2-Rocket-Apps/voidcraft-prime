package dev.voidcraft.bootstrap.projectile;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import org.junit.jupiter.api.Test;

/**
 * Task 16: launcher/magazine and point-defense mount component types must register alongside every
 * other component type {@code VoidcraftBootstrap.startRuntime} already registers, without a
 * duplicate-type conflict.
 *
 * <p>Mirrors {@code WeaponBootstrapWiringTest} exactly — same registration order
 * {@code VoidcraftBootstrap.startRuntime} uses, extended with the two type groups this task adds.
 * This is the part of Task 16's own bootstrap wiring that a plain JVM unit test can actually
 * exercise directly: {@code VoidcraftBootstrap} itself has no injectable seam and constructs a real
 * {@code MinecraftServer}-backed {@code VsShipAdapter}, so its private {@code startTick}/
 * {@code endTick} cannot be driven from here the way this brief's draft imagined. The tick-phase
 * ordering this task also owns is instead exercised behaviourally, against real Task 3/4/8/9/11
 * collaborators over a {@code FakeShipWorld}, by {@link GuidedWeaponsTickPipelineWiringTest}.
 */
class GuidedWeaponsBootstrapWiringTest {

    @Test
    void guidedWeaponTypesRegisterAlongsideEveryOtherComponentTypeWithoutConflict() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        assertDoesNotThrow(() -> {
            catalog.register(ShieldEmitterTypes.emitterDescriptor());
            ThrusterTypes.registerInto(catalog);
            PowerTypes.registerInto(catalog);
            WeaponTypes.registerInto(catalog);
            LauncherTypes.registerInto(catalog);
            PointDefenseTypes.registerInto(catalog);
        });
        assertTrue(catalog.contains(WeaponTypes.BEAM_MOUNT));
        assertTrue(catalog.contains(WeaponTypes.SPINAL_MOUNT));
        assertTrue(catalog.contains(LauncherTypes.LAUNCHER_MOUNT));
        assertTrue(catalog.contains(LauncherTypes.MAGAZINE));
        assertTrue(catalog.contains(PointDefenseTypes.MOUNT));
    }
}
