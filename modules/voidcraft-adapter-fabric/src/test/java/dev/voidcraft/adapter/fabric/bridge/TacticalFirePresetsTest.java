package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #235: what the Tactical console's Fire and Launch keys submit.
 *
 * <p>Before this, both keys aimed along ship {@code +Z} whatever way the mount faced, and Launch
 * named no target, so a guided round could never leave the console. The assertions are literal —
 * the exact envelope body a press produces — because the console builds nothing else: this is the
 * whole of what reaches {@code StationGateway.submit}. The source is a stub because the question
 * here is what the key does with an answer; {@code BridgeStatusSourceImplTest} asks whether the
 * server's answers are right, and {@code CascadeEngagementTest} fires the result for real.
 */
class TacticalFirePresetsTest {

    private static final ShipKey SHIP = new ShipKey(11L);
    private static final ShipKey ENEMY = new ShipKey(12L);
    private static final SessionKey SESSION = new SessionKey(31L, 1L);
    private static final StationRole TACTICAL = StationRoles.TACTICAL;
    private static final ModelVector EAST = new ModelVector(1, 0, 0);
    private static final ModelVector DOWN = new ModelVector(0, -1, 0);

    @Test
    @DisplayName("Fire aims the primary weapon along the axis it was built facing, not ship +Z")
    void fireAimsAlongTheMountsOwnForward() {
        Stub source = new Stub();
        source.weapon = Optional.of(5L);
        source.forwards.put(5L, EAST);

        TacticalFirePresets.Press press = TacticalFirePresets.weaponFire(source, SHIP);

        assertEquals(new TacticalFirePresets.Submit(
                StationCommandKinds.WEAPON_REQUEST_FIRE,
                new CommandTarget.OnComponent(new ComponentKey(5L)),
                new CommandPayload.WeaponFireRequestPayload(EAST)), press);
    }

    @Test
    @DisplayName("Launch names the seat's designation and aims the launcher along its own forward")
    void launchCarriesTheDesignationAndTheMountsForward() {
        Stub source = new Stub();
        source.launcher = Optional.of(7L);
        source.forwards.put(7L, DOWN);
        source.designated = Optional.of(ENEMY);

        TacticalFirePresets.Press press = TacticalFirePresets.launch(source, SESSION, SHIP, TACTICAL);

        assertEquals(new TacticalFirePresets.Submit(
                StationCommandKinds.LAUNCHER_REQUEST_LAUNCH,
                new CommandTarget.OnComponent(new ComponentKey(7L)),
                new CommandPayload.LauncherFireRequestPayload(Optional.of(new TargetRef(ENEMY)), DOWN)), press);
        assertEquals(SESSION, source.askedSession, "the designation asked for is the pressing seat's");
        assertEquals(TACTICAL, source.askedRole);
    }

    @Test
    @DisplayName("Launch with nothing designated is refused by name and submits nothing")
    void launchWithoutADesignationIsRefusedByName() {
        Stub source = new Stub();
        source.launcher = Optional.of(7L);
        source.forwards.put(7L, EAST);

        assertEquals(new TacticalFirePresets.Refused(TacticalFirePresets.NO_DESIGNATION),
                TacticalFirePresets.launch(source, SESSION, SHIP, TACTICAL));
    }

    @Test
    @DisplayName("a ship with no mount of the key's kind is refused by name")
    void missingMountsAreRefusedByName() {
        Stub source = new Stub();
        source.designated = Optional.of(ENEMY);

        assertEquals(new TacticalFirePresets.Refused(TacticalFirePresets.NO_WEAPON_MOUNT),
                TacticalFirePresets.weaponFire(source, SHIP));
        assertEquals(new TacticalFirePresets.Refused(TacticalFirePresets.NO_LAUNCHER_MOUNT),
                TacticalFirePresets.launch(source, SESSION, SHIP, TACTICAL));
    }

    @Test
    @DisplayName("ADR-0151: NULLSTAR fires every Nullstar launcher along its own forward, and only those")
    void nullstarLaunchesOnlyTheNullstarMounts() {
        Stub source = new Stub();
        source.weapon = Optional.of(5L);
        source.nullstars = java.util.List.of(9L);
        source.forwards.put(5L, EAST);
        source.forwards.put(9L, DOWN);

        assertEquals(java.util.List.of(new TacticalFirePresets.Submit(
                StationCommandKinds.WEAPON_REQUEST_FIRE,
                new CommandTarget.OnComponent(new ComponentKey(9L)),
                new CommandPayload.WeaponFireRequestPayload(DOWN))),
                TacticalFirePresets.nullstarLaunch(source, SHIP));
    }

