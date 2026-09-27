package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayCallouts.Callout;
import dev.voidcraft.client.schematic.SystemsDisplayCallouts.Kind;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The alerts pinned to the hull: which a mode shows, how they rank, and how they gather. */
class SystemsDisplayCalloutsTest {

    @Test
    @DisplayName("a healthy ship has nothing pinned to it in any mode")
    void healthyShipIsQuiet() {
        for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
            assertTrue(SystemsDisplayCallouts.of(SystemsFixtures.healthy(), mode, 10).isEmpty(), mode.name());
        }
    }

    @Test
    @DisplayName("the overview leads with the breach, then the scram, the face down, the lost mount, the room")
    void overviewRanksWorstFirst() {
        List<Callout> callouts = SystemsDisplayCallouts.of(SystemsFixtures.hurt(), SystemsDisplayMode.OVERVIEW, 10);
        List<Kind> kinds = callouts.stream().map(Callout::kind).toList();
        assertEquals(List.of(Kind.BREACH, Kind.REACTOR_SCRAM, Kind.FACE_DOWN, Kind.COMPONENT, Kind.ROOM), kinds);
        Callout breach = callouts.get(0);
        assertEquals(3.5, breach.x(), 1.0e-9, "anchored at the breach cell's centre");
        assertEquals(2.5, breach.y(), 1.0e-9);
        assertEquals(0.5, breach.z(), 1.0e-9);
        Callout face = callouts.get(2);
        assertEquals(ShieldRegion.AFT, face.face().orElseThrow(), "a face is anchored by its region");
        assertTrue(Double.isNaN(face.x()));
        assertEquals(ConsoleText.of("voidcraft.systems.callout.component",
                ConsoleText.of("voidcraft.systems.type.weapon.beam_mount"),
                ConsoleText.of("voidcraft.systems.condition.destroyed")), callouts.get(3).text());
        assertEquals(ConsoleState.CRITICAL, callouts.get(3).state());
    }

    @Test
    @DisplayName("each mode pins its own alerts and no one else's")
    void modesPinTheirOwn() {
        ShipSystemsProjection hurt = SystemsFixtures.hurt();
        assertEquals(List.of(Kind.FACE_DOWN), kinds(hurt, SystemsDisplayMode.SHIELDS));
        assertEquals(List.of(Kind.REACTOR_SCRAM), kinds(hurt, SystemsDisplayMode.POWER));
        assertEquals(List.of(Kind.COMPONENT), kinds(hurt, SystemsDisplayMode.WEAPONS));
        assertEquals(List.of(Kind.BREACH, Kind.ROOM), kinds(hurt, SystemsDisplayMode.ATMOSPHERE));
        assertEquals(List.of(Kind.BREACH, Kind.REACTOR_SCRAM, Kind.COMPONENT, Kind.ROOM, Kind.HULL_FAILING),
                kinds(hurt, SystemsDisplayMode.DAMAGE), "the damage mode also calls out the block about to fail");
        assertTrue(kinds(hurt, SystemsDisplayMode.SENSORS).isEmpty(), "the sensor array is fine");
    }

    @Test
    @DisplayName("seven breaches in one place are one callout counting seven; one far off is its own")
    void nearbyAlertsGather() {
        SystemsFixtures.Builder builder = SystemsFixtures.builder();
        for (int z = 0; z < 7; z++) {
            builder.breaches.add(new BlockCell(5, 1, z % 4));
        }
        builder.breaches.add(new BlockCell(-20, 1, 0));
        List<Callout> callouts = SystemsDisplayCallouts.of(builder.build(), SystemsDisplayMode.ATMOSPHERE, 10);
        assertEquals(2, callouts.size());
        assertEquals(7, callouts.get(0).count());
        assertEquals(ConsoleText.of("voidcraft.systems.callout.breaches", 7), callouts.get(0).text());
        assertEquals(ConsoleText.of("voidcraft.systems.callout.breach"), callouts.get(1).text());
    }

    @Test
    @DisplayName("the shields mode calls out a low face and a lowered one, the overview only a critically low one")
    void faceStates() {
        SystemsFixtures.Builder builder = SystemsFixtures.builder();
        builder.faces.set(2, new SystemsShieldFace(ShieldRegion.PORT, 150, 1_000, true, false, 1));
        builder.faces.set(3, new SystemsShieldFace(ShieldRegion.STARBOARD, 0, 1_000, false, false, 1));
        ShipSystemsProjection hull = builder.build();
        List<Callout> shields = SystemsDisplayCallouts.of(hull, SystemsDisplayMode.SHIELDS, 10);
        assertEquals(List.of(Kind.FACE_LOW, Kind.FACE_OFF), shields.stream().map(Callout::kind).toList());
        assertEquals(ConsoleState.CRITICAL, shields.get(0).state(), "15% is critical");
        // ADR-0064: a face at 15% is a critical fact about the ship, so the Overview pins it; a face
        // the crew lowered is their decision and stays off it.
        assertEquals(List.of(Kind.FACE_LOW), SystemsDisplayCallouts.of(hull, SystemsDisplayMode.OVERVIEW, 10).stream()
                .map(Callout::kind).toList());
    }

    @Test
    @DisplayName("the limit is kept, dropping the least important")
    void limitKept() {
        List<Callout> callouts = SystemsDisplayCallouts.of(SystemsFixtures.hurt(), SystemsDisplayMode.OVERVIEW, 2);
        assertEquals(List.of(Kind.BREACH, Kind.REACTOR_SCRAM), callouts.stream().map(Callout::kind).toList());
    }

    @Test
    @DisplayName("every callout word has a string")
    void everyWordHasAString() throws IOException {
        JsonObject lang = SystemsFixtures.lang();
        Set<String> missing = new TreeSet<>();
        SystemsFixtures.Builder crowded = SystemsFixtures.builder();
        crowded.faces.set(2, new SystemsShieldFace(ShieldRegion.PORT, 150, 1_000, true, false, 1));
        crowded.faces.set(3, new SystemsShieldFace(ShieldRegion.STARBOARD, 0, 1_000, false, false, 1));
        crowded.breaches.add(new BlockCell(1, 1, 1));
        crowded.breaches.add(new BlockCell(1, 1, 2));
        for (ShipSystemsProjection hull : List.of(SystemsFixtures.hurt(), crowded.build())) {
            for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
                for (Callout callout : SystemsDisplayCallouts.of(hull, mode, 20)) {
                    SystemsFixtures.collectMissing(callout.text(), lang, missing);
                }
            }
        }
        assertTrue(missing.isEmpty(), "callout keys with no string: " + missing);
    }

    private static List<Kind> kinds(ShipSystemsProjection hull, SystemsDisplayMode mode) {
        return SystemsDisplayCallouts.of(hull, mode, 10).stream().map(Callout::kind).toList();
    }
}
