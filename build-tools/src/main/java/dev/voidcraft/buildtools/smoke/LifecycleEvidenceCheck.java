package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Judges the Issue #5 runtime evidence.
 *
 * <p>The scenario driver produces evidence; this decides whether the evidence
 * shows what Issue #5's acceptance criteria require. Keeping the judgement here
 * rather than in the shell that produced the run means the committed artefacts
 * are re-judged by {@code ./gradlew build} on every CI run, by a tool with its
 * own tests, instead of being trusted because a script printed PASS once.</p>
 *
 * <p>Every check below corresponds to something the issue asks for, and every
 * one of them has a test that makes it fail. A check nobody can make fail is not
 * a gate.</p>
 */
public final class LifecycleEvidenceCheck {

    public record Finding(String run, String code, String detail) {

        String render() {
            return run + ": " + code + (detail.isEmpty() ? "" : " — " + detail);
        }
    }

    /** Phases every run must reach, whatever its profile. */
    private static final List<String> CORE_PHASES = List.of(
            "boot", "idle-baseline", "clients-joined", "ship-created", "ship-fell",
            "force-applied", "force-peak", "force-released",
            "pre-restart", "post-restart", "shutdown");

    /** Phases only the two-client profile runs. */
    private static final List<String> FULL_PHASES = List.of(
            "ship-unloaded", "ship-reloaded",
            "client-b-disconnected", "client-b-reconnected",
            "connectivity-split", "connectivity-merge");

    /** The marker the scenario stamps on the fixture ship before the restart. */
    private static final String FIXTURE_MARKER = "fixture-marker";

    /**
     * Free fall from y=-45 to the superflat surface is roughly sixteen blocks;
     * one block of travel is far below that and far above the noise in a
     * resting ship's transform.
     */
    private static final double MINIMUM_OBSERVED_TRAVEL = 1.0;

    /** An upward burst of thirty times the ship's weight; half a block per second is a very low bar. */
    private static final double MINIMUM_LIFT_VELOCITY = 0.5;

    /**
     * Client and server are compared only where the ship is at rest, so this is
     * a consistency bound, not a synchronisation guarantee. Two blocks is wide
     * enough for a tick of offset and far narrower than any real divergence.
     */
    private static final double CLIENT_POSITION_TOLERANCE = 2.0;

    private LifecycleEvidenceCheck() {
    }

    public static List<Finding> check(Path root) throws IOException {
        List<Finding> findings = new ArrayList<>();
        List<Path> runs;
        if (!Files.isDirectory(root)) {
            findings.add(new Finding(root.toString(), "NO_RUNS", "evidence root does not exist"));
            return findings;
        }
        try (Stream<Path> children = Files.list(root)) {
            runs = children.filter(Files::isDirectory)
                    .filter(candidate -> Files.isRegularFile(candidate.resolve("run-environment.txt")))
                    .sorted()
                    .toList();
        }
        if (runs.isEmpty()) {
            findings.add(new Finding(root.toString(), "NO_RUNS",
                    "no subdirectory contains run-environment.txt"));
            return findings;
        }
        for (Path run : runs) {
            checkRun(run, findings);
        }
        checkMatrixCoverage(root, runs, findings);
        findings.sort(Comparator.comparing(Finding::run).thenComparing(Finding::code));
        return findings;
    }

    /** The two Loader/Fabric-API matrices ADR-0001 approved. */
    private static final List<String> MATRICES = List.of("conservative", "candidate");

    /** The three physics backends ADR-0001 approved. */
    private static final List<String> BACKENDS =
            List.of("KRUNCH_CLASSIC", "KRUNCH_PHYSX", "KRUNCH_JOLT");

    /**
     * ADR-0005's backend and matrix policy rests on every approved combination
     * having been run. Without this the gate is satisfied by any one surviving
     * run directory, so deleting five of six cells would still report CLEAN and
     * the decision would keep citing evidence that is no longer there.
     */
    private static void checkMatrixCoverage(Path root, List<Path> runs, List<Finding> findings)
            throws IOException {
        Set<String> covered = new LinkedHashSet<>();
        for (Path run : runs) {
            Map<String, String> environment = readEnvironment(run.resolve("run-environment.txt"));
            String matrix = environment.get("matrix");
            String backend = environment.get("requestedBackend");
            if (matrix != null && backend != null) {
                covered.add(matrix + "/" + backend);
            }
        }
        List<String> missing = new ArrayList<>();
        for (String matrix : MATRICES) {
            for (String backend : BACKENDS) {
                if (!covered.contains(matrix + "/" + backend)) {
                    missing.add(matrix + "/" + backend);
                }
            }
        }
        if (!missing.isEmpty()) {
            findings.add(new Finding(root.getFileName() == null ? root.toString()
                    : root.getFileName().toString(),
                    "MATRIX_CELL_MISSING", "no run covers " + String.join(", ", missing)));
        }
    }

