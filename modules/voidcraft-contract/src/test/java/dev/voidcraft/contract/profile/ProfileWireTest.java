package dev.voidcraft.contract.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.model.profile.TickWork;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ProfileWireTest {
    private static final int WORKS = TickWork.values().length;
    private final TickSummary rate = new TickSummary(20, 15.8, 18, 1200, 45000, 40000, 50000, 75000, 97000, 21);

    private static TickOverview typical() {
        var systems = List.of(new TickOverview.Work(TickWork.HELM.ordinal(), 900, 2400, 40, 20),
                new TickOverview.Work(TickWork.POWER.ordinal(), 400, 700, 20, 20),
                new TickOverview.Work(TickWork.FAR_HULL_GALLERY.ordinal(), 100, 100, 1, 1));
        var ships = List.of(new TickOverview.Ship(3, "USS Endeavour", 800, 2000,
                        List.of(new TickOverview.Share(TickWork.HELM.ordinal(), 500),
                                new TickOverview.Share(TickWork.POWER.ordinal(), 200))),
                new TickOverview.Ship(7, "", 300, 300, List.of()));
        var phases = List.of(new TickOverview.Work(3, 1200, 3000, 60, 20), new TickOverview.Work(6, 200, 250, 20, 20));
        var recent = List.of(new TickOverview.Tick(9000, 5000, 1000, 1500),
                new TickOverview.Tick(10000, 6000, 1000, 1400));
        return new TickOverview(20, 19, 9500, -1, 0, 5500, 1000, 1400, 1600, 1100, 300, systems, ships, 0, 0, phases,
                recent, Optional.empty());
    }

    @Test
    void requestsRoundTripAndRefuseUnknownValuesFocusWithoutOverviewAndTrailingBytes() {
        for (var ask : List.of(ProfileRequest.of(ProfileView.OFF), ProfileRequest.of(ProfileView.SUMMARY).forRequest(9),
                ProfileRequest.focus(FocusKind.SHIP, 234).forRequest(Integer.MAX_VALUE),
                ProfileRequest.focus(FocusKind.SYSTEM, WORKS - 1).forRequest(-3))) {
            var wire = ProfileWire.encode(ask);
            assertTrue(wire.length <= ProfileWire.REQUEST_MAX);
            assertEquals(ask, ProfileWire.request(wire).orElseThrow());
            assertTrue(ProfileWire.request(Arrays.copyOf(wire, wire.length + 1)).isEmpty());
            for (int i = 0; i < wire.length; i++) {
                assertTrue(ProfileWire.request(Arrays.copyOf(wire, i)).isEmpty(), "truncated at " + i);
            }
        }
        var wire = ProfileWire.encode(ProfileRequest.of(ProfileView.SUMMARY));
        wire[0] = 1;
        assertTrue(ProfileWire.request(wire).isEmpty(), "a version-one peer reads as unsupported");
        wire = ProfileWire.encode(ProfileRequest.of(ProfileView.SUMMARY));
        wire[1] = 3;
        assertTrue(ProfileWire.request(wire).isEmpty());
        wire[1] = 1;
        wire[2] = 1;
        assertTrue(ProfileWire.request(wire).isEmpty(), "a focus needs the overview");
        assertThrows(IllegalArgumentException.class, () -> new ProfileRequest(ProfileView.SUMMARY, FocusKind.SHIP, 1,
                0));
        assertThrows(IllegalArgumentException.class, () -> ProfileRequest.focus(FocusKind.SYSTEM, WORKS));
        assertThrows(IllegalArgumentException.class, () -> ProfileRequest.focus(FocusKind.SHIP, 0));
        assertThrows(IllegalArgumentException.class, () -> new ProfileRequest(ProfileView.OVERVIEW, FocusKind.NONE,
                4, 0));
    }

    @Test
    void varintsAreCanonical() {
        var ask = ProfileRequest.focus(FocusKind.SHIP, 5).forRequest(1);
        var wire = ProfileWire.encode(ask);
        assertArrayEquals(new byte[] {2, 2, 1, 5, 1}, wire);
        assertTrue(ProfileWire.request(new byte[] {2, 2, 1, (byte) 0x85, 0, 1}).isEmpty(), "overlong");
        assertTrue(ProfileWire.request(new byte[] {2, 2, 1, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff,
            0x1f, 1}).isEmpty(), "more than 32 bits");
    }

    @Test
    void dashboardOpenMessagesRoundTrip() {
        for (var open : List.of(ProfileOpen.of(ProfileOpen.Tab.PHASES), ProfileOpen.of(ProfileOpen.Tab.SYSTEMS),
                new ProfileOpen(ProfileOpen.Tab.SHIPS, FocusKind.SHIP, 17))) {
            assertEquals(open, ProfileWire.open(ProfileWire.encode(open)).orElseThrow());
        }
        assertThrows(IllegalArgumentException.class, () -> new ProfileOpen(ProfileOpen.Tab.SHIPS, FocusKind.SHIP, 0));
        assertTrue(ProfileWire.open(new byte[] {2, 3, 0, 0}).isEmpty());
    }

    @Test
    void summaryCarriesNoShipSystemOrCountAndMalformationsAreRejected() {
        var publicFrame = new ProfileFrame(7, 7567, rate, Optional.empty(), false);
        var pub = ProfileWire.encode(publicFrame);
        assertTrue(pub.length < 80, "public frame is " + pub.length + " bytes");
        assertEquals(publicFrame, ProfileWire.frame(pub).orElseThrow());
        assertTrue(ProfileWire.frame(Arrays.copyOf(pub, pub.length + 1)).isEmpty());
        var full = new ProfileFrame(7, 7567, rate, Optional.of(typical()), false, 3, 1012, 44,
                new ProfileFrame.Interval(20, 9500, 10000, 900, 0));
        var packet = ProfileWire.encode(full);
        assertEquals(full, ProfileWire.frame(packet).orElseThrow());
        for (int i = 0; i < packet.length; i++) {
            assertTrue(ProfileWire.frame(Arrays.copyOf(packet, i)).isEmpty(), "truncated at " + i);
        }
        assertTrue(ProfileWire.frame(Arrays.copyOf(packet, packet.length + 1)).isEmpty());
        var denied = ProfileWire.encode(ProfileFrame.DENIED.forRequest(5));
        assertEquals(ProfileFrame.DENIED.forRequest(5), ProfileWire.frame(denied).orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> new ProfileFrame(1, 0, rate, Optional.of(typical()),
                true));
        packet[1] = 3;
        assertTrue(ProfileWire.frame(packet).isEmpty());
    }

    @Test
    void theOverviewsTotalsAddUpAndItsListsCannotExceedThem() {
        var t = typical();
        assertEquals(t.wallUs(), t.minecraftUs() + t.skiesUs() + t.voidcraftUs() + t.otherUs());
        assertEquals(t.voidcraftUs(), t.shipsUs() + t.sharedUs());
        assertThrows(IllegalArgumentException.class, () -> new TickOverview(1, 1, 100, -1, 0, 45, 5, 40, 11, 40, 0,
                List.of(), List.of(), 0, 0, List.of(), List.of(), Optional.empty()), "four terms must make wall");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview(1, 1, 100, -1, 0, 50, -1, 40, 11, 40, 0,
                List.of(), List.of(), 0, 0, List.of(), List.of(), Optional.empty()), "no negative Valkyrien Skies");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview(1, 1, 100, -1, 0, 45, 5, 40, 10, 40, 0,
                List.of(new TickOverview.Work(0, 41, 41, 1, 1)), List.of(), 0, 0, List.of(), List.of(),
                Optional.empty()), "systems over Voidcraft");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview(1, 1, 100, -1, 0, 45, 5, 40, 10, 40, 0,
                List.of(new TickOverview.Work(0, 1, 1, 1, 2)), List.of(), 0, 0, List.of(), List.of(),
                Optional.empty()), "active on more ticks than ran");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview(1, 1, 100, -1, 0, 45, 5, 40, 10, 40, 0,
                List.of(new TickOverview.Work(0, 1, 1, 1, 1), new TickOverview.Work(1, 2, 2, 1, 1)), List.of(), 0, 0,
                List.of(), List.of(), Optional.empty()), "costliest first");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview(1, 1, 100, -1, 0, 45, 5, 40, 10, 40, 0,
                List.of(), List.of(), 3, 10, List.of(), List.of(), Optional.empty()), "more ships after a full list");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview(1, 1, 100, -1, 0, 45, 5, 40, 10, 40, 0,
                List.of(), List.of(), 0, 0, List.of(new TickOverview.Work(11, 1, 1, 1, 1)), List.of(),
                Optional.empty()), "phase 11");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Tick(10, 6, 0, 5));
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Tick(10, 4, 2, 5), "three parts over wall");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Tick(10, 4, -1, 5));
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Ship(1, "a\u00a7b", 1, 1, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Ship(1, "x", 1, 1,
                List.of(new TickOverview.Share(0, 2))), "a share over the ship");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Focus(FocusKind.SYSTEM, 1, "name", 5, 5,
                0, List.of(), List.of()), "a system focus has no name");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Focus(FocusKind.SHIP, 1, "", 5, 5, 1,
                List.of(), List.of()), "a ship has no shared time");
        assertThrows(IllegalArgumentException.class, () -> new TickOverview.Focus(FocusKind.SYSTEM, -1, "", 5, 5, 0,
                List.of(), List.of()), "no system has a negative id");
        assertDoesNotThrow(() -> new TickOverview.Focus(FocusKind.SYSTEM, 0, "", 5, 5, 0, List.of(), List.of()));
    }

    @Test
    void namesAreCleanedToThirtyTwoUtf8BytesAtACharacterBoundary() {
        assertEquals("USS Cosco", TickOverview.cleanName("  \u00a7cUSS\u200b Cosco\n"));
        assertEquals("Cosco", TickOverview.cleanName("Cosco\u00a7"), "a formatting code goes with its sign");
        assertEquals("ab", TickOverview.cleanName("a\u00a7\u00a7b"));
        String wide = "\u00e9".repeat(20);
        String cut = TickOverview.cleanName(wide);
        assertEquals(16, cut.length());
        assertEquals(32, cut.getBytes(StandardCharsets.UTF_8).length);
        String astral = "\ud83d\ude80".repeat(9);
        assertEquals(8, TickOverview.cleanName(astral).codePointCount(0, TickOverview.cleanName(astral).length()));
        assertEquals("a", TickOverview.cleanName("a\ud800"), "a lone surrogate is dropped");
        assertEquals("", TickOverview.cleanName(null));
        for (String name : List.of("x".repeat(40), wide, astral, "\u202eevil")) {
            assertEquals(TickOverview.cleanName(name), TickOverview.cleanName(TickOverview.cleanName(name)));
        }
    }

    @Test
    void malformedUtf8InANameRejectsTheFrame() {
        var ships = List.of(new TickOverview.Ship(1, "ab", 1, 1, List.of()));
        var o = new TickOverview(1, 1, 10, 0, 0, 4, 1, 1, 4, 1, 0, List.of(), ships, 0, 0, List.of(), List.of(),
                Optional.empty());
        var packet = ProfileWire.encode(new ProfileFrame(1, 1, rate, Optional.of(o), false));
        int at = indexOf(packet, new byte[] {2, 'a', 'b'});
        packet[at + 1] = (byte) 0xc3;
        packet[at + 2] = (byte) 0x28;
        assertTrue(ProfileWire.frame(packet).isEmpty());
    }

    private static int indexOf(byte[] data, byte[] part) {
        outer:
        for (int i = 0; i <= data.length - part.length; i++) {
            for (int j = 0; j < part.length; j++) {
                if (data[i + j] != part[j]) {
                    continue outer;
                }
            }
            return i;
        }
        throw new AssertionError("not found");
    }

    /**
     * The widest frame the records allow: every list full, every name 32 bytes, and every number as wide as its
     * invariants let it be. Peaks are sent as their excess over the mean, so a mean of zero and a peak of
     * {@code Integer.MAX_VALUE} is the widest pair.
     */
    static ProfileFrame widest(FocusKind kind) {
        int big = Integer.MAX_VALUE;
        String name = "\u00e9".repeat(16);
        var systems = new ArrayList<TickOverview.Work>();
        for (int i = WORKS - 1; i >= 0; i--) {
            systems.add(new TickOverview.Work(i, 0, big, big, big));
        }
        var tops = List.of(new TickOverview.Share(WORKS - 1, 0), new TickOverview.Share(WORKS - 2, 0),
                new TickOverview.Share(WORKS - 3, 0));
        var ships = new ArrayList<TickOverview.Ship>();
        var bare = new ArrayList<TickOverview.Ship>();
        for (int i = 0; i < TickOverview.SHIPS; i++) {
            ships.add(new TickOverview.Ship(big - i, name, 0, big, tops));
            bare.add(new TickOverview.Ship(big - i, name, 0, big, List.of()));
        }
        var phases = new ArrayList<TickOverview.Work>();
        for (int i = TickOverview.PHASES - 1; i >= 0; i--) {
            phases.add(new TickOverview.Work(i, 0, big, big, big));
        }
        var recent = new ArrayList<TickOverview.Tick>();
        for (int i = 0; i < TickOverview.RECENT; i++) {
            recent.add(new TickOverview.Tick(big, big / 4, big / 4, big / 2));
        }
        var focus = kind == FocusKind.SHIP
                ? new TickOverview.Focus(kind, big, name, big, big, 0, systems, List.of())
                : new TickOverview.Focus(kind, WORKS - 1, "", big, big, 0, List.of(), bare);
        var o = new TickOverview(big, big, big, big - 1, big, big / 4, big / 4, big / 2, 2, 0, big / 2, systems, ships,
                TickOverview.MAX_MORE_SHIPS, 0, phases, recent, Optional.of(focus));
        var summary = new TickSummary(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, 1200, big, big, big, big,
                big, 1200);
        return new ProfileFrame(Long.MAX_VALUE, Long.MAX_VALUE, summary, Optional.of(o), false, Long.MAX_VALUE,
                Long.MAX_VALUE, -1, new ProfileFrame.Interval(big, 0, big, Long.MAX_VALUE, big));
    }

    @Test
    void theWidestLegalFrameFitsAndTheBoundItProvesIsTheOneBothSidesUse() {
        int widest = 0;
        for (var kind : List.of(FocusKind.SHIP, FocusKind.SYSTEM)) {
            var frame = widest(kind);
            var packet = ProfileWire.encode(frame);
            assertEquals(frame, ProfileWire.frame(packet).orElseThrow());
            widest = Math.max(widest, packet.length);
        }
        // Each list's count, then every field at five bytes (a long at nine): the bound by arithmetic.
        int header = 2 + 4 * 9 + 5 + 5 + 5 + 5 + 9 + 5 + 3 * 8 + 7 * 5;
        int work = 5 * 5, ship = 5 + 1 + 32 + 5 + 5 + 1, share = 5 + 5;
        int body = 11 * 5 + 1 + WORKS * work + 1 + TickOverview.SHIPS * (ship + TickOverview.TOP * share) + 5 + 5
                + 1 + TickOverview.PHASES * work + 1 + TickOverview.RECENT * 20;
        int focus = 1 + Math.max(5 + 33 + 15 + 1 + WORKS * work + 1, 5 + 1 + 15 + 1 + 1 + TickOverview.SHIPS * ship);
        int bound = header + body + focus;
        assertTrue(widest <= bound, widest + " > " + bound);
        assertTrue(bound <= ProfileWire.MAX, "bound " + bound + " exceeds MAX " + ProfileWire.MAX);
        assertTrue(ProfileWire.MAX - bound < 256, "MAX is not far above the bound: " + bound);
        assertTrue(ProfileWire.frame(new byte[ProfileWire.MAX + 1]).isEmpty());
        System.out.println("tps_v2 widest legal frame " + widest + " bytes, arithmetic bound " + bound);
        var typical = ProfileWire.encode(new ProfileFrame(120, 120_000, rate, Optional.of(typical()), false));
        System.out.println("tps_v2 small overview " + typical.length + " bytes, public "
                + ProfileWire.encode(new ProfileFrame(120, 120_000, rate, Optional.empty(), false)).length);
        for (int[] shape : new int[][] {{30, 8, 20, 0}, {30, 8, 20, 30}, {85, 32, 64, 40}}) {
            int size = ProfileWire.encode(realistic(shape[0], shape[1], shape[2], shape[3])).length;
            assertTrue(size < 4096, "a busy server's frame is " + size);
            System.out.printf("tps_v2 %d systems, %d named ships, %d ticks, focus of %d systems: %d bytes%n",
                    shape[0], shape[1], shape[2], shape[3], size);
        }
    }

    /** Plausible values: a 20 TPS server, systems of 0.1 to 3 ms, ships named as Voidcraft's builds name them. */
    static ProfileFrame realistic(int systemCount, int shipCount, int tickCount, int focused) {
        var systems = new ArrayList<TickOverview.Work>();
        int voidcraft = 0;
        for (int i = 0; i < systemCount; i++) {
            int mean = 3000 - i * 2900 / Math.max(1, systemCount);
            systems.add(new TickOverview.Work(i, mean, mean * 3, 40 + i * 7, 20));
            voidcraft += mean;
        }
        var ships = new ArrayList<TickOverview.Ship>();
        int shipTime = 0;
        for (int i = 0; i < shipCount; i++) {
            int mean = 2000 - i * 50;
            ships.add(new TickOverview.Ship(100 + i, i % 2 == 0 ? "USS Endeavour " + i : "Corvette " + i, mean,
                    mean * 2, List.of(new TickOverview.Share(1, mean / 2), new TickOverview.Share(2, mean / 4),
                    new TickOverview.Share(3, mean / 8))));
            shipTime += mean;
        }
        var phases = new ArrayList<TickOverview.Work>();
        for (int i = 0; i < TickOverview.PHASES; i++) {
            phases.add(new TickOverview.Work(i, voidcraft / 11 - i, voidcraft / 5, 200, 20));
        }
        var recent = new ArrayList<TickOverview.Tick>();
        for (int i = 0; i < tickCount; i++) {
            recent.add(new TickOverview.Tick(20_000 + voidcraft + 700 + i * 37, 16_000 + i * 11, 4_000, voidcraft));
        }
        var focusSystems = new ArrayList<>(systems.subList(0, Math.min(focused, systems.size())));
        focusSystems.replaceAll(w -> new TickOverview.Work(w.id(), w.meanUs() / 40, w.peakUs() / 40, 20, 20));
        Optional<TickOverview.Focus> focus = focused == 0 ? Optional.empty()
                : Optional.of(new TickOverview.Focus(FocusKind.SHIP, 100, "USS Endeavour 0", voidcraft, voidcraft, 0,
                        focusSystems, List.of()));
        int wall = 20_000 + voidcraft + 700;
        var o = new TickOverview(Math.max(tickCount, 20), Math.max(tickCount, 20), wall, 48_000, 300, 16_000,
                4_000, voidcraft, 700, shipTime, voidcraft - shipTime, systems, ships, 0, 0, phases, recent, focus);
        return new ProfileFrame(3600, 3_600_000, new TickSummary(20, 19.9, 19.97, 1200, 45_100, 40_000, 47_000,
                52_000, 80_000, 4), Optional.of(o), false, 1, 1001, 17, new ProfileFrame.Interval(20, 45_000, 52_000,
                72_000, 1));
    }
}
