package dev.voidcraft.client.hud;

import static dev.voidcraft.client.hud.OverlayFixtures.contact;
import static dev.voidcraft.client.hud.OverlayFixtures.north;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #216's decoy invariant: identical disclosed inputs produce identical marks, and no code path in
 * the overlay can tell a decoy from a ship.
 *
 * <p>A decoy reaches the client as an ordinary contact under an ordinary per-observer token
 * (ADR-0041); what makes it a decoy is a reserved {@code ShipKey} that never leaves the server. So the
 * only honest test on the client is the negative one, made four ways: equal inputs decide equal marks
 * at every tier, state and provenance, through the real codec too; the overlay's own reading of a
 * contact has no component that could carry a source; and no overlay source file names anything that
 * could.
 */
class TacticalOverlayDecoyTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();

    /**
     * A ship and "its decoy": every disclosed value equal, a different per-observer token, and the
     * decoy's own provenance. A decoy is only ever the seat's own sensors' return, where a real ship can
     * also arrive crew-shared or ally-shared (ADR-0041 D1), so the twin reports {@code OWN_SENSORS}
     * whatever the ship's provenance was: the overlay must not be able to tell them apart by it.
     */
    private static ContactProjection twin(ContactProjection contact, long token) {
        return new ContactProjection(new ContactToken(token), contact.state(), contact.tier(), contact.confidence(),
                contact.ageTicks(), Provenance.OWN_SENSORS, contact.grants(), contact.fields());
    }

    private static OverlayMark alone(ContactProjection contact, boolean locked, boolean selected) {
        OverlayFixtures.Report report = report().with(contact);
        if (locked) {
            report.lock(contact.token().value(), LockState.LOCKED, 1000);
        }
        if (selected) {
            report.select(contact.token().value());
        }
        List<OverlayMark> marks = TacticalOverlay.marksOf(north(), report.build(), DEFAULTS, OptionalDouble.of(300));
        assertEquals(1, marks.size());
        return marks.get(0);
    }

    private static List<ContactProjection> everyShape() {
        List<ContactProjection> shapes = new ArrayList<>();
        for (ContactState state : List.of(ContactState.ACQUIRING, ContactState.TRACKED, ContactState.DEGRADED,
                ContactState.STALE)) {
            for (Provenance provenance : Provenance.values()) {
                shapes.add(contact(7).state(state).provenance(provenance).tier(ScanTier.BASIC).bearing(1, 4)
                        .range(2, 4).build());
                shapes.add(contact(7).state(state).provenance(provenance).tier(ScanTier.BETTER).bearing(0, 16)
                        .range(3, 16).position(32, 16, -640).velocity(16, 0, 0).relation(IffRelation.HOSTILE).build());
                shapes.add(contact(7).state(state).provenance(provenance).age(120).bearing(0, 16).range(3, 16)
                        .position(20, 5, 2000).velocity(3, 0, -9).build());
            }
        }
        return shapes;
    }

    @Test
    @DisplayName("a decoy and a ship with the same disclosed values get the same mark, token aside, at any tier")
    void aDecoyAndAShipAreMarkedAlike() {
        for (ContactProjection ship : everyShape()) {
            ContactProjection decoy = twin(ship, 11);
            for (boolean locked : new boolean[] {false, true}) {
                for (boolean selected : new boolean[] {false, true}) {
                    OverlayMark shipMark = alone(ship, locked, selected);
                    OverlayMark decoyMark = alone(decoy, locked, selected);
                    assertTrue(shipMark.sameAppearance(decoyMark),
                            "the overlay drew a decoy differently: " + shipMark + " vs " + decoyMark);
                }
            }
        }
    }

    @Test
    @DisplayName("side by side in one report, a ship and its decoy differ by nothing but where they are")
    void sideBySideTheyDifferOnlyByToken() {
        ContactProjection ship = contact(7).tier(ScanTier.BETTER).bearing(0, 16).range(3, 16).position(0, 0, -640)
                .relation(IffRelation.SUSPECT).build();
        List<OverlayMark> marks = TacticalOverlay.marksOf(north(), report().with(ship, twin(ship, 11)).build(),
                DEFAULTS, OptionalDouble.empty());
        assertEquals(2, marks.size());
        assertTrue(marks.get(0).sameAppearance(marks.get(1)), marks.toString());
        assertFalse(marks.get(0).equals(marks.get(1)), "the tokens still differ");
    }

    @Test
    @DisplayName("through the real codec, a ship and its decoy still decide the same marks")
    void throughTheCodecTheyStillMatch() {
        ScienceProjectionCodec codec = new ScienceProjectionCodec();
        for (ContactProjection ship : everyShape()) {
            ScienceProjection shipReport = report().with(ship).build();
            ScienceProjection decoyReport = new ScienceProjection(
                    new KnowledgeProjection(1L, List.of(twin(ship, 11))), List.of(), Optional.empty(), List.of(),
                    shipReport.interference(), Optional.empty());
            OverlayMark shipMark = TacticalOverlay.marksOf(north(), codec.decode(codec.encode(shipReport)), DEFAULTS,
                    OptionalDouble.empty()).get(0);
            OverlayMark decoyMark = TacticalOverlay.marksOf(north(), codec.decode(codec.encode(decoyReport)), DEFAULTS,
                    OptionalDouble.empty()).get(0);
            assertTrue(shipMark.sameAppearance(decoyMark), shipMark + " vs " + decoyMark);
        }
    }

    @Test
    @DisplayName("the overlay's reading of a contact has no component that could name its source")
    void noComponentNamesASource() {
        for (RecordComponent component : OverlayContact.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(Locale.ROOT);
            for (String tell : List.of("decoy", "spoof", "real", "fake", "phantom", "source", "provenance", "ship")) {
                assertFalse(name.contains(tell), "OverlayContact." + component.getName() + " reads like a decoy tell");
            }
            assertFalse(component.getType().getName().contains("Provenance"),
                    "provenance is dropped: a shared contact is never a decoy, so drawing it would rule decoys out");
        }
    }

    @Test
    @DisplayName("no overlay source names a decoy, a spoof, a ship key or anything in the server's domain")
    void noOverlaySourceNamesADecoy() throws IOException {
        List<Path> roots = List.of(
                repositoryRoot().resolve("modules/voidcraft-client/src/main/java/dev/voidcraft/client/hud"),
                repositoryRoot().resolve(
                        "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client")
                        .resolve("hud"));
        int files = 0;
        for (Path root : roots) {
            try (Stream<Path> sources = Files.walk(root)) {
                for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                    files++;
                    String text = Files.readString(source);
                    for (String forbidden : List.of("DecoyIdentity", "DecoyContactMerge", "DecoyLauncher",
                            "SpoofProjectionStore", "isDecoy", "ShipKey", "dev.voidcraft.domain.")) {
                        assertFalse(text.contains(forbidden), source.getFileName() + " names " + forbidden);
                    }
                }
            }
        }
        assertTrue(files >= 10, "the scan found the overlay's sources");
    }

    static Path repositoryRoot() {
        Path here = Path.of("").toAbsolutePath();
        while (here != null && !Files.exists(here.resolve("settings.gradle"))) {
            here = here.getParent();
        }
        if (here == null) {
            throw new IllegalStateException("no repository root above " + Path.of("").toAbsolutePath());
        }
        return here;
    }
}
