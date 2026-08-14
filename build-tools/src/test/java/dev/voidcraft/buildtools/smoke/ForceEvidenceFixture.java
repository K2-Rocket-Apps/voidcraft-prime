package dev.voidcraft.buildtools.smoke;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds a run directory that {@link ForceEvidenceCheck} accepts, so a test can break exactly one
 * thing about it.
 *
 * <p>Same shape as {@link ConformanceEvidenceFixture}: start from a passing matrix, seed one defect,
 * assert the matching finding. A fixture that started from a failing run would let a check pass
 * because some <i>other</i> check also fired.
 */
final class ForceEvidenceFixture {

    static final List<String> BACKENDS = List.of("KRUNCH_CLASSIC", "KRUNCH_PHYSX", "KRUNCH_JOLT");

    static final List<String> REQUIRED_EXPERIMENTS = List.of(
            "cadence",
            "units",
            "translate-no-yaw",
            "off-center",
            "com-change",
            "sleep-wake",
            "invalid",
            "excessive",
            "overflow",
            "inertia",
            "timing",
            "diagnostic-force-at",
            "unload-absent",
            "split-absent");

    private final List<String> records = new ArrayList<>();
    private String backend = "KRUNCH_CLASSIC";
    private String environmentExtra = "";

    private ForceEvidenceFixture() {
    }

    static ForceEvidenceFixture passingRun() {
        return passingRun("KRUNCH_CLASSIC");
    }

    static ForceEvidenceFixture passingRun(String backend) {
        ForceEvidenceFixture fixture = new ForceEvidenceFixture();
        fixture.backend = backend;
        fixture.records.add("{\"seq\":1,\"event\":\"probe-initialised\",\"source\":\"server\"}");
        fixture.records.add("{\"seq\":2,\"event\":\"adapter-attached\",\"levels\":3.0}");
        fixture.records.add("{\"seq\":3,\"event\":\"status\",\"activeShips\":1.0,\"ticks\":400.0,"
                + "\"physicsFramesDrained\":1200.0,\"physicsFramesDropped\":0.0}");
        fixture.records.add(experiment("cadence",
                "\"physPerServerTick\":3.0,\"meanDeltaSeconds\":0.0167"));
        fixture.records.add(experiment("units",
                "\"commandedForceNewtons\":10000.0,\"massKg\":5000.0,\"ratio\":1.02"));
        fixture.records.add(experiment("translate-no-yaw",
                "\"peakLinearSpeed\":4.5,\"peakAngularSpeed\":0.01,\"angularGrowth\":0.0,"
                        + "\"signedYawDelta\":0.0"));
        fixture.records.add(experiment("off-center",
                "\"expectedTorqueY\":4000.0,\"peakAngularSpeed\":0.6,\"angularGrowth\":0.55,"
                        + "\"angularSign\":1.0"));
        fixture.records.add(experiment("com-change",
                "\"comShiftMetres\":0.45,\"torqueBefore\":80000.0,\"torqueAfter\":110000.0,"
                        + "\"peakAngularAfter\":0.8,\"angularSignAfter\":1.0"));
        fixture.records.add(experiment("sleep-wake",
                "\"wasSleeping\":false,\"woke\":false"));
        fixture.records.add(experiment("invalid",
                "\"refused\":true,\"kind\":\"NaN+Infinity\""));
        fixture.records.add(experiment("excessive",
                "\"kinematicsFinite\":true,\"forceNewtons\":1.0e12"));
        fixture.records.add(experiment("overflow",
                "\"dropped\":4.0,\"delivered\":8.0,\"ringCapacity\":8.0"));
        fixture.records.add(experiment("inertia",
                "\"trace\":48000.0,\"comDisagreesWithBodyOrigin\":true"));
        fixture.records.add(experiment("timing",
                "\"composeNanos\":900.0,\"publishNanos\":1200.0,\"drainNanos\":800.0,"
                        + "\"actuatorCount\":64.0"));
        fixture.records.add(experiment("diagnostic-force-at",
                "\"agreesWithWrench\":true,\"diagnosticPeakAngular\":0.80,"
                        + "\"wrenchPeakAngular\":1.00"));
        fixture.records.add(experiment("unload-absent",
                "\"documented\":true,\"reason\":\"server-does-not-unload\""));
        fixture.records.add(experiment("split-absent",
                "\"documented\":true,\"reason\":\"vs-2.4.11-emits-no-split\""));
        fixture.records.add("{\"seq\":900,\"event\":\"server-stopping\",\"ticks\":400.0,"
                + "\"writeFailures\":0.0}");
        return fixture;
    }

    static String experiment(String name, String extraFields) {
        return "{\"seq\":50,\"event\":\"experiment-result\",\"name\":\"" + name + "\","
                + extraFields + "}";
    }

    /** Writes one passing run per supported backend. */
    static Path passingMatrix(Path root) throws IOException {
        passingRun("KRUNCH_CLASSIC").writeTo(root, "conservative-krunch-classic");
        passingRun("KRUNCH_PHYSX").writeTo(root, "conservative-krunch-physx");
        passingRun("KRUNCH_JOLT").writeTo(root, "conservative-krunch-jolt");
        return root;
    }

    ForceEvidenceFixture replacing(String marker, String replacement) {
        for (int index = 0; index < records.size(); index++) {
            if (records.get(index).contains(marker)) {
                records.set(index, replacement);
                return this;
            }
        }
        throw new IllegalStateException("no record contains " + marker);
    }

    ForceEvidenceFixture without(String marker) {
        records.removeIf(record -> record.contains(marker));
        return this;
    }

    ForceEvidenceFixture plus(String record) {
        records.add(record);
        return this;
    }

    ForceEvidenceFixture withEnvironmentExtra(String extra) {
        this.environmentExtra = extra;
        return this;
    }

    Path writeTo(Path root, String runName) throws IOException {
        Path runDir = root.resolve(runName);
        Files.createDirectories(runDir);
        Files.writeString(runDir.resolve("run-environment.txt"),
                "issue=CrazyMan28/voidcraft-prime#11\nlabel=" + runName + "\n"
                        + "physicsBackend=" + backend + "\n"
                        + "tickFailures=0\n" + environmentExtra,
                StandardCharsets.UTF_8);
        Files.writeString(runDir.resolve("evidence-server.jsonl"),
                String.join("\n", records) + "\n", StandardCharsets.UTF_8);
        for (String client : List.of("clientA", "clientB")) {
            Files.writeString(runDir.resolve("evidence-" + client + ".jsonl"),
                    "{\"seq\":1,\"event\":\"client-ship-world\",\"phase\":\"two-clients\""
                            + ",\"shipCount\":1.0}\n",
                    StandardCharsets.UTF_8);
        }
        return root;
    }
}
