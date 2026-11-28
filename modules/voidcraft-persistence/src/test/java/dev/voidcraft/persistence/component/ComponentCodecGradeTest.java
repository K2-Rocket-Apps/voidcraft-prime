package dev.voidcraft.persistence.component;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271's class byte: a version-2 save still loads, every class survives a version-3 round
 * trip, and a class code nobody wrote is refused as corruption rather than guessed at.
 */
class ComponentCodecGradeTest {

    private static final ShipKey SHIP = new ShipKey(7L);

    /**
     * A version-2 ship file, captured byte for byte from this repository's codec at commit 6d2739f,
     * before Issue #271 existed: a physically discovered, degraded probe carrying an extension, and
     * an explicitly registered, destroyed marker carrying none. It is the save a server that ran
     * the previous build left on disk, so it must keep decoding as long as version 2 is readable.
     */
    private static final String GOLDEN_V2_HEX = "00000000bc869d0500000002"
            + "0000000000000007" + "00000002"
            + "000000000000000b" + "0000000000000005"
            + "0009766f69646372616674" + "000a746573742f70726f6265"
            + "00000003" + "fffffffe" + "00000009"
            + "0000000000000000" + "0000000000000000" + "bff0000000000000"
            + "00000040" + "00000064" + "01" + "0000000000002329" + "03" + "01"
            + "00000001" + "00000004" + "000004d2"
            + "000000000000000c" + "0000000000000002"
            + "0009766f69646372616674" + "000b746573742f6d61726b6572"
            + "fffffffc" + "00000000" + "00000001"
            + "3ff0000000000000" + "0000000000000000" + "0000000000000000"
            + "00000000" + "0000001e" + "03" + "000000000000002a" + "05" + "00"
            + "00000000" + "00000000";

    /**
     * The same two records as a version-1 file: {@link #GOLDEN_V2_HEX} with each record's origin
     * byte removed (version 1 has none; the origin is recovered from the cause) and the checksum
     * recomputed. Derived rather than captured, so the test below also proves this build's
     * version-1 writer produces it byte for byte.
     */
    private static final String GOLDEN_V1_HEX = "00000000c7bbeffc00000001"
            + "0000000000000007" + "00000002"
            + "000000000000000b" + "0000000000000005"
            + "0009766f69646372616674" + "000a746573742f70726f6265"
            + "00000003" + "fffffffe" + "00000009"
            + "0000000000000000" + "0000000000000000" + "bff0000000000000"
            + "00000040" + "00000064" + "01" + "0000000000002329" + "03"
            + "00000001" + "00000004" + "000004d2"
            + "000000000000000c" + "0000000000000002"
            + "0009766f69646372616674" + "000b746573742f6d61726b6572"
            + "fffffffc" + "00000000" + "00000001"
            + "3ff0000000000000" + "0000000000000000" + "0000000000000000"
            + "00000000" + "0000001e" + "03" + "000000000000002a" + "05"
            + "00000000" + "00000000";

