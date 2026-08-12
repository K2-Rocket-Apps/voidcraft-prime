package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a synthetic Issue #5 run directory.
 *
 * <p>The default is a run that passes every check. Each test then changes one
 * thing and asserts that exactly the corresponding finding appears, which is the
 * only way to know a check is load-bearing rather than decorative.</p>
 *
 * <p>The record shapes here are copied from real probe output, not invented, so
 * a change to the probe's schema breaks these tests instead of silently making
 * the checker check nothing.</p>
 */
final class LifecycleEvidenceFixture {

    static final long SHIP_ID = 3L;
    static final String SERVER_THREAD = "Server thread";
    static final String PHYSICS_THREAD = "Physics thread";

    private final List<String> server = new ArrayList<>();
    private final List<String> clientA = new ArrayList<>();
    private final List<String> clientB = new ArrayList<>();
    private String profile = "full";
    private boolean writeClientB = true;

    static LifecycleEvidenceFixture passingFullRun() {
        LifecycleEvidenceFixture fixture = new LifecycleEvidenceFixture();
        fixture.buildPassingRun();
        return fixture;
    }

    static LifecycleEvidenceFixture passingBackendRun() {
        LifecycleEvidenceFixture fixture = new LifecycleEvidenceFixture();
        fixture.profile = "backend";
        fixture.writeClientB = false;
        fixture.buildPassingRun();
        return fixture;
    }

    private void buildPassingRun() {
        server.add(record("probe-initialised", "\"matrix\":\"conservative\",\"requestedBackend\":\"KRUNCH_CLASSIC\""));
        server.add(serverStarted());
        clientA.add(record("client-probe-initialised", "\"matrix\":\"conservative\""));
        if (writeClientB) {
            clientB.add(record("client-probe-initialised", "\"matrix\":\"conservative\""));
        }
        mark("boot");
        shipWorld("boot", 0, 0, List.of());
        mark("idle-baseline");
        shipWorld("idle-baseline", 0, 0, List.of());

        mark("clients-joined");
        shipWorld("clients-joined", 0, 0, List.of());
        clientShipWorld(clientA, "clients-joined", List.of());
        if (writeClientB) {
            clientShipWorld(clientB, "clients-joined", List.of());
        }

        mark("ship-created");
        shipWorld("ship-created", 1, 1, List.of(ship(-44.5, 0.0, "fixture-marker", true)));
        clientShipWorld(clientA, "ship-created", List.of(ship(-44.5, 0.0, null, true)));
        if (writeClientB) {
            clientShipWorld(clientB, "ship-created", List.of(ship(-44.5, 0.0, null, true)));
        }

        // Free fall: the plate leaves y=-44.5 and comes to rest on the surface.
        shipWorld("watch", 1, 1, List.of(ship(-50.0, -6.2, "fixture-marker", true)));
        mark("ship-fell");
        shipWorld("ship-fell", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));

