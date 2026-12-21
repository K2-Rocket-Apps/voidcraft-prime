package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.contact.ContactMaterial;
import dev.voidcraft.adapter.vs.contact.ForceWindow;
import dev.voidcraft.adapter.vs.contact.ShipContact;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.ships.properties.ShipTransform;
import org.valkyrienskies.core.api.world.PhysLevel;

class VsPairContactTest {
    private static final Path DATA = Path.of("verification/helm-impacts/contact-replay");
    private static final double DT = 1.0 / 60;
    private final DimensionKey space = new DimensionKey("voidcraft", "space");
    private final Map<Long, ShipHandle> ids = Map.of(9L, handle(4), 5L, handle(8));
    private final Map<Long, PhysShip> ships = new HashMap<>();
    private final Vector3d scale = new Vector3d(1);
    private final List<Vector3d> forces = new ArrayList<>();
    private int disables, enables, failures, drains;
    private final PhysLevel level = (PhysLevel) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PhysLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getDimension" -> "space";
                case "getShipById" -> ships.get((Long) args[0]);
                case "disableCollisionBetween" -> { disables++; yield true; }
                case "enableCollisionBetween" -> { enables++; yield true; }
                default -> throw new AssertionError(method.getName());
            });

    private static ShipHandle handle(long key) {
        return new ShipHandle(new ShipKey(key), ShipEpoch.INITIAL);
    }

    private ShipContact.Sample install(long id, String line) {
        var f = Arrays.stream(line.split(" ")).mapToDouble(Double::parseDouble).toArray();
        var sample = new ShipContact.Sample(new Vector3d(f[1], f[2], f[3]), new Vector3d(f[14], f[15], f[16]),
                new Quaterniond(f[10], f[11], f[12], f[13]), new Vector3d(f[4], f[5], f[6]),
                new Vector3d(f[7], f[8], f[9]), f[17], new Matrix3d().set(Arrays.copyOfRange(f, 18, 27)));
        var slot = new ForceWindow.Slot();
        var transform = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ShipTransform.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getPosition" -> sample.center();
                    case "getRotation" -> sample.rotation();
                    case "getPositionInModel" -> sample.origin();
                    case "getScaling" -> scale;
                    default -> throw new AssertionError(method.getName());
                });
        ships.put(id, (PhysShip) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{PhysShip.class, ForceWindow.Body.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getId" -> id;
                    case "getMass" -> sample.mass();
                    case "getVelocity" -> sample.velocity();
                    case "getAngularVelocity" -> sample.spin();
                    case "getMomentOfInertia" -> sample.inertia();
                    case "getTransform" -> transform;
                    case "isStatic" -> false;
                    case "contactSlot" -> slot;
                    case "queueEmpty" -> true;
                    case "applyWorldForce" -> { forces.add(new Vector3d((Vector3dc) args[0])); yield null; }
                    case "applyWorldTorque" -> null;
                    case "drainReaction" -> { drains++; yield null; }
                    default -> throw new AssertionError(method.getName());
                }));
        return sample;
    }

    private static ShipContact prepare(ShipContact.Sample a, ShipContact.Sample b) throws IOException {
        var kg = new IdentityHashMap<ContactMaterial.Cell, Double>();
        var weights = new HashMap<String, Double>();
        for (String line : Files.readAllLines(DATA.resolve("endeavour-weights.txt"))) {
            String[] s = line.split(" ");
            weights.put(s[0], Double.valueOf(s[1]));
        }
        var cells = new ArrayList<ContactMaterial.Cell>();
        try (var input = new GZIPInputStream(Files.newInputStream(DATA.resolve("orbit152.txt.gz")));
                var text = new java.io.BufferedReader(new java.io.InputStreamReader(input,
                        java.nio.charset.StandardCharsets.UTF_8))) {
            for (int n = 0; n < 4872; n++) {
                String[] s = text.readLine().split(" ");
                var cell = new ContactMaterial.Cell(Integer.parseInt(s[0]), Integer.parseInt(s[1]),
                        Integer.parseInt(s[2]), Integer.parseInt(s[3]), s[4],
                        new ContactMaterial.Resistance(Long.parseLong(s[5]), Double.parseDouble(s[6])));
                cells.add(cell);
                kg.put(cell, weights.get(s[4].substring(6, s[4].indexOf('}'))));
            }
        }
        return new ShipContact(cells, kg, a, b);
    }

    private void drain(long id) {
        var slot = ((ForceWindow.Body) ships.get(id)).contactSlot();
        slot.capture(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        slot.drained();
    }

    @Test
    void callbacksAfterFinalStopCannotRearmOrReportAPhantomFailure() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var contact = prepare(install(9, poses.get(0)), install(5, poses.get(1)));
        var filters = new VsContactFilters();
        var key = new VsContactFilters.Pair("space", 9, ids.get(9L), 5, ids.get(5L));
        var geometry = new ArrayList<ShipContact.Geometry>();
        var driver = new VsPairDriver(filters, key, 9, contact, new Vector3d(), 120, 32,
                (cell, before, after) -> true, geometry::add, () -> failures++, () -> failures++);
        var frames = new ArrayList<Long>();
        assertTrue(driver.schedule(level, space, Map.of(space, 1L), 1, DT, ids::get, false,
                () -> frames.add(1L), () -> failures++));
        drain(9);
        drain(5);
        assertTrue(filters.owns(key));
        int before = contact.issued();
        assertTrue(driver.retire(0));
        assertFalse(driver.schedule(level, space, Map.of(space, 2L), 2, DT, ids::get, false,
                () -> frames.add(2L), () -> failures++));
        driver.missingStep();
        assertEquals(0, failures);
        assertEquals(before, contact.issued());
        assertEquals(List.of(1L), frames);
        assertEquals(2, drains);
        assertEquals(1, disables);
        assertEquals(0, enables);
        assertTrue(filters.owns(key));
    }

    @Test
    void losingTheDimensionWhileOneDrainIsPendingRefusesExactlyThatStep() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var contact = prepare(install(9, poses.get(0)), install(5, poses.get(1)));
        var filters = new VsContactFilters();
        var key = new VsContactFilters.Pair("space", 9, ids.get(9L), 5, ids.get(5L));
        var geometry = new ArrayList<ShipContact.Geometry>();
        var driver = new VsPairDriver(filters, key, 9, contact, new Vector3d(), 120, 32,
                (cell, before, after) -> true, geometry::add, () -> failures++, () -> failures++);
        var refused = new ArrayList<Long>();
        assertTrue(driver.schedule(level, space, Map.of(space, 1L), 1, DT, ids::get, false,
                () -> failures++, () -> refused.add(1L)));
        drain(5);
        // No local clock advances once the witness dimension is detached.
        driver.missingStep();
        driver.missingStep();
        assertTrue(geometry.isEmpty());
        assertFalse(((ForceWindow.Body) ships.get(9L)).contactSlot().armed());
        assertFalse(((ForceWindow.Body) ships.get(5L)).contactSlot().armed());
        assertEquals(1, failures);
        assertEquals(List.of(1L), refused);
        assertEquals(0, disables);
        assertEquals(0, contact.issued());
        assertTrue(driver.retire(0));
    }

    @Test
    void physicsKnowsAFailedControlCellBeforeItsMinecraftEdit() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var a = install(9, poses.get(0));
        var b = install(5, poses.get(1));
        ((Vector3d) b.velocity()).mul(2);
        var contact = prepare(a, b);
        var filters = new VsContactFilters();
        var key = new VsContactFilters.Pair("space", 9, ids.get(9L), 5, ids.get(5L));
        var geometry = new ArrayList<ShipContact.Geometry>();
        var driver = new VsPairDriver(filters, key, 9, contact, new Vector3d(), 120, 32,
                (cell, before, after) -> true, geometry::add, () -> failures++, () -> failures++);
        assertTrue(driver.schedule(level, space, Map.of(space, 1L), 1, DT, ids::get, false,
                () -> { }, () -> failures++));
        drain(9);
        drain(5);
        assertEquals(0, failures);
        assertEquals(0, contact.applied());
        assertTrue(contact.issued() > 0);
        var broken = contact.cell(0);
        long engine = broken.side() == 0 ? 9L : 5L;
        var console = new dev.voidcraft.model.space.BlockCell(broken.x(), broken.y(), broken.z());
        assertTrue(driver.failed(engine, ids.get(engine), console));
        assertFalse(driver.failed(engine, handle(15), console));
        assertFalse(driver.failed(engine, ids.get(engine), new dev.voidcraft.model.space.BlockCell(0, 0, 0)));
    }

    @Test
    void adapterSchedulesOneReactionAndOnlyPublishesAfterTheSecondDrain() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var a = install(9, poses.get(0));
        var b = install(5, poses.get(1));
        var contact = prepare(a, b);
        var filters = new VsContactFilters();
        var key = new VsContactFilters.Pair("space", 9, ids.get(9L), 5, ids.get(5L));
        var geometry = new ArrayList<ShipContact.Geometry>();
        var driver = new VsPairDriver(filters, key, 9, contact, new Vector3d(), 120, 32,
                (cell, before, after) -> true, geometry::add, () -> failures++, () -> failures++);
        var clocks = new HashMap<DimensionKey, Long>();
        var observed = new ArrayList<Boolean>();
        var refused = new ArrayList<Long>();
        Runnable publish = () -> observed.add(filters.owns(key));
        // An already submitted ordinary load makes the pair ineligible for this interval.
        clocks.put(space, 1L);
        assertFalse(driver.schedule(level, space, clocks, 1, DT, ids::get, true, publish, () -> refused.add(1L)));
        assertFalse(((ForceWindow.Body) ships.get(9L)).contactSlot().armed());
        assertTrue(observed.isEmpty());
        clocks.put(space, 2L);
        assertTrue(driver.schedule(level, space, clocks, 2, DT, ids::get, false, publish, () -> refused.add(2L)));
        drain(9);
        assertTrue(geometry.isEmpty());
        assertTrue(observed.isEmpty());
        assertEquals(0, disables);
        drain(5);
        assertEquals(List.of(true), observed);
        assertEquals(1, geometry.size());
        assertEquals(2L, geometry.get(0).step());
        assertFalse(geometry.get(0).changes().isEmpty());
        assertEquals(1, disables);
        assertEquals(2, forces.size());
        assertTrue(forces.get(0).length() > 0);
        assertTrue(forces.get(0).add(forces.get(1), new Vector3d()).length() < 1e-4);
        assertEquals(0, failures);
        clocks.put(space, 3L);
        assertTrue(driver.schedule(level, space, clocks, 3, DT, ids::get, false, publish, () -> refused.add(3L)));
        drain(5);
        clocks.put(space, 4L);
        driver.expire();
        assertEquals(List.of(3L), refused);
        assertEquals(1, failures);
        assertEquals(List.of(true), observed);
        assertEquals(1, geometry.size());
        assertEquals(2L, geometry.get(0).step());
        assertFalse(geometry.get(0).changes().isEmpty());
        assertTrue(filters.owns(key));
        assertFalse(((ForceWindow.Body) ships.get(9L)).contactSlot().armed());
        assertTrue(driver.retire(0));
    }

    @Test
    void preflightStaysNativeOutsideTheSweepAndRejectsReboundIdentities() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var a = install(9, poses.get(0));
        var b = install(5, poses.get(1));
        var contact = prepare(a, b);
        var filters = new VsContactFilters();
        var key = new VsContactFilters.Pair("space", 9, ids.get(9L), 5, ids.get(5L));
        var geometry = new ArrayList<ShipContact.Geometry>();
        var driver = new VsPairDriver(filters, key, 9, contact, new Vector3d(), 120, 32,
                (cell, before, after) -> true, geometry::add, () -> failures++, () -> failures++);
        ((Vector3d) b.center()).z -= 100;
        assertFalse(driver.schedule(level, space, Map.of(space, 1L), 1, DT, ids::get, false,
                () -> failures++, () -> failures++));
        ((Vector3d) b.center()).z += 100;
        assertFalse(driver.schedule(level, space, Map.of(space, 2L), 2, DT,
                id -> id == 5 ? handle(33) : ids.get(id), false, () -> failures++, () -> failures++));
        assertFalse(((ForceWindow.Body) ships.get(5L)).contactSlot().armed());
        assertEquals(0, failures);
        assertEquals(0, disables);
        assertTrue(driver.retire(0));
    }

    @Test
    void clearWithdrawalEndsPresentationOnlyAfterBothNativeDrains() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var a = install(9, poses.get(0));
        var b = install(5, poses.get(1));
        ((Vector3d) b.center()).z -= 2.5;
        var contact = prepare(a, b);
        var filters = new VsContactFilters();
        var key = new VsContactFilters.Pair("space", 9, ids.get(9L), 5, ids.get(5L));
        var events = new ArrayList<String>();
        var driver = new VsPairDriver(filters, key, 9, contact, new Vector3d(), 120, 32,
                (cell, before, after) -> true, frame -> events.add("pose " + frame.step()),
                () -> events.add("end"), () -> failures++);
        for (long step = 1; step <= 2; step++) {
            assertTrue(driver.schedule(level, space, Map.of(space, step), step, DT, ids::get, false,
                    () -> events.add("publish"), () -> failures++));
            drain(9);
            assertFalse(events.contains("end"));
            drain(5);
            if (step == 1) {
                ((Vector3d) b.center()).z -= 3;
                ((Vector3d) b.velocity()).negate();
            }
        }
        assertTrue(driver.released());
        assertEquals(List.of("pose 1", "publish", "end", "publish"), events);
        assertEquals(0, failures);
    }

    @Test
    void changedScaleCannotReleaseAnOwnedPair() throws IOException {
        withdraw(true);
    }

    @Test
    void clearWithdrawalAfterBothDrainsRestoresNativeCollision() throws IOException {
        withdraw(false);
    }

    private void withdraw(boolean resized) throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var a = install(9, poses.get(0));
        var b = install(5, poses.get(1));
        ((Vector3d) b.center()).z -= 2.5;
        var contact = prepare(a, b);
        var ownership = new ArrayList<Boolean>();
        var filters = new VsContactFilters();
        Runnable publish = () -> {
            assertEquals(2 * (ownership.size() + 1), drains);
            var claims = filters.claims("space", ids).orElseThrow();
            assertEquals(claims.containsKey(ids.get(5L)), claims.containsKey(ids.get(9L)));
            ownership.add(!claims.isEmpty());
        };
        var pair = new VsPairContact(filters, contact, "space", 9, ids.get(9L), 5, ids.get(5L));
        try (var dispatch = VsContactDispatch.at(level, space, Map.of(space, 1L), 1, ids, ids::get)) {
            dispatch.afterReaction(publish);
            assertTrue(pair.arm(dispatch, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
            drain(5);
            assertEquals(0, disables);
            assertTrue(ownership.isEmpty());
            drain(9);
        }
        assertTrue(pair.held());
        assertEquals(0, pair.result().work());
        ((Vector3d) b.center()).z -= 3;
        ((Vector3d) b.velocity()).negate();
        try (var dispatch = VsContactDispatch.at(level, space, Map.of(space, 2L), 2, ids, ids::get)) {
            dispatch.afterReaction(publish);
            assertTrue(pair.arm(dispatch, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
            drain(9);
            if (resized) scale.z = 2;
            drain(5);
        }
        assertEquals(resized ? List.of(true) : List.of(true, false), ownership);
        assertEquals(resized ? 0 : 1, enables);
        assertEquals(resized ? 1 : 0, failures);
        assertEquals(resized, pair.held());
        assertEquals(!resized, pair.released());
        assertEquals(!resized, contact.drained());
    }

    @Test
    void aStaleSurveyCannotArmAndAHoleInOwnedStepsCannotSilentlyCoast() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var a = install(9, poses.get(0));
        var b = install(5, poses.get(1));
        var filters = new VsContactFilters();
        var contact = prepare(a, b);
        var pair = new VsPairContact(filters, contact, "space", 9, ids.get(9L), 5, ids.get(5L));
        var replacement = Map.of(5L, handle(12), 9L, ids.get(9L));
        try (var wrong = VsContactDispatch.at(level, space, Map.of(space, 1L), 1, replacement, replacement::get)) {
            assertFalse(pair.arm(wrong, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
        }
        int priorForces = -1;
        int priorEdits = -1;
        for (long step : new long[]{1, 3}) {
            try (var dispatch = VsContactDispatch.at(level, space, Map.of(space, step), step, ids, ids::get)) {
                assertTrue(pair.arm(dispatch, DT, 3 * DT, .02, new Vector3d(), 32,
                        (cell, before, after) -> true, () -> failures++));
                drain(9);
                drain(5);
            }
            if (step == 1) {
                assertEquals(0, failures);
                assertTrue(pair.result().work() > 0);
                priorForces = forces.size();
                priorEdits = contact.issued();
            }
            ((Vector3d) b.center()).fma(2 * DT, b.velocity());
        }
        assertEquals(1, failures);
        assertEquals(1, disables);
        assertTrue(pair.held());
        assertFalse(pair.released());
        assertEquals(2, priorForces);
        assertEquals(priorForces, forces.size());
        assertEquals(priorEdits, contact.issued());
    }

    @Test
    void reversedEngineIdsAndReversedDrainsStillPayForBothHullsOnlyOnce() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var a = install(9, poses.get(0));
        var b = install(5, poses.get(1));
        var filters = new VsContactFilters();
        var contact = prepare(a, b);
        var pair = new VsPairContact(filters, contact, "space", 9, ids.get(9L), 5, ids.get(5L));
        for (long step = 1; step <= 8 && forces.isEmpty(); step++) {
            try (var dispatch = VsContactDispatch.at(level, space, Map.of(space, step), step, ids, ids::get)) {
                assertTrue(pair.arm(dispatch, DT, 3 * DT, .02, new Vector3d(), 32,
                        (cell, before, after) -> before > after, () -> failures++));
                drain(5);
                assertEquals(0, forces.size());
                assertEquals(0, contact.issued());
                drain(9);
                assertEquals(0, failures);
                assertEquals(1, disables);
                assertFalse(pair.arm(dispatch, DT, 3 * DT, .02, new Vector3d(), 32,
                        (cell, before, after) -> true, () -> failures++));
            }
            if (forces.isEmpty()) {
                ((Vector3d) b.center()).fma(DT, b.velocity());
                ((Quaterniond) b.rotation()).integrate(DT, b.spin().x(), b.spin().y(), b.spin().z());
            }
        }
        assertEquals(2, forces.size());
        assertTrue(forces.get(0).length() > 0);
        assertTrue(forces.get(0).add(forces.get(1)).length() < 1e-4);
        assertTrue(pair.result().work() > 0);
        assertEquals(contact.issued(), pair.result().end());
    }

    @Test
    void terminalStopIncludesTheArmedIntervalThroughBothDrainsAndPublication() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var contact = prepare(install(9, poses.get(0)), install(5, poses.get(1)));
        var pair = new VsPairContact(new VsContactFilters(), contact, "space", 9, ids.get(9L), 5, ids.get(5L));
        try (var dispatch = VsContactDispatch.at(level, space, Map.of(space, 1L), 1, ids, ids::get)) {
            dispatch.afterReaction(() -> {
                assertEquals(2, drains);
                assertFalse(pair.retire(0));
            });
            assertTrue(pair.arm(dispatch, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
            drain(5);
            assertFalse(pair.retire(0));
            assertFalse(contact.drained());
            drain(9);
            assertEquals(1, disables);
            assertEquals(0, failures);
            assertTrue(pair.retire(0));
            assertEquals(contact.issued() == 0, contact.drained());
        }
        try (var next = VsContactDispatch.at(level, space, Map.of(space, 2L), 2, ids, ids::get)) {
            assertFalse(pair.arm(next, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
        }
    }

    @Test
    void missingSecondDrainExpiresAtTheNextLocalCallbackOnly() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var contact = prepare(install(9, poses.get(0)), install(5, poses.get(1)));
        var pair = new VsPairContact(new VsContactFilters(), contact, "space", 9, ids.get(9L), 5, ids.get(5L));
        var clock = new HashMap<>(Map.of(space, 1L));
        var left = ((ForceWindow.Body) ships.get(9L)).contactSlot();
        var right = ((ForceWindow.Body) ships.get(5L)).contactSlot();
        try (var first = VsContactDispatch.at(level, space, clock, 1, ids, ids::get);
                var next = VsContactDispatch.at(level, space, clock, 2, ids, ids::get)) {
            assertTrue(pair.arm(first, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
            drain(9);
            clock.put(new DimensionKey("minecraft", "overworld"), 99L);
            assertFalse(pair.arm(next, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
            assertTrue(left.armed() && right.armed());
            assertEquals(0, failures);
            assertFalse(pair.retire(0));
            clock.put(space, 2L);
            assertFalse(pair.arm(next, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> failures++));
            assertEquals(1, failures);
            assertFalse(left.armed() || right.armed());
            assertTrue(pair.retire(0));
            drain(5);
            assertTrue(forces.isEmpty());
            assertEquals(0, disables);
            assertEquals(0, contact.issued());
        }
        assertEquals(1, failures);
    }

    @Test
    void cancelledIntervalNotifiesOwnerBeforeTerminalStopCompletes() throws IOException {
        var poses = Files.readAllLines(DATA.resolve("approach100.txt"));
        var contact = prepare(install(9, poses.get(0)), install(5, poses.get(1)));
        var pair = new VsPairContact(new VsContactFilters(), contact, "space", 9, ids.get(9L), 5, ids.get(5L));
        try (var dispatch = VsContactDispatch.at(level, space, Map.of(space, 1L), 1, ids, ids::get)) {
            assertTrue(pair.arm(dispatch, DT, 3 * DT, .02, new Vector3d(), 32,
                    (cell, before, after) -> true, () -> {
                        assertFalse(pair.retire(0));
                        failures++;
                    }));
            assertFalse(pair.retire(0));
        }
        assertEquals(1, failures);
        assertTrue(pair.retire(0));
        assertTrue(contact.drained());
    }
}
