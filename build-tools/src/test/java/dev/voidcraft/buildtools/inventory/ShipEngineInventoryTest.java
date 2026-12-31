package dev.voidcraft.buildtools.inventory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The repository's own inventories (ADR-0183): a new Voidcraft mixin or collision source fails the build until
 * {@code docs/ship-engine-inventory/} says what becomes of it when Valkyrien Skies goes.
 */
final class ShipEngineInventoryTest {

    @Test
    void everyMixinAndCollisionSourceHasADecision() throws IOException {
        List<String> problems = ShipEngineInventory.problems(Path.of(System.getProperty("voidcraft.repository")));

        Assertions.assertTrue(problems.isEmpty(), () -> problems.size() + " problems, see "
                + "docs/ship-engine-inventory.md:\n" + String.join("\n", problems));
    }
}