    @Test
    @DisplayName("ADR-0151: NULLSTAR on a ship with no Nullstar launcher is refused by name")
    void nullstarWithoutAMountIsRefusedByName() {
        Stub source = new Stub();
        source.weapon = Optional.of(5L);
        source.forwards.put(5L, EAST);

        assertEquals(java.util.List.of(new TacticalFirePresets.Refused(TacticalFirePresets.NO_NULLSTAR_MOUNT)),
                TacticalFirePresets.nullstarLaunch(source, SHIP));
    }

    @Test
    @DisplayName("Issue #716: BARRAGE asks every Capital flak cannon for a Barrage, and never a single shot")
    void barrageAsksOnlyTheCapitalFlakCannons() {
        Stub source = new Stub();
        source.weapon = Optional.of(5L);
        source.capitalFlak = java.util.List.of(12L);
        source.forwards.put(5L, EAST);
        source.forwards.put(12L, DOWN);

        assertEquals(java.util.List.of(new TacticalFirePresets.Submit(
                StationCommandKinds.WEAPON_REQUEST_BARRAGE,
                new CommandTarget.OnComponent(new ComponentKey(12L)),
                new CommandPayload.WeaponFireRequestPayload(DOWN))),
                TacticalFirePresets.flakBarrage(source, SHIP));
        source.capitalFlak = java.util.List.of();
        assertEquals(java.util.List.of(new TacticalFirePresets.Refused(TacticalFirePresets.NO_BARRAGE_MOUNT)),
                TacticalFirePresets.flakBarrage(source, SHIP));
    }

    /** Answers only what the two keys ask; every other readout is empty. */
    private static final class Stub implements BridgeStatusSource {

        Optional<Long> weapon = Optional.empty();
        Optional<Long> launcher = Optional.empty();
        Optional<ShipKey> designated = Optional.empty();
        java.util.List<Long> nullstars = java.util.List.of();
        java.util.List<Long> capitalFlak = java.util.List.of();
        final Map<Long, ModelVector> forwards = new HashMap<>();
        SessionKey askedSession;
        StationRole askedRole;

        @Override
        public Optional<Long> primaryWeaponMountComponentKey(ShipKey ship) {
            return ship.equals(SHIP) ? weapon : Optional.empty();
        }

        @Override
        public Optional<Long> primaryLauncherMountComponentKey(ShipKey ship) {
            return ship.equals(SHIP) ? launcher : Optional.empty();
        }

        @Override
        public java.util.List<Long> nullstarMountComponentKeys(ShipKey ship) {
            return ship.equals(SHIP) ? nullstars : java.util.List.of();
        }

        @Override
        public java.util.List<Long> capitalFlakMountComponentKeys(ShipKey ship) {
            return ship.equals(SHIP) ? capitalFlak : java.util.List.of();
        }

        @Override
        public Optional<ModelVector> mountForward(ShipKey ship, long component) {
            return ship.equals(SHIP) ? Optional.ofNullable(forwards.get(component)) : Optional.empty();
        }

        @Override
        public Optional<ShipKey> designatedTarget(SessionKey session, ShipKey ship, StationRole role) {
            askedSession = session;
            askedRole = role;
            return ship.equals(SHIP) ? designated : Optional.empty();
        }

        @Override
        public Optional<int[]> engineeringStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<Long> primaryReactorComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<int[]> helmStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<int[]> tacticalStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<int[]> viewportStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public dev.voidcraft.model.viewscreen.ViewscreenFeed viewscreenFeed(ShipKey ship, BlockCell viewscreenCell,
                Optional<dev.voidcraft.model.viewscreen.ViewerSelection> saved) {
            throw new UnsupportedOperationException("not asked by a fire key");
        }

        @Override
        public dev.voidcraft.model.viewscreen.ViewerStatus viewerStatus(ShipKey ship) {
            throw new UnsupportedOperationException("not asked by a fire key");
        }

        @Override
        public Optional<Long> primaryPointDefenseMountComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<Long> primarySensorArrayComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public int shipAlertLevel(ShipKey ship) {
            return 0;
        }

        @Override
        public Optional<Long> nextDesignationToken(SessionKey session, ShipKey ship, StationRole role) {
            return Optional.empty();
        }
    }
}
