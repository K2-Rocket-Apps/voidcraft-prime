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
 * Issue #276 (tractor T4): what each Tractor page key asks for, decided on the server from the id alone.
 * The ids themselves are pinned by {@code TacticalButtonIdTest}; this proves each one means its own slot
 * and key, names the seat's own emitter and nothing else, aims at the pressing seat's own designation and
 * never another seat's, and steps the emitter's committed strength.
 */
class TacticalTractorButtonsTest {

    private static final ShipKey SHIP = new ShipKey(11L);
    private static final ShipKey ENEMY = new ShipKey(12L);
    private static final SessionKey GUNNER = new SessionKey(31L, 1L);
    private static final SessionKey OTHER_SEAT = new SessionKey(32L, 1L);
    private static final StationRole TACTICAL = StationRoles.TACTICAL;

    @Test
    @DisplayName("each mode key asks its own slot's emitter for its own mode, aimed down the axis with no designation")
    void modeKeysNameTheirSlotAndMode() {
        Stub source = new Stub();
        source.emitters = List.of(40L, 41L);
        for (int slot = 1; slot <= TacticalTractorButtons.SLOTS; slot++) {
            long emitter = 39L + slot;
            for (TacticalTractorButtons.Key key : List.of(TacticalTractorButtons.Key.HOLD,
                    TacticalTractorButtons.Key.PULL, TacticalTractorButtons.Key.PUSH,
                    TacticalTractorButtons.Key.RELEASE, TacticalTractorButtons.Key.TOW,
                    TacticalTractorButtons.Key.DOCK)) {
                assertEquals(Optional.of(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_MODE,
                        new CommandTarget.OnComponent(new ComponentKey(emitter)),
                        new CommandPayload.TractorModePayload(key.mode().orElseThrow(), TractorAim.BORESIGHT))),
                        press(source, TacticalTractorButtons.id(slot, key), GUNNER), "T" + slot + " " + key);
            }
        }
    }

    @Test
    @DisplayName("an engage aims at the pressing seat's own designation, and never at another seat's")
    void anEngageUsesOnlyThePressingSeatsDesignation() {
        Stub source = new Stub();
        source.emitters = List.of(40L);
        source.designations.put(GUNNER, ENEMY);

        assertEquals(new CommandPayload.TractorModePayload(TractorMode.PULL, TractorAim.DESIGNATED),
                payload(press(source, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.PULL), GUNNER)),
                "the gunner's own designation");
        assertEquals(new CommandPayload.TractorModePayload(TractorMode.PULL, TractorAim.BORESIGHT),
                payload(press(source, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.PULL), OTHER_SEAT)),
                "another seat's press cannot spend the gunner's designation: it aims down the axis");
    }

    @Test
    @DisplayName("a strength key is a step of a tenth, which the server applies to the setting it finds when the"
            + " command drains")
    void strengthKeysAreSteps() {
        Stub source = new Stub();
        source.emitters = List.of(40L, 41L);

        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_STRENGTH,
                new CommandTarget.OnComponent(new ComponentKey(41L)),
                new CommandPayload.TractorStrengthPayload(-100, true)),
                press(source, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.WEAKER), GUNNER).orElseThrow());
        assertEquals(new CommandPayload.TractorStrengthPayload(100, true),
                payload(press(source, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.STRONGER), GUNNER)),
                "the step does not depend on a setting the client never knew");
    }

    @Test
    @DisplayName("a tow length key is a five metre step, which the server applies to the setting it finds")
    void towLengthKeysAreSteps() {
        Stub source = new Stub();
        source.emitters = List.of(40L, 41L);

        assertEquals(new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_LENGTH,
                new CommandTarget.OnComponent(new ComponentKey(41L)),
                new CommandPayload.TractorLengthPayload(-50, true)),
                press(source, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.SHORTER), GUNNER).orElseThrow());
        assertEquals(new CommandPayload.TractorLengthPayload(50, true),
                payload(press(source, TacticalTractorButtons.id(1, TacticalTractorButtons.Key.LONGER), GUNNER)));
        source.emitters = List.of(40L);
        assertEquals(Optional.of(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER)),
                press(source, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.LONGER), GUNNER));
    }

    @Test
    @DisplayName("a key for a slot the ship has no emitter in is refused by name, and other ids are not tractor keys")
    void aMissingSlotIsRefusedAndOtherIdsAreNotKeys() {
        Stub source = new Stub();
        source.emitters = List.of(40L);
        assertEquals(Optional.of(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER)),
                press(source, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.HOLD), GUNNER));
        assertEquals(Optional.of(new TacticalFirePresets.Refused(TractorPresets.NO_TRACTOR_EMITTER)),
                press(source, TacticalTractorButtons.id(2, TacticalTractorButtons.Key.STRONGER), GUNNER));
        for (int id : new int[] {TacticalTractorButtons.FIRST + 1, TacticalTractorButtons.LOWEST - 1, 0, 37, -1}) {
            assertEquals(Optional.empty(), press(source, id, GUNNER), id + " is not a tractor key");
        }
        assertThrows(IllegalArgumentException.class,
                () -> TacticalTractorButtons.id(3, TacticalTractorButtons.Key.HOLD), "no third emitter block");
    }

    private static Optional<TacticalFirePresets.Press> press(Stub source, int id, SessionKey seat) {
        return TacticalTractorButtons.pressFor(id, source, seat, SHIP, TACTICAL);
    }

    private static CommandPayload payload(Optional<TacticalFirePresets.Press> press) {
        return ((TacticalFirePresets.Submit) press.orElseThrow()).payload();
    }

    /** Answers only what the tractor keys ask; every other readout is empty. */
    private static final class Stub implements BridgeStatusSource {

        List<Long> emitters = List.of();
        java.util.Map<SessionKey, ShipKey> designations = new java.util.HashMap<>();

        @Override
        public Optional<Long> tractorEmitterComponentKey(ShipKey ship, int slot) {
            return ship.equals(SHIP) && slot >= 1 && slot <= emitters.size()
                    ? Optional.of(emitters.get(slot - 1))
                    : Optional.empty();
        }

        @Override
        public Optional<ShipKey> designatedTarget(SessionKey session, ShipKey ship, StationRole role) {
            // Each seat's own designation, and nobody else's: the answer is keyed by the asking session.
            return ship.equals(SHIP) ? Optional.ofNullable(designations.get(session)) : Optional.empty();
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