    private static void checkRun(Path runDir, List<Finding> findings) throws IOException {
        String run = runDir.getFileName().toString();
        Map<String, String> environment = readEnvironment(runDir.resolve("run-environment.txt"));
        boolean full = !"backend".equals(environment.getOrDefault("profile", "full"));

        Path serverFile = runDir.resolve("evidence-server.jsonl");
        if (!Files.isRegularFile(serverFile)) {
            findings.add(new Finding(run, "MISSING_SERVER_EVIDENCE", serverFile.getFileName().toString()));
            return;
        }
        List<Map<String, Object>> server = readRecords(serverFile, run, findings);

        List<Integer> starts = indicesOf(server, "server-started");
        if (starts.isEmpty()) {
            findings.add(new Finding(run, "NO_SERVER_START", "no server-started record"));
            return;
        }
        checkShutdown(run, server, starts, findings);
        checkPhases(run, server, full, findings);

        String serverThread = string(server.get(starts.get(0)), "serverThread");
        Set<Long> shipIds = shipIdsIn(server, 0);
        if (shipIds.isEmpty()) {
            findings.add(new Finding(run, "NO_SHIP_CREATED", "no ship ever appeared in a ship-world sample"));
        } else if (shipIds.size() > 1) {
            findings.add(new Finding(run, "UNSTABLE_SHIP_ID", "observed ship ids " + shipIds));
        }

        checkMotion(run, server, findings);
        checkBackendWasAccepted(runDir, run, findings);
        checkPerformanceBaseline(run, server, findings);
        checkPhysicsThread(run, server, serverThread, findings);
        checkForce(run, server, findings);
        checkRestart(run, server, starts, findings);

        for (Map<String, Object> record : server) {
            if ("command-failed".equals(string(record, "event"))) {
                findings.add(new Finding(run, "COMMAND_FAILED", String.valueOf(record.get("reason"))));
                break;
            }
        }

        if (full) {
            checkShipSurvivedThePlayersLeaving(run, server, findings);
            checkConnectivity(run, server, findings);
        }
        checkClients(runDir, run, server, shipIds, full, findings);
    }

    // -----------------------------------------------------------------------

    private static void checkShutdown(String run, List<Map<String, Object>> server, List<Integer> starts,
            List<Finding> findings) {
        List<Integer> stops = indicesOf(server, "server-stopped");
        if (stops.isEmpty() || stops.get(stops.size() - 1) < starts.get(starts.size() - 1)) {
            findings.add(new Finding(run, "NO_CLEAN_SHUTDOWN",
                    "the last server start was not followed by a server-stopped record"));
        }
        for (Integer stop : stops) {
            Object failures = server.get(stop).get("evidenceWriteFailures");
            if (!(failures instanceof Double count)) {
                // Absent means "this run does not say whether it lost evidence",
                // which is not the same as "it lost none".
                findings.add(new Finding(run, "EVIDENCE_WRITE_FAILURE",
                        "a server-stopped record does not report its evidence write failures"));
                break;
            }
            if (count.doubleValue() != 0.0) {
                findings.add(new Finding(run, "EVIDENCE_WRITE_FAILURE",
                        "the probe failed to write " + count.intValue() + " evidence records"));
                break;
            }
        }
    }

    private static void checkPhases(String run, List<Map<String, Object>> server, boolean full,
            List<Finding> findings) {
        Set<String> observed = new LinkedHashSet<>();
        for (Map<String, Object> record : server) {
            if ("mark".equals(string(record, "event"))) {
                observed.add(string(record, "label"));
            }
        }
        List<String> required = new ArrayList<>(CORE_PHASES);
        if (full) {
            required.addAll(FULL_PHASES);
        }
        for (String phase : required) {
            if (!observed.contains(phase)) {
                findings.add(new Finding(run, "MISSING_PHASE", phase));
            }
        }
    }