        physicsSample("mass-probe", "burst-start", 0.0);
        mark("force-applied");
        physicsSample("lift-burst", "burst-start", 0.0);
        shipWorld("watch", 1, 1, List.of(ship(-58.0, 3.4, "fixture-marker", true)));
        mark("force-peak");
        shipWorld("force-peak", 1, 1, List.of(ship(-52.0, 4.1, "fixture-marker", true)));
        physicsSample("lift-burst", "burst-end", 4.1);
        mark("force-released");
        shipWorld("force-released", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));

        if ("full".equals(profile)) {
            mark("ship-unloaded");
            // The server keeps the ship loaded; the clients are the ones that
            // lose sight of it. Both halves of that are recorded.
            shipWorld("ship-unloaded", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
            clientShipWorld(clientA, "ship-unloaded", List.of());
            clientShipWorld(clientB, "ship-unloaded", List.of());
            mark("ship-reloaded");
            shipWorld("ship-reloaded", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
            clientShipWorld(clientA, "ship-reloaded", List.of(ship(-59.5, 0.0, null, true)));
            clientShipWorld(clientB, "ship-reloaded", List.of(ship(-59.5, 0.0, null, true)));

            clientB.add("{\"source\":\"client\",\"event\":\"client-disconnect-requested\",\"sequence\":9}");
            mark("client-b-disconnected");
            shipWorld("client-b-disconnected", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
            clientB.add(record("client-probe-initialised", "\"matrix\":\"conservative\""));
            mark("client-b-reconnected");
            shipWorld("client-b-reconnected", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
            clientShipWorld(clientB, "client-b-reconnected", List.of(ship(-59.5, 0.0, null, true)));
        }

        mark("pre-restart");
        shipWorld("pre-restart", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
        server.add(record("server-stopping", ""));
        server.add(record("server-stopped", "\"evidenceWriteFailures\":0"));

        server.add(serverStarted());
        mark("post-restart");
        shipWorld("post-restart", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
        clientShipWorld(clientA, "post-restart", List.of(ship(-59.5, 0.0, null, true)));
        if (writeClientB) {
            clientShipWorld(clientB, "post-restart", List.of(ship(-59.5, 0.0, null, true)));
        }

        if ("full".equals(profile)) {
            // The census and the corner query stay put across the cut; the mass
            // is what moves. Both are recorded, and the gate is on the mass.
            connectivity("before-split", "CONNECTED");
            solidComponents("before-split", 1);
            physicsSample("before-split", "burst-start", 0.0, 4900.0);
            mark("connectivity-split");
            shipWorld("connectivity-split", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
            connectivity("after-split", "CONNECTED");
            solidComponents("after-split", 1);
            physicsSample("after-split", "burst-start", 0.0, 4200.0);
            connectivity("after-merge", "CONNECTED");
            solidComponents("after-merge", 1);
            physicsSample("after-merge", "burst-start", 0.0, 4900.0);
            mark("connectivity-merge");
            shipWorld("connectivity-merge", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
        }

        mark("shutdown");
        shipWorld("shutdown", 1, 1, List.of(ship(-59.5, 0.0, "fixture-marker", true)));
        server.add(record("server-stopping", ""));
        server.add(record("server-stopped", "\"evidenceWriteFailures\":0"));
    }

    // -----------------------------------------------------------------------

    private static String record(String event, String extra) {
        String body = "\"source\":\"server\",\"event\":\"" + event + "\",\"thread\":\"" + SERVER_THREAD + "\"";
        return "{" + body + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private static String serverStarted() {
        return record("server-started", "\"serverThread\":\"" + SERVER_THREAD + "\",\"shipWorldPresent\":true");
    }

    private void mark(String label) {
        // The connectivity phases are the only ones where the probe's per-phase
        // event counters are expected to be non-zero.
        int split = "connectivity-split".equals(label) ? 3 : 0;
        int merge = "connectivity-merge".equals(label) ? 2 : 0;
        server.add(record("mark", "\"label\":\"" + label + "\",\"splitEventsTotal\":120,"
                + "\"mergeEventsTotal\":300,\"splitEventsSincePreviousMark\":" + split
                + ",\"mergeEventsSincePreviousMark\":" + merge));
    }

    private void shipWorld(String label, int allCount, int loadedCount, List<String> ships) {
        server.add(record("ship-world", "\"label\":\"" + label + "\",\"allShipCount\":" + allCount
                + ",\"loadedShipCount\":" + loadedCount
                + ",\"performance\":{\"averageTickTimeMillis\":2.4,\"tickSamples\":100,"
                + "\"tickTimeP50Millis\":2.1,\"tickTimeP95Millis\":4.7,\"heapUsedBytes\":734003200}"
                + ",\"ships\":[" + String.join(",", ships) + "]"));
    }

    private void clientShipWorld(List<String> sink, String label, List<String> ships) {
        sink.add("{\"source\":\"client\",\"event\":\"client-ship-world\",\"label\":\"" + label
                + "\",\"allShipCount\":" + ships.size() + ",\"loadedShipCount\":" + ships.size()
                + ",\"ships\":[" + String.join(",", ships) + "]}");
    }

    private void physicsSample(String label, String kind, double velocityY) {
        physicsSample(label, kind, velocityY, 4900.0);
    }

    private void physicsSample(String label, String kind, double velocityY, double mass) {
        server.add(record("physics-sample", "\"kind\":\"" + kind + "\",\"label\":\"" + label
                + "\",\"shipId\":" + SHIP_ID + ",\"physicsThread\":\"" + PHYSICS_THREAD
                + "\",\"drainedOnThread\":\"" + SERVER_THREAD + "\",\"mass\":" + mass + ",\"deltaMillis\":16.6"
                + ",\"velocityInWorld\":[0.0," + velocityY + ",0.0]"));
    }

    private void connectivity(String label, String status) {
        server.add(record("connectivity", "\"label\":\"" + label + "\",\"connectedBySolid\":\"" + status + "\""));
    }

    private void solidComponents(String label, int count) {
        server.add(record("solid-components", "\"label\":\"" + label + "\",\"shipId\":" + SHIP_ID
                + ",\"shipPresent\":true,\"solidComponentCount\":" + count));
    }

    static String ship(double y, double velocityY, String marker, boolean loaded) {
        String markerJson = marker == null ? "null" : "{\"marker\":\"" + marker + "\"}";
        return "{\"shipId\":" + SHIP_ID + ",\"slug\":\"flatboat-viewer-racer\",\"loaded\":" + loaded
                + ",\"positionInWorld\":[0.5," + y + ",0.5]"
                + ",\"velocityInWorld\":[0.0," + velocityY + ",0.0]"
                + ",\"shipAabb\":[-28669955,128,12290044,-28669948,129,12290051]"
                + ",\"marker\":" + markerJson + "}";
    }

    LifecycleEvidenceFixture replaceInServer(String needle, String replacement) {
        server.replaceAll(line -> line.replace(needle, replacement));
        return this;
    }

    LifecycleEvidenceFixture removeServerRecordsWith(String needle) {
        server.removeIf(line -> line.contains(needle));
        return this;
    }

    LifecycleEvidenceFixture appendServer(String line) {
        server.add(line);
        return this;
    }

    LifecycleEvidenceFixture withoutClientB() {
        writeClientB = false;
        return this;
    }

    LifecycleEvidenceFixture replaceInClientB(String needle, String replacement) {
        clientB.replaceAll(line -> line.replace(needle, replacement));
        return this;
    }

    LifecycleEvidenceFixture replaceInClientA(String needle, String replacement) {
        clientA.replaceAll(line -> line.replace(needle, replacement));
        return this;
    }

    private String matrix = "conservative";
    private String backend = "KRUNCH_CLASSIC";

    LifecycleEvidenceFixture forCell(String matrix, String backend) {
        this.matrix = matrix;
        this.backend = backend;
        return this;
    }

    /**
     * Writes one run directory per approved matrix cell.
     *
     * <p>The gate requires all six, because ADR-0005's backend and matrix policy
     * rests on all six having been run. A test that wants a clean result has to
     * present what a clean run actually looks like.</p>
     */
    static Path writeCompleteMatrixTo(Path root) throws IOException {
        for (String matrix : List.of("conservative", "candidate")) {
            for (String backend : List.of("KRUNCH_CLASSIC", "KRUNCH_PHYSX", "KRUNCH_JOLT")) {
                LifecycleEvidenceFixture cell = "KRUNCH_CLASSIC".equals(backend)
                        ? passingFullRun()
                        : passingBackendRun();
                cell.forCell(matrix, backend).writeTo(root,
                        matrix + "-" + backend.toLowerCase(java.util.Locale.ROOT).replace('_', '-'));
            }
        }
        return root;
    }

    /** Writes the run directory and returns the root that the checker is pointed at. */
    Path writeTo(Path root, String runName) throws IOException {
        Path run = root.resolve(runName);
        Files.createDirectories(run);
        Files.writeString(run.resolve("run-environment.txt"),
                "label=" + runName + "\nmatrix=" + matrix + "\nrequestedBackend=" + backend
                        + "\nprofile=" + profile + "\nclients=" + (writeClientB ? 2 : 1) + "\n",
                StandardCharsets.UTF_8);
        // Real runs always have one; its absence, and a backend-correction line
        // inside it, are both findings.
        Files.writeString(run.resolve("log-signatures.txt"),
                "# Issue #5 log signatures — " + runName + "\n\n## server\n"
                        + "  [00:00:00] [Server thread/INFO] (Minecraft) [STDOUT]: "
                        + "KrunchPhysicsAPISharedLibraryLoader loading library KrunchJni\n",
                StandardCharsets.UTF_8);
        Files.writeString(run.resolve("evidence-server.jsonl"), String.join("\n", server) + "\n",
                StandardCharsets.UTF_8);
        Files.writeString(run.resolve("evidence-clientA.jsonl"), String.join("\n", clientA) + "\n",
                StandardCharsets.UTF_8);
        if (writeClientB) {
            Files.writeString(run.resolve("evidence-clientB.jsonl"), String.join("\n", clientB) + "\n",
                    StandardCharsets.UTF_8);
        }
        return root;
    }
}
