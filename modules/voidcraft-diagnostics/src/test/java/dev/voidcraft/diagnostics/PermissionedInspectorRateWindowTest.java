package dev.voidcraft.diagnostics;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Every permissioned inspector refuses a replayed tick, and the next one written will too.
 *
 * <p>Issue #145 was one inspector out of six resetting its per-tick read budget on <em>any</em>
 * tick change rather than only on a later one. A caller that supplies its own {@code TickStamp}
 * reopened an exhausted window by naming an earlier tick, so alternating between two values gave
 * unlimited reads of the one surface that discloses hidden per-observer knowledge. Five siblings
 * already had the guard; the sixth did not, and nothing in the repository noticed for two issues.
 *
 * <p>Each inspector's own test asserts its own refusal. What none of them could assert is the
 * property across the set — that a seventh inspector, added later by someone who copied the wrong
 * sibling, is not silently the new hole. So this reads the sources and requires the comparison.
 *
 * <p>It is a source-text assertion, which is a blunt instrument, and it is used here for the same
 * reason {@code LockEwarBootstrapWiringTest} uses one: the property is "this guard exists in every
 * member of a set that grows over time", and there is no seam through which a plain JVM test can
 * enumerate six unrelated inspectors' rate windows and drive each one's fixtures.
 */
class PermissionedInspectorRateWindowTest {

    /** {@code someTick.tick() < otherTick.tick()} or {@code ... < other.tick}, however spelled. */
    private static final Pattern BACKWARDS_GUARD =
            Pattern.compile("\\w+\\.tick\\(\\)\\s*<\\s*\\w+(\\.tick\\(\\))?");

    @Test
    @DisplayName("every permissioned inspector refuses a tick earlier than the principal's last")
    void everyPermissionedInspectorRefusesAReplayedTick() {
        List<Path> inspectors = permissionedInspectors();
        assertTrue(inspectors.size() >= 6,
                "found only " + inspectors.size() + " permissioned inspectors; this test is "
                        + "supposed to cover the whole set, so a shrinking count means it has "
                        + "stopped finding them rather than that they stopped existing");

        List<String> unguarded = new ArrayList<>();
        for (Path inspector : inspectors) {
            String source = read(inspector);
            if (!source.contains("RateWindow")) {
                // An inspector with no per-principal budget has no window to reopen.
                continue;
            }
            if (!BACKWARDS_GUARD.matcher(source).find()) {
                unguarded.add(inspector.getFileName().toString());
            }
        }
        assertTrue(unguarded.isEmpty(),
                unguarded + " keep a per-principal rate window but never compare the incoming tick "
                        + "against the one the principal last used. A budget that resets on any "
                        + "change is not a budget: the caller picks the tick, so alternating "
                        + "between two values reopens the window on every call. Refuse a tick "
                        + "earlier than the stored one, as the other inspectors do.");
    }

    @Test
    @DisplayName("no inspector resets its window on a bare inequality, which is the old defect")
    void noInspectorResetsOnABareInequality() {
        List<String> offenders = new ArrayList<>();
        for (Path inspector : permissionedInspectors()) {
            String source = read(inspector);
            if (source.contains("RateWindow") && source.contains("!= now.tick()")) {
                offenders.add(inspector.getFileName().toString());
            }
        }
        assertTrue(offenders.isEmpty(),
                offenders + " branch on the tick being merely different from the stored one. That "
                        + "is the exact shape Issue #145 closed: it treats a replayed tick as a "
                        + "new window. Compare the two directions separately.");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The module's permissioned inspector sources, located from the compiled classes rather than
     * from a relative path, so the test does not depend on the directory Gradle forked the JVM in.
     *
     * @return every {@code Permissioned*Inspector.java} under this module's main sources
     */
    private static List<Path> permissionedInspectors() {
        Path candidate = classRoot();
        Path relative = Path.of(
                "modules", "voidcraft-diagnostics", "src", "main", "java",
                "dev", "voidcraft", "diagnostics");
        while (candidate != null) {
            Path sources = candidate.resolve(relative);
            if (Files.isDirectory(sources)) {
                try (Stream<Path> walk = Files.walk(sources)) {
                    return walk.filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString()
                                    .matches("Permissioned\\w*Inspector\\.java"))
                            .sorted()
                            .toList();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("could not locate " + relative + " above " + classRoot());
    }

    private static Path classRoot() {
        try {
            return Path.of(PermissionedInspectorRateWindowTest.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled test classes", e);
        }
    }
}