    private static void checkMotion(String run, List<Map<String, Object>> server, List<Finding> findings) {
        double lowest = Double.MAX_VALUE;
        double highest = -Double.MAX_VALUE;
        for (Map<String, Object> ship : shipsIn(server, 0)) {
            double y = componentY(ship.get("positionInWorld"));
            if (Double.isNaN(y)) {
                continue;
            }
            lowest = Math.min(lowest, y);
            highest = Math.max(highest, y);
        }
        if (highest - lowest <= MINIMUM_OBSERVED_TRAVEL) {
            findings.add(new Finding(run, "NO_SHIP_MOTION",
                    "the ship never moved more than " + MINIMUM_OBSERVED_TRAVEL
                            + " blocks, which is what dummy physics would look like"));
        }
    }

    /**
     * Issue #5 asks for an idle baseline and a simple-motion baseline, because
     * ADR-0003's budgets assume a per-tick reserve underneath Minecraft and
     * Valkyrien Skies that nobody has measured. Both have to be present and both
     * have to be real numbers.
     */
    /**
     * The weakest link in the backend evidence, checked for what it can be.
     *
     * <p>Nothing in the public Valkyrien Skies surface reports the active
     * physics pipeline, and the native-loader line is identical whichever
     * backend is configured. What a run can show is that the backend it asked
     * for was not rejected: an unrecognised name is corrected to
     * {@code KRUNCH_CLASSIC} with this exact warning and a server that starts
     * anyway, which the negative experiments demonstrate. Its presence in a
     * cell's log signatures means that cell ran something other than what its
     * directory name says.</p>
     */
    private static void checkBackendWasAccepted(Path runDir, String run, List<Finding> findings)
            throws IOException {
        Path signatures = runDir.resolve("log-signatures.txt");
        if (!Files.isRegularFile(signatures)) {
            findings.add(new Finding(run, "NO_LOG_SIGNATURES",
                    "log-signatures.txt is missing, so the requested backend cannot be shown to have"
                            + " been accepted"));
            return;
        }
        for (String line : Files.readAllLines(signatures, StandardCharsets.UTF_8)) {
            if (line.contains("physicsBackend was corrected")) {
                findings.add(new Finding(run, "BACKEND_REJECTED",
                        "Valkyrien Skies corrected the requested backend: " + line.trim()));
                return;
            }
        }
    }

    private static void checkPerformanceBaseline(String run, List<Map<String, Object>> server,
            List<Finding> findings) {
        boolean idle = false;
        boolean motion = false;
        for (Map<String, Object> record : server) {
            if (!"ship-world".equals(string(record, "event"))) {
                continue;
            }
            if (!(record.get("performance") instanceof Map<?, ?> performance)) {
                continue;
            }
            if (!(performance.get("averageTickTimeMillis") instanceof Double tickTime)
                    || tickTime.doubleValue() <= 0.0) {
                continue;
            }
            String label = string(record, "label");
            if ("idle-baseline".equals(label)) {
                idle = true;
            }
            if ("ship-fell".equals(label) || "force-peak".equals(label)) {
                motion = true;
            }
        }
        if (!idle || !motion) {
            findings.add(new Finding(run, "NO_PERFORMANCE_BASELINE",
                    "idle baseline present: " + idle + ", simple-motion baseline present: " + motion));
        }
    }

