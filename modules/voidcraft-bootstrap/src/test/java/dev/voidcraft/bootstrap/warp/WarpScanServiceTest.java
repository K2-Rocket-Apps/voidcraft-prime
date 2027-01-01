package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.warp.WarpScanCodec;
import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpScan;
import dev.voidcraft.domain.warp.WarpWakes;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * ADR-0186 at the wire: each player is sent, as bytes, only what their own ship's warp scanner class may read, and
 * nothing of a ship her stealth hides from them (ADR-0148 D5).
 */
class WarpScanServiceTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-vael");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "system/sol");
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "system/vael");
    private static final WarpLeg LEG = new WarpLeg(LANE, SOL, VAEL, 77L, 4.0e16, 0, "Sol", "Vael");

    private static final ShipKey OURS = new ShipKey(1);
    private static final ShipKey HERS = new ShipKey(2);
    private static final ShipKey THIRD = new ShipKey(3);
    private static final UUID PILOT = new UUID(0, 1);
    private static final UUID ENGINEER = new UUID(0, 2);

    private final WarpScanCodec codec = new WarpScanCodec();

    private static WarpScanService.Observer observer(ComponentGrade grade) {
        return new WarpScanService.Observer(OURS, new WorldPoint(0, 100, 0), WarpScanProjection.Status.READING,
                Optional.of(grade), List.of(PILOT, ENGINEER));
    }

    private static WarpScanService.Target charging(ShipKey ship, double x, Warp.Kind kind) {
        return new WarpScanService.Target(ship, new WorldPoint(x, 100, 0),
                new WarpScan.Field(Warp.State.CHARGING, 400, kind, ComponentGrade.CAPITAL, 8, LEG, 6_000L));
    }

    private Map<UUID, byte[]> wire(WarpScanService service, List<WarpScanService.Observer> observers,
            List<WarpScanService.Target> targets, java.util.function.BiPredicate<ShipKey, UUID> hidden, long tick) {
        Map<UUID, WarpScanProjection> pictures = service.pictures(observers, targets, hidden, tick);
        java.util.Map<UUID, byte[]> bytes = new java.util.HashMap<>();
        pictures.forEach((player, picture) -> bytes.put(player, codec.encode(picture)));
        return bytes;
    }

    @Test
    void aLightCrewIsToldAFieldFormsAndNothingMore() {
        WarpScanService service = new WarpScanService();
        byte[] bytes = wire(service, List.of(observer(ComponentGrade.LIGHT)),
                List.of(charging(HERS, 3_000, Warp.Kind.TRANSWARP)), (s, p) -> false, 20).get(PILOT);
        assertFalse(new String(bytes, StandardCharsets.ISO_8859_1).contains("Vael"), "no lane on the wire");
        WarpScanProjection.Row row = codec.decode(bytes).rows().get(0);
        assertEquals(Optional.empty(), row.band());
        assertEquals(WarpFieldReading.UNKNOWN, row.chargePermille());
        assertEquals(Optional.empty(), row.kind());
        assertEquals(90, row.bearingDegrees(), "she lies due east");
        assertEquals(3_000, row.rangeMetres());
    }

    @Test
    void aCapitalCrewIsToldHerLaneAndCoils() {
        WarpScanService service = new WarpScanService();
        WarpScanProjection picture = codec.decode(wire(service, List.of(observer(ComponentGrade.CAPITAL)),
                List.of(charging(HERS, 12_340, Warp.Kind.TRANSWARP)), (s, p) -> false, 20).get(ENGINEER));
        WarpScanProjection.Row row = picture.rows().get(0);
        assertEquals("Vael", row.toName());
        assertEquals(8, row.coils());
        assertEquals(Optional.of(Warp.Kind.TRANSWARP), row.kind());
        assertEquals(12_300, row.rangeMetres(), "to the nearest 100 m");
        assertEquals(WarpFieldReading.UNKNOWN, row.etaTicks());
    }

    /**
     * A cloaked ship is not read by those she is hidden from: the bytes they are sent are exactly those of a picture
     * with nothing in it, and her handle does not resolve for INTERCEPT.
     */
    @Test
    void aCloakedShipIsNotReadByThoseSheIsHiddenFrom() {
        WarpScanService service = new WarpScanService();
        Map<UUID, byte[]> sent = wire(service, List.of(observer(ComponentGrade.STRATEGIC)),
                List.of(charging(HERS, 2_000, Warp.Kind.NORMAL)), (ship, player) -> ship.equals(HERS), 20);
        byte[] empty = codec.encode(new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.STRATEGIC), List.of()));
        assertArrayEquals(empty, sent.get(PILOT));
        assertArrayEquals(empty, sent.get(ENGINEER));
        assertTrue(service.handles(OURS).isEmpty(), "no handle is made for a ship nobody aboard may read");
    }

    /** Hidden from one player and not the other: each is sent their own picture. */
    @Test
    void stealthIsDecidedForEachPlayer() {
        WarpScanService service = new WarpScanService();
        Map<UUID, byte[]> sent = wire(service, List.of(observer(ComponentGrade.STANDARD)),
                List.of(charging(HERS, 2_000, Warp.Kind.NORMAL)),
                (ship, player) -> ship.equals(HERS) && player.equals(ENGINEER), 20);
        assertEquals(1, codec.decode(sent.get(PILOT)).rows().size());
        assertEquals(0, codec.decode(sent.get(ENGINEER)).rows().size());
    }

    @Test
    void noScannerNoField() {
        WarpScanService service = new WarpScanService();
        WarpScanService.Observer bare = new WarpScanService.Observer(OURS, new WorldPoint(0, 100, 0),
                WarpScanProjection.Status.NO_SCANNER, Optional.empty(), List.of(PILOT));
        WarpScanProjection picture = codec.decode(wire(service, List.of(bare),
                List.of(charging(HERS, 100, Warp.Kind.NORMAL)), (s, p) -> false, 20).get(PILOT));
        assertEquals(WarpScanProjection.none(), picture);
        WarpScanService.Observer blind = new WarpScanService.Observer(OURS, new WorldPoint(0, 100, 0),
                WarpScanProjection.Status.UNPOWERED, Optional.of(ComponentGrade.STRATEGIC), List.of(PILOT));
        assertEquals(0, codec.decode(wire(service, List.of(blind), List.of(charging(HERS, 100, Warp.Kind.NORMAL)),
                (s, p) -> false, 40).get(PILOT)).rows().size());
    }

    @Test
    void aShipNeverReadsHerOwnField() {
        WarpScanService service = new WarpScanService();
        WarpScanProjection picture = codec.decode(wire(service, List.of(observer(ComponentGrade.STRATEGIC)),
                List.of(charging(OURS, 0, Warp.Kind.NORMAL)), (s, p) -> false, 20).get(PILOT));
        assertTrue(picture.rows().isEmpty());
    }

    /**
     * A handle is the reading ship's own: stable while she is read, never a ship key, unrelated between two reading
     * ships, and let go when she has not been read for a while. INTERCEPT resolves only a handle that is read now.
     */
    @Test
    void handlesAreTheReadingShipsOwn() {
        WarpScanService service = new WarpScanService();
        WarpScanService.Observer theirs = new WarpScanService.Observer(THIRD, new WorldPoint(0, 100, 0),
                WarpScanProjection.Status.READING, Optional.of(ComponentGrade.CAPITAL), List.of());
        List<WarpScanService.Target> two = List.of(charging(HERS, 3_000, Warp.Kind.NORMAL),
                charging(new ShipKey(99), 4_000, Warp.Kind.NORMAL));
        service.pictures(List.of(observer(ComponentGrade.CAPITAL), theirs), two, (s, p) -> false, 20);
        Map<ShipKey, Integer> ours = service.handles(OURS);
        assertEquals(Set.of(HERS, new ShipKey(99)), ours.keySet());
        assertNotEquals(ours.get(HERS), ours.get(new ShipKey(99)));
        assertNotEquals((long) ours.get(HERS), HERS.value(), "a handle is not her key");
        int hers = ours.get(HERS);
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), two, (s, p) -> false, 40);
        assertEquals(hers, service.handles(OURS).get(HERS), "stable while she is read");
        assertEquals(Optional.of(HERS), service.resolve(OURS, hers).map(WarpScanService.Read::ship));
        assertEquals(Optional.empty(), service.resolve(THIRD, hers + 1000));
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(), (s, p) -> false, 60);
        assertEquals(Optional.empty(), service.resolve(OURS, hers), "a field not read now is not resolved");
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(), (s, p) -> false,
                60 + WarpScanService.FORGET_TICKS);
        assertTrue(service.handles(OURS).isEmpty(), "let go after a while unread");
    }

    /**
     * ADR-0187: a server seat (a scenario's crew, Lumen) picks the row its own picture shows for a ship, as a crew
     * reads it off the screen: the handle read now, never one let go of or not read in this pass.
     */
    @Test
    void aSeatFindsTheHandleItsPictureShowsHerUnderNow() {
        WarpScanService service = new WarpScanService();
        assertEquals(java.util.OptionalInt.empty(), service.readNow(OURS, HERS), "nothing read yet");
        List<WarpScanService.Target> two = List.of(charging(HERS, 3_000, Warp.Kind.NORMAL),
                charging(new ShipKey(99), 4_000, Warp.Kind.NORMAL));
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), two, (s, p) -> false, 20);
        assertEquals(java.util.OptionalInt.of(service.handles(OURS).get(HERS)), service.readNow(OURS, HERS));
        assertEquals(Optional.of(HERS), service.resolve(OURS, service.readNow(OURS, HERS).getAsInt())
                .map(WarpScanService.Read::ship));
        assertEquals(java.util.OptionalInt.empty(), service.readNow(OURS, THIRD), "never read");
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(), (s, p) -> false, 40);
        assertEquals(java.util.OptionalInt.empty(), service.readNow(OURS, HERS), "held, but not read in this pass");
    }

    /** At most sixteen fields a picture, the nearest. */
    @Test
    void thePictureIsBoundedNearestFirst() {
        WarpScanService service = new WarpScanService();
        List<WarpScanService.Target> many = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            many.add(charging(new ShipKey(100 + i), 50_000 - i * 1_000, Warp.Kind.NORMAL));
        }
        WarpScanProjection picture = codec.decode(wire(service, List.of(observer(ComponentGrade.STRATEGIC)), many,
                (s, p) -> false, 20).get(PILOT));
        assertEquals(WarpScanProjection.MAX_ROWS, picture.rows().size());
        assertEquals(31_000, picture.rows().get(0).rangeMetres());
        assertEquals(46_000, picture.rows().get(WarpScanProjection.MAX_ROWS - 1).rangeMetres());
        // A handle not shown (a field beyond the sixteen) resolves to nothing, so INTERCEPT typed with a guessed
        // number cannot name, or have its answer tell the lane of, a field the crew were never shown.
        java.util.Set<Integer> shown = new java.util.HashSet<>();
        picture.rows().forEach(row -> shown.add(row.handle()));
        for (int handle : service.handles(OURS).values()) {
            assertEquals(shown.contains(handle), service.resolve(OURS, handle).isPresent(), "handle " + handle);
        }
    }

    private static WarpWakes arrivedNear(ShipKey ship, double x, long tick) {
        WarpWakes wakes = new WarpWakes();
        wakes.left(new WarpWakes.Wake(ship, WarpWakes.End.ARRIVED, new WorldPoint(x, 100, 0), LEG, tick,
                Warp.Kind.NORMAL, 5));
        return wakes;
    }

    private Map<UUID, byte[]> wire(WarpScanService service, List<WarpScanService.Observer> observers,
            WarpWakes wakes, java.util.function.BiPredicate<ShipKey, UUID> hidden, long tick) {
        Map<UUID, byte[]> bytes = new java.util.HashMap<>();
        service.pictures(observers, List.of(), wakes, hidden, tick)
                .forEach((player, picture) -> bytes.put(player, codec.encode(picture)));
        return bytes;
    }

    /** ADR-0186 B3: a supercapital crew is told where a ship came out and where from; a capital crew is not. */
    @Test
    void aSupercapitalCrewIsToldWhereSheArrivedFrom() {
        WarpScanService service = new WarpScanService();
        WarpWakes wakes = arrivedNear(HERS, 2_000, 0);
        WarpScanProjection picture = codec.decode(wire(service, List.of(observer(ComponentGrade.SUPERCAPITAL)),
                wakes, (s, p) -> false, 600).get(PILOT));
        WarpScanProjection.WakeRow wake = picture.wakes().get(0);
        assertEquals(WarpScanProjection.WakeEnd.ARRIVED, wake.end());
        assertEquals("Sol", wake.otherName(), "she arrived from Sol");
        assertEquals(600, wake.ageTicks());
        assertEquals(90, wake.bearingDegrees());
        assertTrue(service.resolveWake(OURS, wake.handle()).isPresent());
        byte[] capital = wire(new WarpScanService(), List.of(observer(ComponentGrade.CAPITAL)), wakes,
                (s, p) -> false, 600).get(PILOT);
        assertTrue(codec.decode(capital).wakes().isEmpty(), "a capital scanner reads no wake");
        assertFalse(new String(capital, StandardCharsets.ISO_8859_1).contains("Sol"), "nor its name, on the wire");
    }

    /** ADR-0148: her wake is not read by those her stealth hides her from, decided for each player. */
    @Test
    void aCloakedShipsWakeIsNotSentToThoseSheIsHiddenFrom() {
        WarpWakes wakes = arrivedNear(HERS, 2_000, 0);
        Map<UUID, byte[]> hiddenFromPilot = wire(new WarpScanService(),
                List.of(observer(ComponentGrade.STRATEGIC)), wakes, (s, p) -> s.equals(HERS) && p.equals(PILOT), 20);
        byte[] empty = codec.encode(new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.STRATEGIC), List.of()));
        assertArrayEquals(empty, hiddenFromPilot.get(PILOT), "the pilot she is hidden from is sent nothing of it");
        assertEquals(1, codec.decode(hiddenFromPilot.get(ENGINEER)).wakes().size(),
                "the engineer she is not hidden from is told");
        WarpScanService all = new WarpScanService();
        Map<UUID, byte[]> hiddenFromAll = wire(all, List.of(observer(ComponentGrade.STRATEGIC)), wakes,
                (s, p) -> s.equals(HERS), 20);
        assertArrayEquals(empty, hiddenFromAll.get(ENGINEER));
        assertEquals(Optional.empty(), all.resolveWake(OURS, 1), "and no handle names it");
    }

    @Test
    void aShipNeverReadsHerOwnWake() {
        WarpScanProjection picture = codec.decode(wire(new WarpScanService(),
                List.of(observer(ComponentGrade.STRATEGIC)), arrivedNear(OURS, 0, 0), (s, p) -> false, 20)
                .get(PILOT));
        assertTrue(picture.wakes().isEmpty());
    }

    /**
     * ADR-0186 B5: the answer to an INTERCEPT carries only what the scanner disclosed (the name at her lane's end)
     * and the crew's own times: no catalog key, no route, and nothing of her beyond the lane.
     */
    @Test
    void herRouteIsNeverSent() {
        WarpScanService service = new WarpScanService();
        List<WarpScanService.Observer> observers = List.of(observer(ComponentGrade.CAPITAL));
        service.pictures(observers, List.of(charging(HERS, 5_000, Warp.Kind.NORMAL)), (s, p) -> false, 20);
        WarpScanService.Read read = service.resolve(OURS, 1).orElseThrow();
        assertEquals(4.0e16, read.laneMetres(), "her lane's length, a fact of the chart once her lane is read");
        service.answered(OURS, new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, read.reading().toName(),
                1_300, 2_000, 700, false), 20);
        byte[] bytes = wire(service, observers, List.of(charging(HERS, 5_000, Warp.Kind.NORMAL)), (s, p) -> false,
                40).get(PILOT);
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("voidcraft:") || text.contains("system/") || text.contains("lane/"),
                "no catalog key reaches the wire");
        WarpScanProjection.Intercept answer = codec.decode(bytes).intercept().orElseThrow();
        assertEquals("Vael", answer.toName());
        assertEquals(700, answer.marginTicks());
        assertTrue(codec.decode(wire(service, observers, List.of(), (s, p) -> false,
                20 + WarpScanService.ANSWER_TICKS).get(PILOT)).intercept().isEmpty(), "shown for a minute");
        WarpScanService light = new WarpScanService();
        light.pictures(List.of(observer(ComponentGrade.STANDARD)), List.of(charging(HERS, 5_000, Warp.Kind.NORMAL)),
                (s, p) -> false, 20);
        assertEquals(0, light.resolve(OURS, 1).orElseThrow().laneMetres(), "no lane read, no lane length kept");
    }

    /**
     * A handle is never given twice while a client may hold it (the scanner screen keeps a crew's own choice): not
     * after her book was let go for a pass she did not read (she left space, or was unloaded), and not by another
     * ship's book, which a crew member who changed ships reads next.
     */
    @Test
    void aHandleIsNeverGivenTwice() {
        WarpScanService service = new WarpScanService();
        service.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)), List.of(charging(HERS, 3_000,
                Warp.Kind.NORMAL)), arrivedNear(HERS, 2_000, 0), (s, p) -> false, 20);
        int hers = service.handles(OURS).get(HERS);
        int wake = codec.decode(codec.encode(service.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)),
                List.of(), arrivedNear(HERS, 2_000, 0), (s, p) -> false, 30).get(PILOT))).wakes().get(0).handle();
        service.pictures(List.of(), List.of(charging(HERS, 3_000, Warp.Kind.NORMAL)), (s, p) -> false, 40);
        assertTrue(service.handles(OURS).isEmpty(), "a pass she did not read lets her book go");
        WarpScanProjection again = service.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)),
                List.of(charging(THIRD, 3_000, Warp.Kind.NORMAL)), arrivedNear(THIRD, 2_000, 40), (s, p) -> false, 60)
                .get(PILOT);
        assertNotEquals(hers, (int) service.handles(OURS).get(THIRD), "another ship is never shown by her handle");
        assertNotEquals(wake, again.wakes().get(0).handle(), "nor another wake by its handle");
        WarpScanService.Observer theirs = new WarpScanService.Observer(new ShipKey(5), new WorldPoint(0, 100, 0),
                WarpScanProjection.Status.READING, Optional.of(ComponentGrade.CAPITAL), List.of());
        service.pictures(List.of(observer(ComponentGrade.CAPITAL), theirs), List.of(charging(THIRD, 3_000,
                Warp.Kind.NORMAL), charging(HERS, 4_000, Warp.Kind.NORMAL)), (s, p) -> false, 80);
        Set<Integer> given = new java.util.HashSet<>(service.handles(OURS).values());
        given.retainAll(service.handles(new ShipKey(5)).values());
        assertTrue(given.isEmpty(), "no two books give the same handle");
    }

    /**
     * The star map's warp layer (the master plan's section 8): the map is given each field and wake the latest picture
     * shows as nobody aboard would be shown it, placed from the rounded bearing and range the crew already read, never
     * from her hull; with her lane only when the class reads it, and with how old it is and which scanner read it.
     */
    @Test
    void theStarMapIsGivenWhatThePictureShowsAndNoMore() {
        WarpScanService service = new WarpScanService();
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(charging(HERS, 12_340, Warp.Kind.NORMAL)),
                (s, p) -> false, 20);
        List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace> traces = service.traces(OURS);
        assertEquals(1, traces.size());
        dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace field = traces.get(0);
        assertEquals(dev.voidcraft.contract.navigation.NavMapView.WarpTraceKind.FIELD, field.kind());
        assertEquals(12_300, field.at().x(), 1e-6, "from the range she was shown, to the nearest 100 m");
        assertEquals(100, field.at().y(), 1e-6);
        assertEquals(0, field.at().z(), 1e-6);
        assertEquals(Optional.of(LANE), field.lane());
        assertEquals(Optional.of(VAEL), field.towards());
        assertEquals(ComponentGrade.CAPITAL, field.sensor());
        assertEquals(0, field.ageTicks());
        assertEquals(Optional.of(Warp.Kind.NORMAL), field.drive());

        WarpScanService standard = new WarpScanService();
        standard.pictures(List.of(observer(ComponentGrade.STANDARD)), List.of(charging(HERS, 9_000,
                Warp.Kind.NORMAL)), (s, p) -> false, 20);
        assertEquals(Optional.empty(), standard.traces(OURS).get(0).lane(), "a standard scanner reads no lane");
        assertEquals(Optional.empty(), standard.traces(OURS).get(0).drive());

        WarpScanService stealth = new WarpScanService();
        stealth.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(charging(HERS, 12_340, Warp.Kind.NORMAL)),
                (s, p) -> s.equals(HERS) && p.equals(PILOT), 20);
        assertTrue(stealth.traces(OURS).isEmpty(), "hidden from one of her crew, she is on nobody's map");
        assertTrue(new WarpScanService().traces(OURS).isEmpty(), "nothing read, nothing on the map");
    }

    @Test
    void aWakeOnTheMapCarriesItsLaneAndItsAge() {
        WarpScanService service = new WarpScanService();
        WarpWakes wakes = new WarpWakes();
        wakes.left(new WarpWakes.Wake(HERS, WarpWakes.End.DEPARTED, new WorldPoint(0, 100, -2_000), LEG, 0,
                Warp.Kind.TRANSWARP, 5));
        service.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)), List.of(), wakes, (s, p) -> false, 1_200);
        List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace> traces = service.traces(OURS);
        assertEquals(1, traces.size());
        dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace wake = traces.get(0);
        assertEquals(dev.voidcraft.contract.navigation.NavMapView.WarpTraceKind.DEPARTED, wake.kind());
        assertEquals(1_200, wake.ageTicks());
        assertEquals(Optional.of(LANE), wake.lane());
        assertEquals(Optional.of(VAEL), wake.towards());
        assertEquals(-2_000, wake.at().z(), 1e-6, "due north, 2 km");
        assertEquals(ComponentGrade.SUPERCAPITAL, wake.sensor());
    }
    /**
     * ADR-0187 D18: a follow through warp sees of one ship only what her own scanner's latest picture showed her crew:
     * the row of her forming field and the row of her departed wake, under the handles they were shown.
     */
    @Test
    void aFollowSeesOnlyTheRowsHerPictureShowsOfOneShip() {
        WarpScanService service = new WarpScanService();
        assertEquals(Optional.empty(), service.seenOf(OURS, HERS), "a ship that never read has no picture");
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(charging(HERS, 3_000, Warp.Kind.NORMAL)),
                (s, p) -> false, 20);
        WarpScanService.Seen seen = service.seenOf(OURS, HERS).orElseThrow();
        assertEquals(WarpScanProjection.Status.READING, seen.status());
        assertEquals(service.readNow(OURS, HERS).getAsInt(), seen.field().orElseThrow().handle());
        assertEquals(Optional.empty(), seen.wake());
        assertEquals(Optional.empty(), service.seenOf(OURS, THIRD).orElseThrow().field(), "another ship is not her");
        service.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(charging(HERS, 3_000, Warp.Kind.NORMAL)),
                (ship, player) -> ship.equals(HERS), 40);
        assertEquals(Optional.empty(), service.seenOf(OURS, HERS).orElseThrow().field(), "hidden, she is not seen");
        WarpScanService blind = new WarpScanService();
        blind.pictures(List.of(new WarpScanService.Observer(OURS, new WorldPoint(0, 100, 0),
                WarpScanProjection.Status.UNPOWERED, Optional.of(ComponentGrade.CAPITAL), List.of())),
                List.of(charging(HERS, 3_000, Warp.Kind.NORMAL)), (s, p) -> false, 20);
        assertEquals(WarpScanProjection.Status.UNPOWERED, blind.seenOf(OURS, HERS).orElseThrow().status());
        assertEquals(Optional.empty(), blind.seenOf(OURS, HERS).orElseThrow().field());
    }

    /** Her departed wake, the youngest; never an arrival, and never one whose handle a field's row also shows. */
    @Test
    void aFollowSeesHerDepartedWake() {
        WarpWakes wakes = new WarpWakes();
        wakes.left(new WarpWakes.Wake(HERS, WarpWakes.End.ARRIVED, new WorldPoint(1_000, 100, 0), LEG, 0,
                Warp.Kind.NORMAL, 3));
        wakes.left(new WarpWakes.Wake(HERS, WarpWakes.End.DEPARTED, new WorldPoint(2_000, 100, 0), LEG, 10,
                Warp.Kind.TRANSWARP, 6));
        WarpScanService service = new WarpScanService();
        service.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)), List.of(), wakes, (s, p) -> false, 100);
        WarpScanService.SeenWake wake = service.seenOf(OURS, HERS).orElseThrow().wake().orElseThrow();
        assertEquals(WarpWakes.End.DEPARTED, wake.wake().end());
        assertEquals(6, wake.wake().factor());
        assertTrue(service.resolveWake(OURS, wake.handle()).isPresent());
        WarpScanService capital = new WarpScanService();
        capital.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(), wakes, (s, p) -> false, 100);
        assertEquals(Optional.empty(), capital.seenOf(OURS, HERS).orElseThrow().wake(), "a capital reads no wake");
        // Field and wake handles are counted apart, and SLIPSTREAM resolves a field first: a wake under a number a
        // field's row also shows would chase that field's ship, so it is not followed by.
        WarpWakes departed = new WarpWakes();
        departed.left(new WarpWakes.Wake(HERS, WarpWakes.End.DEPARTED, new WorldPoint(2_000, 100, 0), LEG, 10,
                Warp.Kind.TRANSWARP, 6));
        WarpScanService clash = new WarpScanService();
        clash.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)),
                List.of(charging(THIRD, 3_000, Warp.Kind.NORMAL)), departed, (s, p) -> false, 100);
        int field = clash.readNow(OURS, THIRD).getAsInt();
        assertEquals(1, field);
        assertTrue(clash.resolveWake(OURS, 1).isPresent(), "her wake is wake 1, as THIRD's field is field 1");
        assertEquals(Optional.empty(), clash.seenOf(OURS, HERS).orElseThrow().wake());
    }

    /**
     * ADR-0187 D20: a crew that takes a chase once she is in warp (chase-fly's) orders SLIPSTREAM on what her scanner
     * shows of her: her field while it forms, else her departed wake, and never a wake whose number a field's row also
     * shows. A live run of 2026-12-31 found the crew asking for her field only: once she was gone it never ordered.
     */
    @Test
    void aCrewChasesHerFieldOrElseHerDepartedWake() {
        WarpWakes departed = new WarpWakes();
        departed.left(new WarpWakes.Wake(HERS, WarpWakes.End.DEPARTED, new WorldPoint(2_000, 100, 0), LEG, 10,
                Warp.Kind.NORMAL, 1));
        WarpScanService gone = new WarpScanService();
        gone.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)), List.of(), departed, (s, p) -> false, 100);
        assertEquals(java.util.OptionalInt.empty(), gone.readNow(OURS, HERS), "no field: she is in warp");
        int wake = gone.chaseHandle(OURS, HERS).orElseThrow();
        assertEquals(Optional.of(HERS), gone.resolveWake(OURS, wake).map(WarpWakes.Wake::ship));
        WarpScanService forming = new WarpScanService();
        forming.pictures(List.of(observer(ComponentGrade.CAPITAL)), List.of(charging(HERS, 3_000, Warp.Kind.NORMAL)),
                (s, p) -> false, 20);
        assertEquals(forming.readNow(OURS, HERS), forming.chaseHandle(OURS, HERS), "her field first");
        WarpScanService clash = new WarpScanService();
        clash.pictures(List.of(observer(ComponentGrade.SUPERCAPITAL)),
                List.of(charging(THIRD, 3_000, Warp.Kind.NORMAL)), departed, (s, p) -> false, 100);
        assertEquals(java.util.OptionalInt.empty(), clash.chaseHandle(OURS, HERS), "wake 1 is also THIRD's field 1");
        assertEquals(java.util.OptionalInt.empty(), gone.chaseHandle(OURS, THIRD), "never read");
    }
}
