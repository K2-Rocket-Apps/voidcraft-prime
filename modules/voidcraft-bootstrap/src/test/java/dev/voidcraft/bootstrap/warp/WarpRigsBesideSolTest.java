package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The warp's live runs build their ships 40 km from the middle of Sol, a fortieth of the way to Earth. Since ADR-0180 a
 * hull and her crew burn there, and what the run judges is then the heat and not the warp.
 */
class WarpRigsBesideSolTest {

    private static final List<Path> RIGS = List.of(Path.of("verification/warp-visuals"),
            Path.of("verification/warp-crew"), Path.of("verification/issue-43-warp/live"),
            Path.of("verification/issue-791-warp-hull"));

    /** The command that starts a server: to the end of the shell's line, or of Python's list. */
    private static final Pattern STARTS =
            Pattern.compile("\\./gradlew runServer[^\n]*|\"\\./gradlew\", \"runServer\"[^]]*]");

    @Test
    @DisplayName("every server a warp's live run starts beside Sol has the heat and radiation of the stars off")
    void theStarsDoNotBurnThem() throws IOException {
        List<String> servers = new ArrayList<>();
        List<String> burning = new ArrayList<>();
        for (Path folder : RIGS) {
            try (Stream<Path> files = Files.list(folder)) {
                for (Path file : files.filter(f -> f.toString().matches(".*\\.(sh|py)")).sorted().toList()) {
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    Matcher command = STARTS.matcher(text);
                    while (command.find()) {
                        servers.add(file.toString());
                        if (!command.group().contains("-Dvoidcraft.environment=off")) {
                            burning.add(file.toString());
                        }
                    }
                }
            }
        }
        assertTrue(servers.size() >= 6, "only found " + servers);
        assertEquals(List.of(), burning);
    }
}