    private static void checkPhysicsThread(String run, List<Map<String, Object>> server, String serverThread,
            List<Finding> findings) {
        // Every comparison below is against serverThread. Without this, a
        // server-started record missing that one field would turn both thread
        // checks into no-ops that still report success.
        if (serverThread == null || serverThread.isBlank()) {
            findings.add(new Finding(run, "NO_SERVER_THREAD_RECORDED",
                    "the server-started record names no server thread, so the thread checks cannot run"));
            return;
        }

        boolean sawSample = false;
        boolean onServerThread = false;
        boolean drainedElsewhere = false;
        int unattributed = 0;
        Set<String> physicsThreads = new LinkedHashSet<>();
        for (Map<String, Object> record : server) {
            if (!"physics-sample".equals(string(record, "event"))) {
                continue;
            }
            sawSample = true;
            String physicsThread = string(record, "physicsThread");
            String drained = string(record, "drainedOnThread");
            // A sample that names neither thread proves nothing about either,
            // and `serverThread.equals(null)` is false, so it would otherwise
            // pass both checks by omission.
            if (physicsThread == null || physicsThread.isBlank() || drained == null || drained.isBlank()) {
                unattributed++;
                continue;
            }
            physicsThreads.add(physicsThread);
            if (serverThread.equals(physicsThread)) {
                onServerThread = true;
            }
            if (!serverThread.equals(drained)) {
                drainedElsewhere = true;
            }
        }
        if (unattributed > 0) {
            findings.add(new Finding(run, "UNATTRIBUTED_PHYSICS_SAMPLE",
                    unattributed + " physics sample(s) named no producing or draining thread"));
        }
        // The probe's per-ship state assumes one physics thread. That is an
        // observation about this release, not a contract, so every run has to
        // re-establish it rather than inherit it.
        if (physicsThreads.size() > 1) {
            findings.add(new Finding(run, "MULTIPLE_PHYSICS_THREADS",
                    "physics ticks arrived on " + physicsThreads
                            + "; the probe's per-ship state assumes one"));
        }
        if (!sawSample) {
            findings.add(new Finding(run, "NO_PHYSICS_SAMPLE",
                    "the physics-thread probe published nothing"));
            return;
        }
        if (onServerThread) {
            findings.add(new Finding(run, "PHYSICS_ON_SERVER_THREAD",
                    "a physics tick ran on " + serverThread));
        }
        if (drainedElsewhere) {
            findings.add(new Finding(run, "PHYSICS_DRAINED_OFF_SERVER_THREAD",
                    "physics samples reached the evidence file from a thread other than " + serverThread));
        }
    }

    private static void checkForce(String run, List<Map<String, Object>> server, List<Finding> findings) {
        int forceApplied = indexOfMark(server, "force-applied");
        if (forceApplied < 0) {
            return;
        }
        // NaN has to be filtered before the maximum, not after. Math.max is
        // NaN-absorbing and `NaN < 0.5` is false, so a single unreadable
        // velocity anywhere after the burst would have silently disabled this
        // check for the rest of the run — and the probe's encoder deliberately
        // writes a non-finite velocity as the string "NaN" so the observation
        // survives, which is exactly the input that would have triggered it.
        double fastestRise = 0.0;
        int unreadable = 0;
        List<Object> velocities = new ArrayList<>();
        for (int index = forceApplied; index < server.size(); index++) {
            Map<String, Object> record = server.get(index);
            if ("physics-sample".equals(string(record, "event"))) {
                velocities.add(record.get("velocityInWorld"));
            }
        }
        for (Map<String, Object> ship : shipsIn(server, forceApplied)) {
            velocities.add(ship.get("velocityInWorld"));
        }
        for (Object velocity : velocities) {
            double rise = componentY(velocity);
            if (Double.isNaN(rise)) {
                unreadable++;
                continue;
            }
            fastestRise = Math.max(fastestRise, rise);
        }
        if (unreadable > 0) {
            findings.add(new Finding(run, "UNREADABLE_VELOCITY",
                    unreadable + " velocity sample(s) after the force burst were not numeric"));
        }
        if (fastestRise < MINIMUM_LIFT_VELOCITY) {
            findings.add(new Finding(run, "FORCE_HAD_NO_EFFECT",
                    "fastest upward velocity after the burst was " + fastestRise));
        }
    }

    private static void checkRestart(String run, List<Map<String, Object>> server, List<Integer> starts,
            List<Finding> findings) {
        if (starts.size() < 2) {
            findings.add(new Finding(run, "NO_RESTART",
                    "the server was started " + starts.size() + " time(s); the scenario requires a restart"));
            return;
        }
        int lastStart = starts.get(starts.size() - 1);
        List<Map<String, Object>> after = shipsIn(server, lastStart);
        if (after.isEmpty()) {
            findings.add(new Finding(run, "MARKER_LOST_ON_RESTART",
                    "no ship was observed at all after the restart"));
            return;
        }
        boolean markerSurvived = false;
        for (Map<String, Object> ship : after) {
            Object marker = ship.get("marker");
            if (marker instanceof Map<?, ?> attachment
                    && FIXTURE_MARKER.equals(attachment.get("marker"))) {
                markerSurvived = true;
                break;
            }
        }
        if (!markerSurvived) {
            findings.add(new Finding(run, "MARKER_LOST_ON_RESTART",
                    "the persisted attachment did not come back with the ship"));
        }
    }