    private static ComponentTypeCatalog gradedCatalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        catalog.register(ProbeTypes.probeDescriptor().withSupportedGrades(ComponentGrade.all()));
        catalog.register(ProbeTypes.markerDescriptor().withSupportedGrades(ComponentGrade.all()));
        return catalog;
    }

    private static List<ComponentRecord> goldenRecords() {
        ComponentRecord physical = new ComponentRecord(new ComponentKey(11L), SHIP, ProbeTypes.PROBE,
                ComponentOrigin.PHYSICAL,
                new ComponentPlacement(new BlockCell(3, -2, 9), new ModelVector(0, 0, -1)),
                new ComponentHealth(64, 100), ComponentOperatingState.DEGRADED, new ComponentRevision(5L),
                Optional.of(new ProbeExtension(1234)), new TickStamp(9001L), ComponentCause.DISCOVERY);
        ComponentRecord explicit = new ComponentRecord(new ComponentKey(12L), SHIP, ProbeTypes.MARKER,
                ComponentOrigin.EXPLICIT,
                new ComponentPlacement(new BlockCell(-4, 0, 1), new ModelVector(1, 0, 0)),
                new ComponentHealth(0, 30), ComponentOperatingState.DESTROYED, new ComponentRevision(2L),
                Optional.empty(), new TickStamp(42L), ComponentCause.DAMAGE);
        return List.of(physical, explicit);
    }

    @Test
    @DisplayName("the committed version-2 file decodes to the same records, every one STANDARD")
    void goldenVersionTwoDecodesAsStandard() {
        byte[] golden = HexFormat.of().parseHex(GOLDEN_V2_HEX);
        ComponentCodec codec = new ComponentCodec(ProbeTypes.catalog());

        ComponentShipSnapshot decoded = codec.decodeShip(golden);

        assertEquals(new ComponentShipSnapshot(SHIP, goldenRecords()), decoded);
        for (ComponentRecord record : decoded.records()) {
            assertEquals(ComponentGrade.STANDARD, record.grade(), record.toString());
        }
        // And the version-2 writer this build keeps for exactly this test still produces the file
        // byte for byte, so the fixture is a real version-2 body and not a hand-typed guess.
        byte[] rewritten = ComponentCodec.frame(2, codec.encodeShipBodyV2ForTest(decoded));
        assertArrayEquals(golden, rewritten);
    }

    @Test
    @DisplayName("a version-1 file decodes to the same records, every one STANDARD")
    void goldenVersionOneDecodesAsStandard() {
        byte[] golden = HexFormat.of().parseHex(GOLDEN_V1_HEX);
        ComponentCodec codec = new ComponentCodec(ProbeTypes.catalog());

        ComponentShipSnapshot decoded = codec.decodeShip(golden);

        assertEquals(new ComponentShipSnapshot(SHIP, goldenRecords()), decoded);
        for (ComponentRecord record : decoded.records()) {
            assertEquals(ComponentGrade.STANDARD, record.grade(), record.toString());
        }
        assertArrayEquals(golden, ComponentCodec.frame(1, codec.encodeShipBodyV1ForTest(decoded)));
    }

    @Test
    @DisplayName("a version-2 file restored and re-saved comes back at version 3 with the same records")
    void goldenVersionTwoUpgradesOnSave() {
        ComponentCodec codec = new ComponentCodec(ProbeTypes.catalog());
        ComponentShipSnapshot decoded = codec.decodeShip(HexFormat.of().parseHex(GOLDEN_V2_HEX));
        byte[] upgraded = codec.encodeShip(decoded);
        assertEquals(3, ComponentCodec.CURRENT_VERSION);
        assertEquals(HexFormat.of().parseHex(GOLDEN_V2_HEX).length + decoded.records().size(), upgraded.length,
                "version 3 costs exactly one class byte per record");
        assertEquals(decoded, codec.decodeShip(upgraded));
    }

    @Test
    @DisplayName("every class round-trips through version 3 on physical and explicit records alike")
    void everyClassRoundTrips() {
        ComponentTypeCatalog catalog = gradedCatalog();
        ComponentRegistry registry = new ComponentRegistry(catalog);
        List<ComponentRecord> records = new ArrayList<>();
        int x = 0;
        for (ComponentGrade grade : ComponentGrade.values()) {
            records.add(registry.registerGraded(
                    SHIP, ProbeTypes.PROBE, grade,
                    new ComponentPlacement(new BlockCell(x++, 0, 0), new ModelVector(1, 0, 0)),
                    grade.freshHealth(), ComponentOperatingState.OPERATIONAL,
                    Optional.of(new ProbeExtension(grade.wireCode())), ComponentCause.FIXTURE,
                    new TickStamp(1L)).orElseThrow());
            records.add(registry.registerGraded(
                    SHIP, ProbeTypes.MARKER, grade,
                    new ComponentPlacement(new BlockCell(x++, 0, 0), new ModelVector(0, 1, 0)),
                    new ComponentHealth(1, grade.maxHealth()), ComponentOperatingState.DEGRADED,
                    Optional.empty(), ComponentCause.EXPLICIT_MUTATION, new TickStamp(2L)).orElseThrow());
        }
        ComponentCodec codec = new ComponentCodec(catalog);
        ComponentShipSnapshot original = new ComponentShipSnapshot(SHIP, records);

        ComponentShipSnapshot decoded = codec.decodeShip(codec.encodeShip(original));

        assertEquals(original, decoded);
        assertEquals(List.of(ComponentGrade.LIGHT, ComponentGrade.LIGHT, ComponentGrade.STANDARD,
                        ComponentGrade.STANDARD, ComponentGrade.CAPITAL, ComponentGrade.CAPITAL,
                        ComponentGrade.SUPERCAPITAL, ComponentGrade.SUPERCAPITAL,
                        ComponentGrade.STRATEGIC, ComponentGrade.STRATEGIC),
                decoded.records().stream().map(ComponentRecord::grade).toList());
        ComponentRegistry restored = new ComponentRegistry(catalog);
        assertTrue(restored.restoreShip(SHIP, decoded.records()).isAvailable());
        assertEquals(records, restored.recordsOf(SHIP));
    }

    @Test
    @DisplayName("the class byte is written as the stable wire code, not the enum ordinal")
    void classByteIsTheWireCode() {
        ComponentCodec codec = new ComponentCodec(gradedCatalog());
        ComponentRecord standard = goldenRecords().get(0);
        byte[] standardBody = codec.encodeShipBodyForTest(new ComponentShipSnapshot(SHIP, List.of(standard)));
        int index = classByteIndex(standardBody, withGradeBody(codec, standard, ComponentGrade.CAPITAL));
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(grade.wireCode(), withGradeBody(codec, standard, grade)[index], grade.toString());
        }
        assertEquals(0, ComponentGrade.STANDARD.wireCode());
        assertEquals(1, ComponentGrade.LIGHT.wireCode());
        assertEquals(2, ComponentGrade.CAPITAL.wireCode());
    }

    @Test
    @DisplayName("a class code no build has written is corrupt data, not a guessed class")
    void unknownClassCodeIsCorrupt() {
        ComponentCodec codec = new ComponentCodec(gradedCatalog());
        ComponentRecord standard = goldenRecords().get(0);
        byte[] body = codec.encodeShipBodyForTest(new ComponentShipSnapshot(SHIP, List.of(standard)));
        int index = classByteIndex(body, withGradeBody(codec, standard, ComponentGrade.CAPITAL));
        // ADR-0174 made codes 3 (supercapital) and 4 (strategic) known; 5 is the first no build has written.
        for (int code : new int[] {5, 7, 0x7F, 0xFF}) {
            byte[] tampered = Arrays.copyOf(body, body.length);
            tampered[index] = (byte) code;
            byte[] framed = ComponentCodec.frame(ComponentCodec.CURRENT_VERSION, tampered);
            CorruptComponentDataException refused =
                    assertThrows(CorruptComponentDataException.class, () -> codec.decodeShip(framed));
            assertTrue(refused.getMessage().contains("class code " + code), refused.getMessage());
        }
    }

    @Test
    @DisplayName("ADR-0174: supercapital and strategic ride as wire codes 3 and 4, never as their ordinals")
    void newClassesRideTheirWireCodes() {
        ComponentCodec codec = new ComponentCodec(gradedCatalog());
        ComponentRecord standard = goldenRecords().get(0);
        for (ComponentGrade grade : List.of(ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC)) {
            byte[] body = withGradeBody(codec, standard, grade);
            int index = classByteIndex(codec.encodeShipBodyForTest(
                    new ComponentShipSnapshot(SHIP, List.of(standard))), body);
            assertEquals(grade.wireCode(), body[index] & 0xFF, grade + "'s class byte");
        }
        assertEquals(3, ComponentGrade.SUPERCAPITAL.wireCode());
        assertEquals(4, ComponentGrade.STRATEGIC.wireCode());
    }

    @Test
    @DisplayName("a decoded class the catalog does not support is refused at restore, by name")
    void unsupportedDecodedClassIsRefusedAtRestore() {
        ComponentCodec gradedCodec = new ComponentCodec(gradedCatalog());
        ComponentRecord capital = withGrade(goldenRecords().get(0), ComponentGrade.CAPITAL);
        ComponentShipSnapshot decoded =
                gradedCodec.decodeShip(gradedCodec.encodeShip(new ComponentShipSnapshot(SHIP, List.of(capital))));
        ComponentRegistry standardOnly = new ComponentRegistry(ProbeTypes.catalog());
        assertEquals(ComponentFaultCode.UNSUPPORTED_GRADE,
                standardOnly.restoreShip(SHIP, decoded.records()).fault().orElseThrow().code());
        assertEquals(0, standardOnly.countOf(SHIP), "a refused restore inserts nothing");
    }

    @Test
    @DisplayName("an older body cannot silently drop a class")
    void olderWriterRefusesANonStandardClass() {
        ComponentCodec codec = new ComponentCodec(gradedCatalog());
        ComponentShipSnapshot light = new ComponentShipSnapshot(
                SHIP, List.of(withGrade(goldenRecords().get(0), ComponentGrade.LIGHT)));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeShipBodyV2ForTest(light));
        assertThrows(IllegalArgumentException.class, () -> codec.encodeShipBodyV1ForTest(light));
    }

    private static byte[] withGradeBody(ComponentCodec codec, ComponentRecord record, ComponentGrade grade) {
        return codec.encodeShipBodyForTest(new ComponentShipSnapshot(SHIP, List.of(withGrade(record, grade))));
    }

    /** The one index at which a STANDARD and a CAPITAL encoding of the same record differ. */
    private static int classByteIndex(byte[] standardBody, byte[] capitalBody) {
        assertEquals(standardBody.length, capitalBody.length);
        int found = -1;
        for (int i = 0; i < standardBody.length; i++) {
            if (standardBody[i] != capitalBody[i]) {
                assertEquals(-1, found, "a class is exactly one byte of a record");
                found = i;
            }
        }
        assertTrue(found >= 0, "the class must be on the wire");
        return found;
    }

    private static ComponentRecord withGrade(ComponentRecord record, ComponentGrade grade) {
        return new ComponentRecord(record.key(), record.ship(), record.typeId(), record.origin(),
                record.placement(), record.health(), record.operatingState(), record.revision(),
                record.extension(), record.changedAt(), record.lastCause(), grade);
    }
}
