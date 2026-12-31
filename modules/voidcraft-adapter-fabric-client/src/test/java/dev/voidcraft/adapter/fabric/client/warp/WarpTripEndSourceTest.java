package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.WarpVisuals;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Round 5 (2026-12-28, {@code bugs9/{riptide,transwarp}-up-early.mp4}): {@code WarpClient.stepOff} forgot the trip and
 * only then asked the visuals which way she went, so one who flew off a transwarp or a Riptide in her spin-up saw her
 * go with normal warp's bubble and net. {@link WarpVisuals#end} now hands back what the trip was; these read the
 * client's own source and refuse the shape that let it happen: once a statement has ended the trip, nothing after it in
 * the same block reads the visuals, directly or in a teardown it calls (picture, sound, camera, rattle, hold).
 */
class WarpTripEndSourceTest {

    private static final Path WARP = Path.of(
            "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/warp");
    private static final Pattern METHOD = Pattern.compile(
            "(?m)^    (?:public |private |protected )?(?:static )?(?:final )?[\\w<>\\[\\]., ?]+ (\\w+)\\([^;{]*\\)"
                    + "\\s*(?:throws [\\w., ]+)?\\{");
    private static final Pattern CALL = Pattern.compile("\\b([A-Z]\\w*)\\.(\\w+)\\(");
    private static final Pattern READS = Pattern.compile("VISUALS\\.|visuals\\(\\)");

    @Test
    void theVisualsHaveNoWayToForgetATripWithoutHandingItBack() {
        assertFalse(Arrays.stream(WarpVisuals.class.getMethods()).anyMatch(m -> m.getName().equals("invalidate")),
                "a trip is ended with end(now), which gives back what it was");
    }

    @Test
    void nothingOfATripIsReadFromTheVisualsAfterItIsEnded() throws IOException {
        String client = source("WarpClient");
        Set<String> ending = endingMethods(client);
        assertTrue(ending.containsAll(List.of("forget", "endCrew", "stepOff")),
                "the client's teardowns are all found: " + ending);
        Set<Integer> declared = new HashSet<>();
        Matcher m = METHOD.matcher(client);
        while (m.find()) {
            declared.add(m.start(1));
        }
        Matcher end = endingCall(ending).matcher(client);
        int seen = 0;
        List<String> faults = new ArrayList<>();
        while (end.find()) {
            if (declared.contains(end.start())) {
                continue;
            }
            seen++;
            String after = restOfBlock(client, end.start());
            Matcher read = READS.matcher(after);
            if (read.find()) {
                faults.add("after " + end.group().trim() + " at line " + line(client, end.start()) + ": "
                        + after.substring(read.start(), Math.min(after.length(), read.start() + 60)).trim());
            }
            Matcher call = CALL.matcher(after);
            while (call.find()) {
                callee(call.group(1), call.group(2), 3, new HashSet<>()).ifPresent(faults::add);
            }
        }
        assertTrue(seen >= 6, "every place a trip is ended is looked at (" + seen + ")");
        assertEquals(List.of(), faults, "the trip is read from what end(now) handed back, never after it");
    }

    /** @return why a teardown called after a trip ended reads the visuals, if it does */
    private static java.util.Optional<String> callee(String type, String method, int depth, Set<String> visited)
            throws IOException {
        Path file = repoRoot().resolve(WARP).resolve(type + ".java");
        if (depth == 0 || !visited.add(type + "." + method) || type.equals("WarpClient")
                || !Files.isRegularFile(file)) {
            return java.util.Optional.empty();
        }
        String text = strip(Files.readString(file));
        for (String body : bodies(text, method)) {
            Matcher read = READS.matcher(body);
            if (read.find()) {
                return java.util.Optional.of(type + "." + method + " reads the visuals after the trip ended");
            }
            Matcher call = CALL.matcher(body);
            while (call.find()) {
                java.util.Optional<String> deeper = callee(call.group(1), call.group(2), depth - 1, visited);
                if (deeper.isPresent()) {
                    return deeper;
                }
            }
        }
        return java.util.Optional.empty();
    }

    /** The client's own methods that end the trip: they call end(now), or one that does. */
    private static Set<String> endingMethods(String client) {
        Set<String> ending = new LinkedHashSet<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            Matcher m = METHOD.matcher(client);
            while (m.find()) {
                String name = m.group(1);
                String body = client.substring(m.end(), close(client, m.end() - 1));
                if (!ending.contains(name) && endingCall(ending).matcher(body).find()) {
                    ending.add(name);
                    grew = true;
                }
            }
        }
        return ending;
    }

    private static Pattern endingCall(Set<String> ending) {
        String own = ending.isEmpty() ? "" : "|(?<![\\w.])(?:" + String.join("|", ending) + ")\\(";
        return Pattern.compile("VISUALS\\.end\\(" + own);
    }

    /** @return the rest of the block the statement at {@code at} is in, after that statement */
    private static String restOfBlock(String text, int at) {
        int depth = 0;
        int open = at;
        while (open > 0) {
            open--;
            char c = text.charAt(open);
            if (c == '}') {
                depth++;
            } else if (c == '{' && depth-- == 0) {
                break;
            }
        }
        int close = close(text, open);
        int semi = at;
        int parens = 0;
        while (semi < close) {
            char c = text.charAt(semi);
            if (c == '(') {
                parens++;
            } else if (c == ')') {
                parens--;
            } else if (c == ';' && parens == 0) {
                break;
            }
            semi++;
        }
        return text.substring(Math.min(semi + 1, close), close);
    }

    private static List<String> bodies(String text, String method) {
        List<String> found = new ArrayList<>();
        Matcher m = METHOD.matcher(text);
        while (m.find()) {
            if (m.group(1).equals(method)) {
                found.add(text.substring(m.end(), close(text, m.end() - 1)));
            }
        }
        return found;
    }

    /** @return the index of the brace closing the one at {@code open} */
    private static int close(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        throw new IllegalStateException("unbalanced braces from " + open);
    }

    private static int line(String text, int at) {
        return (int) text.substring(0, at).chars().filter(c -> c == '\n').count() + 1;
    }

    private static String source(String type) throws IOException {
        return strip(Files.readString(repoRoot().resolve(WARP).resolve(type + ".java")));
    }

    /** Comments, strings and characters blanked to spaces, so that their words and braces are not read as code. */
    private static String strip(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '/') {
                while (i < text.length() && text.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? text.length() : end + 2;
                for (; i < end; i++) {
                    out.append(text.charAt(i) == '\n' ? '\n' : ' ');
                }
            } else if (c == '"' || c == '\'') {
                out.append(' ');
                i++;
                while (i < text.length() && text.charAt(i) != c) {
                    int width = text.charAt(i) == '\\' ? 2 : 1;
                    out.append(" ".repeat(width));
                    i += width;
                }
                out.append(' ');
                i++;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static Path repoRoot() {
        Path candidate = Path.of("").toAbsolutePath();
        while (candidate != null) {
            if (Files.isRegularFile(candidate.resolve("settings.gradle"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("could not locate the repository root (settings.gradle) from "
                + Path.of("").toAbsolutePath());
    }
}