    /**
     * The server's side of the unload phase.
     *
     * <p>These runs found that Valkyrien Skies 2.4.11 keeps a server ship in
     * {@code loadedShips} even with every player two thousand blocks away and
     * even with no players connected at all, so requiring a server-side unload
     * would be asserting behaviour this release does not have. What must hold —
     * and what Voidcraft would actually be hurt by losing — is that the ship is
     * still there while the players are gone.</p>
     */
    private static void checkShipSurvivedThePlayersLeaving(String run, List<Map<String, Object>> server,
            List<Finding> findings) {
        boolean sawPhase = false;
        for (Map<String, Object> record : server) {
            if (!"ship-world".equals(string(record, "event"))
                    || !"ship-unloaded".equals(string(record, "label"))) {
                continue;
            }
            sawPhase = true;
            double all = number(record, "allShipCount");
            // NaN when the field is absent, and `NaN < 1.0` is false. The probe
            // writes exactly such a record when the ship world itself is null,
            // so without this a sample taken with no ship world at all would
            // pass.
            if (Double.isNaN(all) || all < 1.0) {
                findings.add(new Finding(run, "SHIP_LOST_WHILE_PLAYERS_AWAY",
                        "the server was not tracking the ship once every player left its range"
                                + " (allShipCount " + (Double.isNaN(all) ? "absent" : (int) all) + ")"));
                return;
            }
        }
        if (!sawPhase) {
            findings.add(new Finding(run, "SHIP_LOST_WHILE_PLAYERS_AWAY",
                    "no server sample was taken while the players were out of range"));
        }
    }

    /**
     * The split phase, judged on what this release actually does.
     *
     * <p>These runs found that Valkyrien Skies 2.4.11 updates a ship's mass when
     * blocks in its shipyard change, but that its experimental connectivity
     * graph does not: the solid-component census and {@code isConnectedBySolid}
     * both keep reporting the ship exactly as it was at assembly time. Gating on
     * the census would be asserting behaviour that is not there.</p>
     *
     * <p>So the gate is the mass — a number that moves when Valkyrien Skies
     * notices seven blocks leave and moves back when they return — together with
     * the invariant Voidcraft actually depends on: cutting a ship in half does
     * not produce a second ship. The connectivity observations are recorded
     * beside it, which is what makes the disagreement visible at all.</p>
     */
    private static void checkConnectivity(String run, List<Map<String, Object>> server, List<Finding> findings) {
        Set<String> connectivityLabels = new LinkedHashSet<>();
        Set<String> censusLabels = new LinkedHashSet<>();
        Map<String, Double> massByLabel = new LinkedHashMap<>();
        for (Map<String, Object> record : server) {
            String event = string(record, "event");
            // A label alone is not an observation. The probe writes a
            // connectivity record with a null status and an error field when the
            // experimental API throws, and a census record with shipPresent
            // false when the ship is gone; counting those would let a run whose
            // connectivity calls all failed satisfy this gate.
            if ("connectivity".equals(event) && string(record, "connectedBySolid") != null) {
                connectivityLabels.add(string(record, "label"));
            }
            if ("solid-components".equals(event)
                    && Boolean.TRUE.equals(record.get("shipPresent"))
                    && !Double.isNaN(number(record, "solidComponentCount"))) {
                censusLabels.add(string(record, "label"));
            }
            if ("physics-sample".equals(event) && "burst-start".equals(string(record, "kind"))) {
                double mass = number(record, "mass");
                if (!Double.isNaN(mass)) {
                    massByLabel.put(string(record, "label"), mass);
                }
            }
        }
        List<String> required = List.of("before-split", "after-split", "after-merge");
        if (!connectivityLabels.containsAll(required) || !censusLabels.containsAll(required)
                || !massByLabel.keySet().containsAll(required)) {
            findings.add(new Finding(run, "NO_CONNECTIVITY_OBSERVED",
                    "connectivity labels " + connectivityLabels + ", census labels " + censusLabels
                            + ", mass labels " + massByLabel.keySet()));
            return;
        }

        double before = massByLabel.get("before-split");
        double afterSplit = massByLabel.get("after-split");
        double afterMerge = massByLabel.get("after-merge");
        if (afterSplit >= before) {
            findings.add(new Finding(run, "SHIPYARD_EDIT_NOT_OBSERVED",
                    "cutting the plate left the ship's mass at " + afterSplit + ", not below " + before
                            + "; Valkyrien Skies did not see the blocks leave"));
        }
        if (afterMerge != before) {
            findings.add(new Finding(run, "SHIPYARD_RESTORE_NOT_OBSERVED",
                    "restoring the cut left the ship's mass at " + afterMerge + ", not back at " + before));
        }

        // Assembling the fixture drives the connectivity graph hard. If nothing
        // was ever emitted, connectivity was switched off and every connectivity
        // observation in this run is about a system that was not running.
        if (totalConnectivityEvents(server) <= 0) {
            findings.add(new Finding(run, "NO_CONNECTIVITY_EVENTS",
                    "the run recorded no connectivity split or merge events at all"));
        }

        // ADR-0001 recorded that Valkyrien Skies' split/merge events describe the
        // connectivity graph and not ship identity. This is that claim as a gate:
        // cutting the fixture in half must not produce a second ship.
        double shipsBefore = shipCountAtPhase(server, "post-restart");
        double shipsAfter = shipCountAtPhase(server, "connectivity-split");
        if (shipsBefore < 0 || shipsAfter < 0) {
            // `checkPhases` looks at mark records and this looks at ship-world
            // samples, so a phase can be marked without ever being sampled. That
            // would leave this comparison with nothing to compare and no finding
            // anywhere.
            findings.add(new Finding(run, "SHIP_COUNT_NOT_SAMPLED",
                    "no ship-world sample at post-restart and connectivity-split, so the split could not"
                            + " be compared"));
        } else if (shipsBefore != shipsAfter) {
            findings.add(new Finding(run, "SHIP_COUNT_CHANGED_ON_SPLIT",
                    "ship count went from " + (int) shipsBefore + " to " + (int) shipsAfter
                            + "; ADR-0001 records that a connectivity split is not a ship split"));
        }
    }

