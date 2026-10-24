package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a tractor key submits (ADR-0072 D8, issue #275). Literal envelope bodies, as
 * {@code TacticalFirePresetsTest} asserts the fire keys', because a console and a scripted crew build
 * nothing else; {@code TractorAuthorityTest} submits the result through the real pipeline.
 */
class TractorPresetsTest {

    private static final ShipKey SHIP = new ShipKey(11L);
    private static final ShipKey ENEMY = new ShipKey(12L);
    private static final SessionKey SESSION = new SessionKey(31L, 1L);
    private static final StationRole TACTICAL = StationRoles.TACTICAL;

    @Test
    @DisplayName("an engage aims at the seat's designation when it has one, and names no ship")
    void anEngageWithADesignationIsDesignated() {
        Stub source = new Stub();
        source.emitters = List.of(40L, 41L);
        source.designated = Optional.of(ENEMY);

        assertEquals(new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_MODE,
                new CommandTarget.OnComponent(new ComponentKey(41L)),
                new CommandPayload.TractorModePayload(TractorMode.PULL, TractorAim.DESIGNATED)),
                TractorPresets.mode(source, SESSION, SHIP, TACTICAL, 2, TractorMode.PULL));
        assertEquals(SESSION, source.askedSession, "the seat's own designation is the one consulted");
        assertEquals(TACTICAL, source.askedRole);
    }

    @Test
    @DisplayName("an engage with nothing designated aims down the emitter's own axis")
    void anEngageWithoutADesignationIsBoresight() {
        Stub source = new Stub();
        source.emitters = List.of(40L);

        for (TractorMode mode : List.of(TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH)) {
            assertEquals(new TacticalFirePresets.Submit(
                    StationCommandKinds.TRACTOR_SET_MODE,
                    new CommandTarget.OnComponent(new ComponentKey(40L)),
                    new CommandPayload.TractorModePayload(mode, TractorAim.BORESIGHT)),
                    TractorPresets.mode(source, SESSION, SHIP, TACTICAL, 1, mode));
        }
    }

    @Test
    @DisplayName("release needs no aim, even with a designation standing")
    void releaseIsNotAimed() {
        Stub source = new Stub();
        source.emitters = List.of(40L);
        source.designated = Optional.of(ENEMY);

        assertEquals(new CommandPayload.TractorModePayload(TractorMode.RELEASE, TractorAim.BORESIGHT),
                ((TacticalFirePresets.Submit) TractorPresets.mode(
                        source, SESSION, SHIP, TACTICAL, 1, TractorMode.RELEASE)).payload());
    }

    @Test
    @DisplayName("a slot the ship does not have is refused by name before anything is submitted")
    void aMissingSlotIsRefused() {
        Stub source = new Stub();
        source.emitters = List.of(40L);

        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER),
                TractorPresets.mode(source, SESSION, SHIP, TACTICAL, 2, TractorMode.HOLD));
        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER),
                TractorPresets.strength(source, SHIP, 2, 500));
    }

    @Test
    @DisplayName("strength is clamped into the emitter's own 100..1000 range")
    void strengthIsClamped() {
        Stub source = new Stub();
        source.emitters = List.of(40L);

        assertEquals(new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_STRENGTH,
                new CommandTarget.OnComponent(new ComponentKey(40L)),
                new CommandPayload.TractorStrengthPayload(600)),
                TractorPresets.strength(source, SHIP, 1, 600));
        assertEquals(new CommandPayload.TractorStrengthPayload(100),
                ((TacticalFirePresets.Submit) TractorPresets.strength(source, SHIP, 1, 0)).payload());
        assertEquals(new CommandPayload.TractorStrengthPayload(1000),
                ((TacticalFirePresets.Submit) TractorPresets.strength(source, SHIP, 1, 5_000)).payload());
    }

    @Test
    @DisplayName("strength steps are relative, a tenth each, and never more than the whole range at once")
    void strengthStepsAreRelative() {
        Stub source = new Stub();
        source.emitters = List.of(40L);

        assertEquals(new CommandPayload.TractorStrengthPayload(-200, true),
                ((TacticalFirePresets.Submit) TractorPresets.strengthStep(source, SHIP, 1, -2)).payload());
        assertEquals(new CommandPayload.TractorStrengthPayload(900, true),
                ((TacticalFirePresets.Submit) TractorPresets.strengthStep(source, SHIP, 1, 40)).payload());
        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER),
                TractorPresets.strengthStep(source, SHIP, 2, 1));
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.TractorStrengthPayload(950, true),
                "a step past the whole range is not a payload");
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.TractorStrengthPayload(50),
                "nor is a setting below the floor");
    }

    @Test
    @DisplayName("a tow length is sent in decimetres, a setting clamped into what a payload carries, a step relative")
    void towLengths() {
        Stub source = new Stub();
        source.emitters = List.of(40L);

        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_LENGTH,
                new CommandTarget.OnComponent(new ComponentKey(40L)), new CommandPayload.TractorLengthPayload(405)),
                TractorPresets.towLength(source, SHIP, 1, 40.5));
        assertEquals(new CommandPayload.TractorLengthPayload(3_000),
                ((TacticalFirePresets.Submit) TractorPresets.towLength(source, SHIP, 1, 1_000.0)).payload(),
                "the server clamps to the class's range; the payload only to what it can carry");
        assertEquals(new CommandPayload.TractorLengthPayload(-100, true),
                ((TacticalFirePresets.Submit) TractorPresets.towLengthStep(source, SHIP, 1, -2)).payload());
        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER),
                TractorPresets.towLength(source, SHIP, 2, 30.0));
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.TractorLengthPayload(0),
                "no setting is shorter than a decimetre");
        assertThrows(IllegalArgumentException.class, () -> new CommandPayload.TractorLengthPayload(-3_001, true));
    }

    /** Answers only what the tractor keys ask; every other readout is empty. */
    @Test
    @DisplayName("a master key orders every emitter on the seat's own ship, aimed at its designation when it has one")
    void aMasterKeyNamesTheShipAndTheAimOnly() {
        Stub source = new Stub();
        source.emitters = List.of(40L, 41L, 42L);
        source.designated = Optional.of(ENEMY);

        assertEquals(new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_MODE_ALL,
                new CommandTarget.OnShip(SHIP),
                new CommandPayload.TractorModePayload(TractorMode.HOLD, TractorAim.DESIGNATED)),
                TractorPresets.modeAll(source, SESSION, SHIP, StationRoles.OPERATIONS, TractorMode.HOLD));
        assertEquals(StationRoles.OPERATIONS, source.askedRole);

        source.designated = Optional.empty();
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.DOCK, TractorAim.BORESIGHT),
                ((TacticalFirePresets.Submit) TractorPresets.modeAll(
                        source, SESSION, SHIP, StationRoles.OPERATIONS, TractorMode.DOCK)).payload());
    }

    @Test
    @DisplayName("a master key on a ship with no emitter is refused by name")
    void aMasterKeyWithNoEmitterIsRefused() {
        assertEquals(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER),
                TractorPresets.modeAll(new Stub(), SESSION, SHIP, StationRoles.OPERATIONS, TractorMode.PULL));
    }

    private static final class Stub implements BridgeStatusSource {

        List<Long> emitters = List.of();
        Optional<ShipKey> designated = Optional.empty();
        SessionKey askedSession;
        StationRole askedRole;

        @Override
        public Optional<Long> tractorEmitterComponentKey(ShipKey ship, int slot) {
            return ship.equals(SHIP) && slot >= 1 && slot <= emitters.size()
                    ? Optional.of(emitters.get(slot - 1))
                    : Optional.empty();
        }

        @Override
        public Optional<ShipKey> designatedTarget(SessionKey session, ShipKey ship, StationRole role) {
            askedSession = session;
            askedRole = role;
            return ship.equals(SHIP) ? designated : Optional.empty();
        }

        @Override
        public Optional<Long> primaryWeaponMountComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<Long> primaryLauncherMountComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<dev.voidcraft.model.space.ModelVector> mountForward(ShipKey ship, long component) {
            return Optional.empty();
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
            throw new UnsupportedOperationException("not asked by a tractor key");
        }

        @Override
        public dev.voidcraft.model.viewscreen.ViewerStatus viewerStatus(ShipKey ship) {
            throw new UnsupportedOperationException("not asked by a tractor key");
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
