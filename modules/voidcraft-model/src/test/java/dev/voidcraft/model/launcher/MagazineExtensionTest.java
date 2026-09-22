package dev.voidcraft.model.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MagazineExtensionTest {

    private static final ComponentTypeId TYPE = new ComponentTypeId("voidcraft", "launcher/magazine_test");

    @Test
    void withStateDerivesLoadedKindFromTheNewStateRatherThanTheOldOne() {
        MagazineExtension extension = new MagazineExtension(
                TYPE, Optional.of(new ComponentKey(1L)), MunitionKind.TORPEDO,
                new MagazineState(4, 0, MunitionKind.TORPEDO));
        MagazineState reloadedWithMissiles = new MagazineState(6, 0, MunitionKind.MISSILE);

        MagazineExtension updated = extension.withState(reloadedWithMissiles);

        assertEquals(MunitionKind.MISSILE, updated.loadedKind());
        assertEquals(reloadedWithMissiles, updated.state());
    }
}