    private static void checkClients(Path runDir, String run, List<Map<String, Object>> server,
            Set<Long> shipIds, boolean full, List<Finding> findings) throws IOException {
        List<String> required = full ? List.of("clientA", "clientB") : List.of("clientA");
        for (String client : required) {
            Path file = runDir.resolve("evidence-" + client + ".jsonl");
            if (!Files.isRegularFile(file)) {
                findings.add(new Finding(run, "CLIENT_EVIDENCE_MISSING", client));
                continue;
            }
            List<Map<String, Object>> records = readRecords(file, run, findings);
            checkOneClient(run, client, records, server, shipIds, full, findings);
        }
    }

    private static void checkOneClient(String run, String client, List<Map<String, Object>> records,
            List<Map<String, Object>> server, Set<Long> shipIds, boolean full, List<Finding> findings) {
        Set<Long> observed = new LinkedHashSet<>();
        // A reconnect is a disconnect followed by a later session, not a count
        // of sessions: the restart phase relaunches every client anyway, so both
        // clients reach two sessions whether or not the reconnect phase ran.
        boolean disconnectRequested = false;
        boolean reconnected = false;
        boolean controlFailure = false;
        for (Map<String, Object> record : records) {
            String event = string(record, "event");
            if ("client-disconnect-requested".equals(event)) {
                disconnectRequested = true;
            }
            if ("client-probe-initialised".equals(event) && disconnectRequested) {
                reconnected = true;
            }
            if ("client-control-read-failed".equals(event)
                    || "client-command-malformed".equals(event)
                    || "client-command-unknown".equals(event)) {
                controlFailure = true;
            }
            if ("client-ship-world".equals(event)) {
                for (Object ship : listOf(record.get("ships"))) {
                    if (ship instanceof Map<?, ?> shipRecord) {
                        observed.add(Json.asLong(shipRecord.get("shipId")));
                    }
                }
            }
        }
        if (controlFailure) {
            findings.add(new Finding(run, "CLIENT_CONTROL_FAILURE", client));
        }
        if (!shipIds.isEmpty() && !observed.containsAll(shipIds)) {
            findings.add(new Finding(run, "CLIENT_DID_NOT_OBSERVE_SHIP",
                    client + " observed " + observed + " but the server had " + shipIds));
        }
        if (full && "clientB".equals(client) && !(disconnectRequested && reconnected)) {
            findings.add(new Finding(run, "NO_RECONNECT_OBSERVED",
                    "clientB requested a disconnect: " + disconnectRequested
                            + ", and started a session afterwards: " + reconnected));
        }
        if (full && !shipIds.isEmpty()) {
            checkClientUnloadAndReload(run, client, records, shipIds, findings);
        }
        checkClientAgreement(run, client, records, server, findings);
    }

