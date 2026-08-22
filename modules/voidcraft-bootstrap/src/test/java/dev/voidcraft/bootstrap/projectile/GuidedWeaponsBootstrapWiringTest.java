package dev.voidcraft.bootstrap.projectile;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.VoidcraftBootstrap;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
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

    /**
     * The composition root must register {@code ProjectileSystem} as a {@code ShipLifecycleListener}.
     *
     * <p><b>Why this reads source text instead of driving an object.</b> {@code ProjectileSystem}
     * implements {@code ShipLifecycleListener}, and {@code onLifecycleTransition} is the only thing
     * that removes a retired ship's in-flight munitions. Two committed tests
     * ({@code ProjectileSystemTest.ownerShipRetirementRemovesItsOwnedProjectiles} and
     * {@code ProjectileLifecycleEdgeCaseTest.retiringTheLaunchingShipDoesDestroyItsOwnAlreadySpawnedProjectiles})
     * describe that behaviour, and {@link GuidedWeaponsTickPipelineWiringTest}'s fixture registers
     * the listener itself — none of which can notice the composition root forgetting to, which is
     * exactly the gap a whole-branch review found. {@code VoidcraftBootstrap.startRuntime} builds a
     * real {@code MinecraftServer}-backed {@code VsShipAdapter} and exposes no seam a plain JVM test
     * can construct it through (see this class's own javadoc), so the registration itself is what is
     * asserted, at the one place it exists. Deleting the call fails this test; nothing else in the
     * repository would.
     */
    @Test
    @DisplayName("the composition root registers ProjectileSystem as a ship lifecycle listener")
    void compositionRootRegistersProjectileSystemForLifecycleCleanup() {
        String source = compositionRootSource();

        assertTrue(source.contains("addLifecycleListener(projectiles)"),
                "VoidcraftBootstrap.startRuntime must call ships.lifecycle().addLifecycleListener(projectiles); "
                        + "without it, ProjectileSystem.onLifecycleTransition never runs in production and a "
                        + "retired ship's in-flight munitions are never cleaned up");
    }

    /**
     * The composition root's own source, located from the compiled class rather than from a relative
     * path, so the test does not depend on which directory Gradle happened to fork the JVM in.
     */
    private static String compositionRootSource() {
        Path candidate = classRootOf(VoidcraftBootstrap.class);
        Path relative = Path.of(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
        while (candidate != null) {
            Path source = candidate.resolve(relative);
            if (Files.isRegularFile(source)) {
                try {
                    return Files.readString(source, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException(
                "could not locate " + relative + " above " + classRootOf(VoidcraftBootstrap.class));
    }

    private static Path classRootOf(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled classes for " + type, e);
        }
    }
}
