package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockFacing;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * "Named omission, never silent" (Issue #337), held where a build can fail on it. A smaller hull cannot keep every
 * site a larger one does, and a site that is simply not placed is the worst way to lose one: nothing reports it.
 * The plan records what it asked for and could not place ({@code refusals}), the rooms it could not furnish
 * ({@code bareRooms}) and what it left out ({@code omissions}), and this test holds each to its golden for both
 * hulls, and holds the sites a ship cannot do without: a camera on every face, a sensor looking ahead and astern,
 * emitters in every shield generator room, and shoulder retro engines on both sides.
 */
class CapitalNamedLossesTest {

    /** A refusal's label: the text before its cell or its reason. */
    private static String label(String refusal) {
        int at = refusal.indexOf(" at ");
        int colon = refusal.indexOf(": ");
        int cut = at >= 0 && (colon < 0 || at < colon) ? at : colon;
        return cut < 0 ? refusal : refusal.substring(0, cut);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void whatTheExteriorAskedForAndCouldNotPlaceIsExactlyWhatIsDocumented(HullProfile profile) {
        CoscoLayout layout = new CoscoHull(profile).layout();
        Set<String> got = new TreeSet<>();
        layout.refusals().forEach(refusal -> got.add(label(refusal)));
        assertEquals(new TreeSet<>(HullExpectations.of(profile).refusedSites()), got,
                profile + " refusals: " + layout.refusals());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theRoomsLeftBareAreExactlyTheOnesDocumented(HullProfile profile) {
        CoscoLayout layout = new CoscoHull(profile).layout();
        assertEquals(new TreeMap<>(HullExpectations.of(profile).bareRooms()), new TreeMap<>(layout.bareRooms()),
                profile + " bare rooms");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void shesGotACameraOnEveryFaceAndASensorAheadAndAstern(HullProfile profile) {
        CoscoLayout layout = new CoscoHull(profile).layout();
        Set<BlockFacing> cameras = EnumSet.noneOf(BlockFacing.class);
        Set<BlockFacing> sensors = EnumSet.noneOf(BlockFacing.class);
        for (CoscoLayout.Reservation r : layout.reservations()) {
            if (r.kind() == CoscoLayout.ReservationKind.HULL_CAMERA) {
                r.facing().ifPresent(cameras::add);
            } else if (r.kind() == CoscoLayout.ReservationKind.SENSOR) {
                r.facing().ifPresent(sensors::add);
            }
        }
        assertTrue(cameras.containsAll(EnumSet.allOf(BlockFacing.class)), profile
                + " has a hull camera looking out of every face, for the viewscreen's one-click views: " + cameras);
        assertTrue(sensors.contains(BlockFacing.NORTH) && sensors.contains(BlockFacing.SOUTH), profile
                + " has a sensor array looking ahead and astern: " + sensors);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyShieldGeneratorRoomHoldsItsPairOfEmitters(HullProfile profile) {
        CoscoLayout layout = new CoscoHull(profile).layout();
        Map<String, Integer> byRoom = new TreeMap<>();
        for (CoscoLayout.Reservation r : layout.reservations()) {
            if (r.kind() == CoscoLayout.ReservationKind.SHIELD_GENERATOR) {
                byRoom.merge(r.label(), 1, Integer::sum);
            }
        }
        for (CoscoLayout.Room room : layout.rooms()) {
            if (room.kind() == CoscoRooms.Kind.SHIELD_GENERATOR) {
                assertEquals(2, byRoom.getOrDefault(room.name(), 0), room.name() + " holds a pair of emitters, or"
                        + " is named as one that does not: " + layout.omissions());
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theRetroEnginesThatKeepHerThrustWithAZoneLostStandOnBothShoulders(HullProfile profile) {
        CoscoLayout layout = new CoscoHull(profile).layout();
        long port = layout.reservations().stream().filter(r -> r.kind() == CoscoLayout.ReservationKind.RETRO_ENGINE
                && r.label().startsWith("Port shoulder")).count();
        long starboard = layout.reservations().stream().filter(r -> r.kind() == CoscoLayout.ReservationKind.RETRO_ENGINE
                && r.label().startsWith("Starboard shoulder")).count();
        assertEquals(11, port, profile + " port shoulder retro engines");
        assertEquals(11, starboard, profile + " starboard shoulder retro engines");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void aZoneWithoutItsBusBGravityGeneratorIsNamed(HullProfile profile) {
        CoscoLayout layout = new CoscoHull(profile).layout();
        Map<Integer, Integer> perZone = new TreeMap<>();
        for (CoscoLayout.Reservation r : layout.reservations()) {
            if (r.kind() == CoscoLayout.ReservationKind.GRAVITY_GENERATOR) {
                perZone.merge(r.zone(), 1, Integer::sum);
            }
        }
        Set<Integer> single = new TreeSet<>();
        perZone.forEach((zone, n) -> {
            if (n < 2) {
                single.add(zone);
            }
        });
        Set<Integer> named = new TreeSet<>();
        for (String note : layout.omissions()) {
            if (note.startsWith("zone ") && note.contains("has no bus B gravity generator")) {
                named.add(Integer.parseInt(note.substring(5, note.indexOf(' ', 5))));
            }
        }
        assertEquals(named, single, profile + ": every zone with one gravity generator is named, and no more");
    }
}