    /**
     * The unload that this release actually performs happens on the client: a
     * ship leaves a client's ship world when the player moves out of range and
     * comes back when they return. Its identity across that gap is the thing
     * Voidcraft's replication will have to survive, so it is checked here rather
     * than inferred from the server's own (never-unloading) view.
     */
    private static void checkClientUnloadAndReload(String run, String client,
            List<Map<String, Object>> records, Set<Long> shipIds, List<Finding> findings) {
        List<Boolean> sightings = new ArrayList<>();
        for (Map<String, Object> record : records) {
            if (!"client-ship-world".equals(string(record, "event"))) {
                continue;
            }
            boolean present = false;
            for (Object ship : listOf(record.get("ships"))) {
                if (ship instanceof Map<?, ?> shipRecord
                        && shipIds.contains(Json.asLong(shipRecord.get("shipId")))) {
                    present = true;
                }
            }
            sightings.add(present);
        }

        int seen = -1;
        int gone = -1;
        int back = -1;
        for (int index = 0; index < sightings.size(); index++) {
            boolean present = sightings.get(index);
            if (seen < 0) {
                if (present) {
                    seen = index;
                }
            } else if (gone < 0) {
                if (!present) {
                    gone = index;
                }
            } else if (back < 0 && present) {
                back = index;
            }
        }
        if (back < 0) {
            long present = sightings.stream().filter(Boolean::booleanValue).count();
            findings.add(new Finding(run, "NO_CLIENT_UNLOAD_OBSERVED",
                    client + " never observed the ship leave and return; " + present + " of "
                            + sightings.size() + " samples contained it"));
        }
    }

    private static void checkClientAgreement(String run, String client, List<Map<String, Object>> records,
            List<Map<String, Object>> server, List<Finding> findings) {
        Double serverY = shipYAtPhase(server, "ship-world", "post-restart");
        Double clientY = shipYAtPhase(records, "client-ship-world", "post-restart");
        if (serverY == null || clientY == null) {
            return;
        }
        if (Math.abs(serverY - clientY) > CLIENT_POSITION_TOLERANCE) {
            findings.add(new Finding(run, "CLIENT_SERVER_POSITION_MISMATCH",
                    client + " saw the ship at y=" + clientY + " while the server had y=" + serverY));
        }
    }

    // -----------------------------------------------------------------------

