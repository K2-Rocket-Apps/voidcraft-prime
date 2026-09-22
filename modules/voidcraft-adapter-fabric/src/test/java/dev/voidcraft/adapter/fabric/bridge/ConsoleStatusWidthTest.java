package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Every bridge console menu syncs a status array of the same width as the one the block entity
 * actually holds.
 *
 * <p>This is not a style rule. A menu adds one vanilla data slot per element of the array it is
 * handed, and {@code ServerPlayer} broadcasts every slot when a menu opens rather than only the
 * changed ones, so a client-side menu built one element short is asked to set a slot it does not
 * own the moment a player right-clicks the console. The client's task loop swallows the resulting
 * {@code IndexOutOfBoundsException} into a log line, which is why a mismatch can sit in a
 * shipped console unnoticed — one did, in {@code EngineeringConsoleMenu}, until Issue #163 added
 * a third console and wrote the invariant down.
 *
 * <p>The menus themselves cannot be constructed here: their constructors reach
 * {@code BridgeRegistrations}' menu types, whose class initialiser builds real {@code Block}s and
 * fails outside Fabric's Mixin launch (see {@code ClientAssetCompletenessTest}'s own note). So
 * this checks the one factory they all call, and then checks by reading that they all call it.
 */
class ConsoleStatusWidthTest {

    private static final Path MENUS =
            Path.of("modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/bridge");

    private static final List<String> STATION_MENUS = List.of(
            "HelmConsoleMenu.java", "EngineeringConsoleMenu.java", "TacticalConsoleMenu.java",
            "ScienceConsoleMenu.java", "CaptainConsoleMenu.java", "DamageControlConsoleMenu.java");

    @Test
    @DisplayName("the shared factory hands out exactly the array the block entity holds")
    void theFactoryMatchesTheBlockEntity() {
        assertEquals(BridgeStationBlockEntity.STATUS_SIZE,
                BridgeStationBlockEntity.statusData().getCount(),
                "every console menu sizes itself from this factory, so it must match the real array");
    }

    @Test
    @DisplayName("no role writes past the shared array it shares with the other two")
    void everyRoleFitsTheSharedArray() {
        assertTrue(BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE <= BridgeStationBlockEntity.STATUS_SIZE);
        assertTrue(BridgeStationBlockEntity.HELM_STATUS_SIZE <= BridgeStationBlockEntity.STATUS_SIZE);
        assertTrue(BridgeStationBlockEntity.TACTICAL_STATUS_SIZE <= BridgeStationBlockEntity.STATUS_SIZE);
        assertTrue(BridgeStationBlockEntity.TAC_IDX_SHIP_ALERT < BridgeStationBlockEntity.TACTICAL_STATUS_SIZE,
                "Tactical's alert index has to be inside Tactical's own prefix of the array");
    }

    @Test
    @DisplayName("no station console menu sizes its own status array by hand")
    void noMenuSizesItsOwnArray() throws IOException {
        for (String menu : STATION_MENUS) {
            String source = Files.readString(repositoryRoot().resolve(MENUS).resolve(menu));
            assertTrue(source.contains("BridgeStationBlockEntity.statusData()"),
                    menu + " must take its status array from the shared factory");
            assertTrue(!source.contains("new SimpleContainerData("),
                    menu + " builds its own status array; that is how a client menu comes to disagree"
                            + " with the server about how many slots exist");
        }
    }

    /** The repository root, from the working directory Gradle runs tests in. */
    private static Path repositoryRoot() {
        Path here = Path.of("").toAbsolutePath();
        while (here != null && !Files.exists(here.resolve("settings.gradle"))) {
            here = here.getParent();
        }
        if (here == null) {
            throw new IllegalStateException("could not find the repository root from " + Path.of("").toAbsolutePath());
        }
        return here;
    }
}
