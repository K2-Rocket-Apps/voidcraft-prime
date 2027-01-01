package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The 40 km launch site is inside Sol's heat and radiation zone (ADR-0180). */
class WarpRigsBesideSolTest {

    private static final Pattern SERVER = Pattern.compile(
            "\\./gradlew runServer[^\\n]*|\"\\./gradlew\", \"runServer\"[^]]*]"
                    + "|gradle\\(\"runServer\"\\) \\+ \\[[^]]*]");

    @ParameterizedTest
    @ValueSource(strings = {"verification/warp-crew/capture.sh", "verification/warp-visuals/capture.sh",
        "verification/issue-43-warp/live/warp_live.py", "verification/issue-43-warp/phase0/same_dimension_move.py",
        "verification/issue-791-warp-hull/run.py", "scripts/warp-poc.py"})
    void sunlightDoesNotDestroyTheHelmBeforeTheWarpTest(String rig) throws IOException {
        Matcher command = SERVER.matcher(Files.readString(Path.of(rig)));
        assertTrue(command.find(), rig);
        do {
            assertTrue(command.group().contains("-Dvoidcraft.environment=off"), rig);
        } while (command.find());
    }
}