    private static Map<String, String> readEnvironment(Path file) throws IOException {
        Map<String, String> environment = new LinkedHashMap<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            int separator = line.indexOf('=');
            if (separator > 0) {
                environment.put(line.substring(0, separator), line.substring(separator + 1));
            }
        }
        return environment;
    }

    private static List<Map<String, Object>> readRecords(Path file, String run, List<Finding> findings)
            throws IOException {
        List<Map<String, Object>> records = new ArrayList<>();
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index).trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                records.add(Json.parseObject(line));
            } catch (Json.MalformedJsonException malformed) {
                findings.add(new Finding(run, "UNREADABLE_RECORD",
                        file.getFileName() + ":" + (index + 1) + " " + malformed.getMessage()));
            }
        }
        return records;
    }

    private static List<Integer> indicesOf(List<Map<String, Object>> records, String event) {
        List<Integer> indices = new ArrayList<>();
        for (int index = 0; index < records.size(); index++) {
            if (event.equals(string(records.get(index), "event"))) {
                indices.add(index);
            }
        }
        return indices;
    }

    private static int indexOfMark(List<Map<String, Object>> records, String label) {
        for (int index = 0; index < records.size(); index++) {
            Map<String, Object> record = records.get(index);
            if ("mark".equals(string(record, "event")) && label.equals(string(record, "label"))) {
                return index;
            }
        }
        return -1;
    }

    private static List<Map<String, Object>> shipsIn(List<Map<String, Object>> records, int fromIndex) {
        List<Map<String, Object>> ships = new ArrayList<>();
        for (int index = fromIndex; index < records.size(); index++) {
            Map<String, Object> record = records.get(index);
            if (!"ship-world".equals(string(record, "event"))) {
                continue;
            }
            for (Object ship : listOf(record.get("ships"))) {
                if (ship instanceof Map<?, ?> shipRecord) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) shipRecord;
                    ships.add(typed);
                }
            }
        }
        return ships;
    }

    private static Set<Long> shipIdsIn(List<Map<String, Object>> records, int fromIndex) {
        Set<Long> ids = new LinkedHashSet<>();
        for (Map<String, Object> ship : shipsIn(records, fromIndex)) {
            ids.add(Json.asLong(ship.get("shipId")));
        }
        return ids;
    }

    /** Highest split-plus-merge event total the probe reported at any mark. */
    private static double totalConnectivityEvents(List<Map<String, Object>> records) {
        double highest = 0.0;
        for (Map<String, Object> record : records) {
            if (!"mark".equals(string(record, "event"))) {
                continue;
            }
            double splits = number(record, "splitEventsTotal");
            double merges = number(record, "mergeEventsTotal");
            double total = (Double.isNaN(splits) ? 0.0 : splits) + (Double.isNaN(merges) ? 0.0 : merges);
            highest = Math.max(highest, total);
        }
        return highest;
    }

    private static double shipCountAtPhase(List<Map<String, Object>> records, String label) {
        double count = -1.0;
        for (Map<String, Object> record : records) {
            if ("ship-world".equals(string(record, "event")) && label.equals(string(record, "label"))) {
                count = number(record, "allShipCount");
            }
        }
        return count;
    }

    private static Double shipYAtPhase(List<Map<String, Object>> records, String event, String label) {
        Double y = null;
        for (Map<String, Object> record : records) {
            if (!event.equals(string(record, "event")) || !label.equals(string(record, "label"))) {
                continue;
            }
            for (Object ship : listOf(record.get("ships"))) {
                if (ship instanceof Map<?, ?> shipRecord) {
                    double candidate = componentY(shipRecord.get("positionInWorld"));
                    if (!Double.isNaN(candidate)) {
                        y = candidate;
                    }
                }
            }
        }
        return y;
    }

    private static double componentY(Object vector) {
        List<Object> values = listOf(vector);
        if (values.size() != 3 || !(values.get(1) instanceof Double y)) {
            return Double.NaN;
        }
        return y;
    }

    private static List<Object> listOf(Object value) {
        if (value instanceof List<?> list) {
            @SuppressWarnings("unchecked")
            List<Object> typed = (List<Object>) list;
            return typed;
        }
        return List.of();
    }

    private static String string(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof String text ? text : null;
    }

    private static double number(Map<String, Object> record, String key) {
        Object value = record.get(key);
        return value instanceof Double number ? number.doubleValue() : Double.NaN;
    }

    // -----------------------------------------------------------------------

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException usage) {
            System.err.println("lifecycle-evidence-check: " + usage.getMessage());
            System.exit(2);
        } catch (Json.MalformedJsonException unreadable) {
            // A record can be malformed in a way the per-line catch does not see
            // — a shipId that is a string, say — and aborting with a stack trace
            // would skip every run after it.
            System.err.println("lifecycle-evidence-check: unreadable evidence: " + unreadable.getMessage());
            System.exit(2);
        } catch (IOException | UncheckedIOException failure) {
            System.err.println("lifecycle-evidence-check: I/O failure: " + failure);
            System.exit(2);
        }
    }

    /** Package-private so the exit codes and report the build depends on are tested. */
    static int run(String[] args) throws IOException {
        Path root = null;
        Path reportFile = null;
        for (int index = 0; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("option " + args[index] + " requires a value");
            }
            String value = args[index + 1];
            switch (args[index]) {
                case "--root" -> root = Path.of(value);
                case "--report" -> reportFile = Path.of(value);
                default -> throw new IllegalArgumentException("unknown option " + args[index]);
            }
        }
        if (root == null) {
            throw new IllegalArgumentException("missing required option --root");
        }

        List<Finding> findings = check(root);

        List<String> report = new ArrayList<>();
        report.add("# Issue #5 lifecycle evidence check");
        report.add("root: " + root);
        report.add("findings: " + findings.size());
        report.add("");
        findings.forEach(finding -> report.add(finding.render()));
        while (!report.isEmpty() && report.get(report.size() - 1).isEmpty()) {
            report.remove(report.size() - 1);
        }
        String rendered = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.print(rendered);
        if (reportFile != null) {
            if (reportFile.getParent() != null) {
                Files.createDirectories(reportFile.getParent());
            }
            Files.writeString(reportFile, rendered, StandardCharsets.UTF_8);
        }

        if (findings.isEmpty()) {
            System.out.println("CLEAN: the committed Issue #5 evidence satisfies every check.");
            return 0;
        }
        return 1;
    }
}
