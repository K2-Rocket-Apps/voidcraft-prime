package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * ADR-0138's guarantee that a scenario started with its default cast is the scenario it was before casts existed:
 * every step's label, description, phase, watchdog and staging flag, in order, and the arena it surveys, are
 * fingerprinted as they were written before the change.
 *
 * <p>A mismatch writes the listing it got to {@code build/scenario-snapshots/<id>.txt}, so the difference can be
 * read against a listing taken from the commit before.
 */
class ScenarioDefaultCastSnapshotTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000136");

    // ambush moved on 2026-12-31: its listing gained exactly carry-to-the-fight, warden-bears-on-b and warden-beam-b
    // (ADR-0058 Amendment); without those three lines it hashes to the old fb8937d4...
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "tow, 5ee6fb6e52c9c6c1680420e0b78ba5b81ee4bfdfde6373932f94c1ebecdbc3d1",
        "capture, d5cdc3f3ae8740fc742facf8a02c5945951583ed1a90fbe58859a62c91ea8621",
        "dogfight, 049ad144d106d0178de6c9c14856e106614f4ed41799089878af5ebf66c6a21d",
        "ambush, e084b7257294a9ed3f9c5e023471bfd8c0431bc8494621d4391064e01a51e5c7",
        "damage-control, 6e8a27f7724808677a69b30987700fc3064fbaafd524104399347662773b1567",
    })
    void theDefaultCastIsTheScenarioAsItWasWritten(String id, String fingerprint) throws IOException {
        String listing = listing(id);
        String got = sha256(listing);
        if (!got.equals(fingerprint)) {
            Path out = Path.of("build", "scenario-snapshots", id + ".txt");
            Files.createDirectories(out.getParent());
            Files.writeString(out, listing, StandardCharsets.UTF_8);
        }
        assertEquals(fingerprint, got, id + "'s default cast changed; its listing is in build/scenario-snapshots");
    }

    static String listing(String id) {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        HangarService hangars = new HangarService(harness.systems, stage, harness.world.locator(),
                harness.world.proximity(), () -> true, player -> true);
        Function<String, ScenarioDefinition> byId = name -> switch (name) {
            case "tow" -> new TowScenario();
            case "capture" -> new CaptureScenario(hangars);
            case "dogfight" -> new DogfightScenario();
            case "ambush" -> new AmbushScenario();
            case "damage-control" -> new DamageControlScenario();
            default -> throw new IllegalArgumentException(name);
        };
        ScenarioDefinition definition = byId.apply(id);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry().register(definition), harness.systems,
                stage);
        harness.step(null);
        manager.start(id, new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER)));
        ScenarioRun run = manager.active().orElseThrow();
        StringBuilder out = new StringBuilder();
        out.append("arena ").append(definition.arena(run)).append('\n');
        List<ScenarioStep> steps = definition.script(run);
        for (ScenarioStep step : steps) {
            out.append(step.label()).append(" | ").append(step.description()).append(" | ").append(step.phase())
                    .append(" | ").append(step.timeoutTicks()).append(" | ").append(step.staging())
                    .append(" | ").append(step.gate()).append('\n');
        }
        manager.stop();
        return out.toString();
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
