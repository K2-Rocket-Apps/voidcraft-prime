package dev.voidcraft.client.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.Provenance;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #164's decoy-indistinguishability proof: the client has no way to tell a decoy from a ship,
 * so the tactical plot draws a decoy exactly as it draws a real contact with the same disclosed
 * values.
 *
 * <p>A decoy reaches a client through {@code DecoyContactMerge} as an ordinary contact under an
 * ordinary per-observer token (ADR-0041). What makes it a decoy — a key in {@code ShipKey}'s
 * reserved band — never leaves the server. This test proves the three links of that claim on the
 * client side: the wire carries nothing that could say "decoy", the plot's decision reads nothing
 * but disclosed values, and no client source can even name the server's decoy machinery.
 */
class ContactPlotDecoyTest {

    /** Everything on the server that knows which contacts are decoys, and the key type it tells them apart by. */
    private static final List<String> DECOY_KNOWLEDGE = List.of(
            "DecoyIdentity", "DecoyContactMerge", "DecoyLauncher", "SpoofProjectionStore", "isDecoy",
            "ShipKey", "dev.voidcraft.domain.");

    private static final List<String> CLIENT_SOURCES = List.of(
            "modules/voidcraft-client/src/main/java",
            "modules/voidcraft-adapter-fabric-client/src/main/java",
            "modules/voidcraft-adapter-vs-client/src/main/java");

    @Test
    @DisplayName("a decoy and a ship with the same disclosed values decide the same plot entry")
    void aDecoyIsPlottedExactlyAsAShip() {
        // The server's decoy and its real ship, as the client receives them: two contacts, and
        // nothing but the observer-local token differs, because the decoy imitates everything else.
        ContactProjection ship = PlotFixtures.classified(3L, 6, 11, 2);
        ContactProjection decoy = PlotFixtures.retokened(ship, 8L);

        List<ContactPlot.Contact> entries = ContactPlotPresentation.plotOf(PlotFixtures.report(ship, decoy)).contacts();

        assertEquals(entries.get(0), PlotFixtures.withToken(entries.get(1), 3L),
                "the two entries must be identical in everything but the handle");
    }

    @Test
    @DisplayName("the same holds at every depth, state and provenance a decoy can imitate")
    void indistinguishableAcrossStatesAndProvenance() {
        List<ContactProjection> ships = List.of(
                PlotFixtures.basic(1L, 2, 3),
                PlotFixtures.aged(PlotFixtures.basic(1L, 0, 1), ContactState.STALE, 150),
                PlotFixtures.aged(PlotFixtures.classified(1L, 15, 0, 3), ContactState.DEGRADED, 50),
                PlotFixtures.unscanned(1L));
        for (ContactProjection ship : ships) {
            for (Provenance provenance : Provenance.values()) {
                ContactProjection real = new ContactProjection(ship.token(), ship.state(), ship.tier(),
                        ship.confidence(), ship.ageTicks(), provenance, ship.grants(), ship.fields());
                ContactProjection decoy = PlotFixtures.retokened(real, 2L);
                List<ContactPlot.Contact> entries =
                        ContactPlotPresentation.plotOf(PlotFixtures.report(real, decoy)).contacts();
                assertEquals(entries.get(0), PlotFixtures.withToken(entries.get(1), 1L), ship + " / " + provenance);
            }
        }
    }

    @Test
    @DisplayName("through the wire, two contacts with equal disclosed values still differ only by token")
    void theWireCarriesNothingThatSaysDecoy() {
        ContactProjection ship = PlotFixtures.classified(5L, 3, 4, 1);
        ContactProjection decoy = PlotFixtures.retokened(ship, 6L);
        ScienceProjectionCodec codec = new ScienceProjectionCodec();

        ScienceProjection decoded = codec.decode(codec.encode(PlotFixtures.report(ship, decoy)));
        List<ContactPlot.Contact> entries = ContactPlotPresentation.plotOf(decoded).contacts();

        assertEquals(entries.get(0), PlotFixtures.withToken(entries.get(1), 5L),
                "a decoy that differed after decoding would be a decoy the client can see");
        assertEquals(decoded.knowledge().contacts().get(0), PlotFixtures.retokened(
                decoded.knowledge().contacts().get(1), 5L), "the decoded contacts differ only in their handle");
    }

    @Test
    @DisplayName("nothing a contact or a plot entry carries could name a decoy")
    void noComponentCouldNameADecoy() {
        List<String> projection = Arrays.stream(ContactProjection.class.getRecordComponents())
                .map(component -> component.getName()).toList();
        assertEquals(List.of("token", "state", "tier", "confidence", "ageTicks", "provenance", "grants", "fields"),
                projection, "a new ContactProjection component must be reviewed against the decoy rule");
        List<String> names = new ArrayList<>();
        Arrays.stream(ContactPlot.Contact.class.getRecordComponents())
                .forEach(component -> names.add(component.getName()));
        Arrays.stream(Provenance.values()).forEach(value -> names.add(value.name()));
        for (String name : names) {
            String lower = name.toLowerCase(Locale.ROOT);
            for (String word : List.of("decoy", "spoof", "fake", "genuine", "real", "truth")) {
                assertTrue(!lower.contains(word), name + " reads like a way to tell a decoy apart");
            }
        }
    }

    @Test
    @DisplayName("no client source names the server's decoy machinery, so no code path could mark a contact fake")
    void noClientSourceNamesDecoyKnowledge() throws IOException {
        Path root = repositoryRoot();
        List<String> offences = new ArrayList<>();
        for (String relative : CLIENT_SOURCES) {
            try (Stream<Path> files = Files.walk(root.resolve(relative))) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(file);
                    for (String symbol : DECOY_KNOWLEDGE) {
                        if (source.contains(symbol)) {
                            offences.add(root.relativize(file) + " names " + symbol);
                        }
                    }
                }
            }
        }
        assertTrue(offences.isEmpty(), "client code must not be able to reach decoy knowledge: " + offences);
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
