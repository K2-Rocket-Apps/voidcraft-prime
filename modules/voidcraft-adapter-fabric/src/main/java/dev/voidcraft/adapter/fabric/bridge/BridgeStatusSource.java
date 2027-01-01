package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.automation.WarpFollowReport;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerStatus;
import dev.voidcraft.model.viewscreen.ViewscreenFeed;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import java.util.Optional;

/**
 * The read-only status callback {@code voidcraft-bootstrap} supplies at server start.
 *
 * <p>This module may depend only on {@code voidcraft-model}, {@code voidcraft-contract}, and
 * {@code voidcraft-application} (ADR-0002 Decision D1): it cannot call a
 * {@code voidcraft-replication} projector or a {@code voidcraft-domain} system directly. Reading
 * status is therefore a callback the composition root implements — the same shape
 * {@link dev.voidcraft.application.station.StationGateway} uses for mutation, applied to reads.
 * Every method returns already-encoded, already-bounded integers; nothing here decodes a domain
 * type.
 *
 * <p>Encoded layouts are named by the {@code *_STATUS_*} index constants on the block-entity
 * classes that consume them, not here, so the encoding lives next to its one reader.
 */
public interface BridgeStatusSource {

    /**
     * Engineering's station status for one ship, encoded per
     * {@code BridgeStationBlockEntity.ENGINEERING_STATUS_SIZE}.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship has never been stepped
     */
    Optional<int[]> engineeringStatus(ShipKey ship);

    /**
     * The component this ship's Engineering console currently controls.
     *
     * <p>A first vertical slice controls one reactor per ship rather than offering a
     * multi-reactor selection UI; this is that reactor's identity.
     *
     * @param ship the ship
     * @return the component key value, empty when the ship has no reactor
     */
    Optional<Long> primaryReactorComponentKey(ShipKey ship);

    /**
     * Helm's station status for one ship, encoded per
     * {@code BridgeStationBlockEntity.HELM_STATUS_SIZE}.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship has never been stepped
     */
    Optional<int[]> helmStatus(ShipKey ship);

    /**
     * ENV-F9: Science's environment words, all zero without a working sensor array.
     *
     * @param ship the ship
     * @return {@code EnvironmentReadout.WORDS} words
     */
    default int[] scienceEnvironment(ShipKey ship) {
        return dev.voidcraft.model.environment.EnvironmentReadout.absentWords();
    }

    /**
     * Tactical's station status for one ship, encoded per
     * {@code BridgeStationBlockEntity.TACTICAL_STATUS_SIZE}.
     *
     * <p>Two fields: that the console has a ship to read at all, and that ship's alert level.
     * Everything else a Tactical seat sees is published to the seat rather than to the hull —
     * see {@code TacticalConsoleMenu}.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship's condition cannot be read
     */
    Optional<int[]> tacticalStatus(ShipKey ship);

    /**
     * The bounded external-view instrument status for one ship.
     *
     * @param ship the ship
     * @return the encoded status, empty when the ship has never been stepped
     */
    Optional<int[]> viewportStatus(ShipKey ship);

    /**
     * Resolves what one physical viewscreen shows: the ship's main viewer and the camera its view is
     * taken from (ADR-0078 D4).
     *
     * <p>The block entity first resolves its own ship and ship-local cell through
     * {@code StationGateway.siteOfPlacedBlock}; this callback then only searches that ship's
     * server-authoritative camera index and its one viewer selection. A client never supplies or
     * resolves either. When this run holds no selection for the ship yet and the tile saved one, the
     * saved selection is restored first, so a restart does not change what the screen shows.
     *
     * @param ship owning viewscreen ship
     * @param viewscreenCell viewscreen's ship-local cell
     * @param saved the selection the tile last showed and saved, empty for none
     * @return the viewer and its camera
     */
    ViewscreenFeed viewscreenFeed(ShipKey ship, BlockCell viewscreenCell, Optional<ViewerSelection> saved);

    /**
     * {@link #viewscreenFeed(ShipKey, BlockCell, Optional)} for a tile ticking in a known server tick, so a
     * source can resolve a ship's feed once per tick for all of its tiles rather than once per tile
     * (ADR-0083: a 48×27 wall is 1,296 tiles).
     *
     * @param ship owning viewscreen ship
     * @param viewscreenCell viewscreen's ship-local cell
     * @param saved the selection the tile last showed and saved, empty for none
     * @param tick the server tick the tile is ticking in
     * @return the viewer and its camera
     */
    default ViewscreenFeed viewscreenFeed(ShipKey ship, BlockCell viewscreenCell, Optional<ViewerSelection> saved,
            long tick) {
        return viewscreenFeed(ship, viewscreenCell, saved);
    }

    /**
     * The ship's main viewer as a console shows it (ADR-0078 D4): what it shows, tracking and zoom, and
     * what each hull sector's cameras can show. Carried on every console's status words, so any console
     * page can host the viewer's controls.
     *
     * @param ship the ship
     * @return the viewer's status
     */
    ViewerStatus viewerStatus(ShipKey ship);

    /**
     * The weapon mount Tactical's console fires, for a ship with more than one.
     *
     * <p>A first vertical slice fires one mount per ship rather than offering a mount-selection
     * UI, exactly as Engineering controls one reactor; see {@link #primaryReactorComponentKey}.
     *
     * @param ship the ship
     * @return the component key value, empty when the ship has no weapon mount
     */
    Optional<Long> primaryWeaponMountComponentKey(ShipKey ship);

    /**
     * The launcher mount Tactical's console fires, for a ship with more than one.
     *
     * @param ship the ship
     * @return the component key value, empty when the ship has no launcher mount
     */
    Optional<Long> primaryLauncherMountComponentKey(ShipKey ship);

    /**
     * The point-defense mount Tactical's console sets the mode of, for a ship with more than one.
     *
     * @param ship the ship
     * @return the component key value, empty when the ship has no point-defense mount
     */
    Optional<Long> primaryPointDefenseMountComponentKey(ShipKey ship);

    /**
     * The sensor array Science's console commands the mode of, for a ship with more than one.
     *
     * @param ship the ship
     * @return the component key value, empty when the ship has no sensor array
     */
    Optional<Long> primarySensorArrayComponentKey(ShipKey ship);

    /**
     * The ship-wide alert severity ordinal a console's light should show, for a console whose
     * role has no per-role status array of its own (Tactical, Science, Captain, Damage Control):
     * their live detail travels the {@code voidcraft:bridge_readout} channel instead, but the
     * physical light is ordinary block-state replication to every nearby player, crew or not, so
     * it is read here exactly like {@code ENG_IDX_SHIP_ALERT}/{@code HELM_IDX_SHIP_ALERT} are.
     *
     * @param ship the ship
     * @return the {@code AlertLevel} ordinal; nominal (0) for a ship never stepped, never absent
     */
    int shipAlertLevel(ShipKey ship);

    /**
     * The contact a Tactical seat's "next target" control designates: the seat's own next contact
     * after the one it currently has designated, in its own token order, wrapping round.
     *
     * <p>Issue #162's designation surface. Nothing here designates anything: the answer is only the
     * raw value of a token this seat already holds, which the console then submits as an ordinary
     * {@code targeting.select_target} command through the station pipeline, where stage 9 decides
     * whether the seat has actually earned it. Only contacts the seat could designate at all — still
     * plotted, and scanned past {@code NONE}, the two things {@code TargetSolutionService} requires —
     * are offered, and only from the knowledge of the seat at this console's ship and role, the check
     * {@code ObserverDirectory.ofLedger} makes, so the control never steps onto a contact the
     * pipeline would refuse on sight.
     *
     * @param session the seat's station session
     * @param ship the ship the pressed console belongs to
     * @param role the pressed console's role
     * @return the next contact token value, empty when the seat holds no designatable contact
     */
    Optional<Long> nextDesignationToken(SessionKey session, ShipKey ship, StationRole role);

    /**
     * What a Tactical seat aims at on the contact it designates, and the parts of it the seat was told of (plan 3.1,
     * ADR-0191). The Target page's aim keys select from this alone.
     *
     * @param token the seat's own token for the contact it designates
     * @param aim the aim its designation names
     * @param parts the indices of the parts its own analysis resolved on that contact
     */
    record AimState(long token, dev.voidcraft.model.targeting.AimSpec aim, java.util.List<Integer> parts) {
        public AimState {
            java.util.Objects.requireNonNull(aim, "aim");
            parts = java.util.List.copyOf(parts);
        }
    }

    /**
     * Science's view of the contact its ship's Tactical designates: its own token for it, the part it marked, and
     * the parts its own analysis resolved (plan 3.1).
     *
     * @param token Science's own token for the contact
     * @param marked the index of the part it marked, empty with no mark
     * @param parts the indices of the parts its own analysis resolved
     */
    record MarkState(long token, java.util.OptionalInt marked, java.util.List<Integer> parts) {
        public MarkState {
            java.util.Objects.requireNonNull(marked, "marked");
            parts = java.util.List.copyOf(parts);
        }
    }

    /**
     * @param session the pressing seat
     * @param ship its ship
     * @param role its role
     * @return the seat's aim state, empty when it designates nothing it still holds
     */
    default Optional<AimState> aimState(SessionKey session, ShipKey ship, StationRole role) {
        return Optional.empty();
    }

    /**
     * @param session the pressing Science seat
     * @param ship its ship
     * @return its view of the ship's target, empty when no Tactical seat aboard designates a contact Science holds
     */
    default Optional<MarkState> markState(SessionKey session, ShipKey ship) {
        return Optional.empty();
    }

    /** The issuing Science seat's own survey feedback. Never read from a shared console data array. */
    default Optional<dev.voidcraft.model.sensor.ScanFocusReadout> scanFocus(SessionKey session, ShipKey ship) {
        return Optional.empty();
    }

    /**
     * The direction a mount was built facing, in its ship's own space (Issue #235).
     *
     * <p>Tactical's fire and launch keys aim each mount along the axis it was placed on, the same
     * rule {@code /voidcraftdev fire} applies (ADR-0055 D2). A console that aimed every mount along
     * ship {@code +Z} had every mount facing any other way refused as out of arc.
     *
     * @param ship the ship
     * @param component the mount's component key value
     * @return the mount's authored forward, empty when the ship holds no such component
     */
    Optional<ModelVector> mountForward(ShipKey ship, long component);

    /**
     * The ship this seat has designated, while the seat can still see it (Issue #235).
     *
     * <p>Read from the seat's own knowledge: the designation is an observer-scoped contact token,
     * and it resolves to a ship only through a contact the seat still has plotted. A designation
     * whose track the seat has lost aims at nothing, exactly as {@code IffAssessor} already treats it.
     *
     * @param session the seat's session
     * @param ship the ship the seat crews
     * @param role the seat's role
     * @return the designated ship, empty when the seat has designated nothing it can still see
     */
    Optional<ShipKey> designatedTarget(SessionKey session, ShipKey ship, StationRole role);

    /**
     * The same contact in another seat's own picture (ADR-0141 D5): the ship computer reads one picture, and an order
     * it carries out through the speaker's own console names that contact by the console's token instead.
     *
     * <p>Answered only when both seats hold the contact now: a seat is never handed a token for a ship its own sensors
     * do not show, so this discloses nothing either seat has not been told. Neither the ship nor her key leaves the
     * server.
     *
     * @param from the seat whose token it is
     * @param token the contact token in that seat's picture
     * @param to the seat that will act
     * @return the acting seat's token for the same contact, empty when either does not hold it
     */
    default Optional<Long> sameContact(SessionKey from, long token, SessionKey to) {
        return Optional.empty();
    }


    /**
     * The contact a Helm seat's "Next contact" key selects as its navigation target (Issue #283):
     * the seat's own next contact it can navigate by — still plotted, and classified far enough that
     * its position was disclosed to the seat — after the one it has selected, wrapping round.
     *
     * <p>Tactical's {@link #nextDesignationToken} in NAVIGATION's terms, and the same rule: the answer
     * is only the raw value of a token this seat already holds, which the console submits as an
     * ordinary {@code nav.set_target} command, and the pipeline's stage 9 still decides it.
     *
     * @param session the seat's station session
     * @param ship the ship the pressed console belongs to
     * @param role the pressed console's role
     * @return the next token value, empty when the seat can navigate by nothing
     */
    default Optional<Long> nextNavTargetToken(SessionKey session, ShipKey ship, StationRole role) {
        return Optional.empty();
    }

    /**
     * Where a ship is, in world space: what the Helm's Mark Here key puts in the waypoint keypad.
     *
     * @param ship the ship
     * @return her position ({@code WaypointGeometry.shipPosition}), empty before her first sample
     */
    default Optional<dev.voidcraft.model.space.WorldPoint> shipPosition(ShipKey ship) {
        return Optional.empty();
    }

    /**
     * The weapon mount in one slot, by the one numbering the readiness report labels its rows with
     * (W1 is slot 1). A console's per-mount Fire key names a slot; this is the mount it fires.
     *
     * @param ship the ship
     * @param slot the slot, 1-based
     * @return the mount's component key, empty when the ship has no such slot
     */
    default Optional<Long> weaponMountComponentKey(ShipKey ship, int slot) {
        return slot == 1 ? primaryWeaponMountComponentKey(ship) : Optional.empty();
    }

    /**
     * Every Nullstar launcher mount on one ship, in weapon-slot order: what the Tactical console's
     * dedicated NULLSTAR key launches, and the only console key that does (ADR-0151). Nullstar mounts
     * belong to no weapon bank, so no bank, FIRE ALL or ENGAGE ALL press ever names one.
     *
     * @param ship the ship
     * @return the mounts' component keys, empty when the ship carries none
     */
    default java.util.List<Long> nullstarMountComponentKeys(ShipKey ship) {
        return java.util.List.of();
    }

    /**
     * Every Capital flak cannon on one ship, in weapon-slot order (Issue #716): what the Tactical console's
     * dedicated BARRAGE key fires a Barrage from. Light and Standard cannons have no Barrage and are not listed.
     *
     * @param ship the ship
     * @return the cannons' component keys, empty when the ship carries none
     */
    default java.util.List<Long> capitalFlakMountComponentKeys(ShipKey ship) {
        return java.util.List.of();
    }

    /**
     * The launcher in one slot (L1 is slot 1), by the readiness report's numbering.
     *
     * @param ship the ship
     * @param slot the slot, 1-based
     * @return the launcher's component key, empty when the ship has no such slot
     */
    default Optional<Long> launcherMountComponentKey(ShipKey ship, int slot) {
        return slot == 1 ? primaryLauncherMountComponentKey(ship) : Optional.empty();
    }

    /**
     * The tractor emitter in one slot (T1 is slot 1), by component-key order (ADR-0072).
     *
     * @param ship the ship
     * @param slot the slot, 1-based
     * @return the emitter's component key, empty when the ship has no such slot
     */
    default Optional<Long> tractorEmitterComponentKey(ShipKey ship, int slot) {
        return Optional.empty();
    }

    /**
     * Every weapon slot whose mount would fire right now, by the same pure check the fire path runs
     * against committed state — what "Fire all" fires.
     *
     * @param ship the ship
     * @return the ready slots, ascending
     */
    default java.util.List<Integer> readyWeaponSlots(ShipKey ship) {
        return primaryWeaponMountComponentKey(ship).isPresent() ? java.util.List.of(1) : java.util.List.of();
    }

    /**
     * Every reactor an Engineering console can select, in a stable order (Issue #272, ADR-0071).
     *
     * @param ship the ship
     * @return the reactors' component keys; the primary reactor alone when a source knows no other
     */
    default java.util.List<Long> reactorComponentKeys(ShipKey ship) {
        return primaryReactorComponentKey(ship).map(java.util.List::of).orElse(java.util.List.of());
    }

    /**
     * Engineering's station status for one selected reactor, encoded as {@link #engineeringStatus}.
     *
     * @param ship the ship
     * @param reactor the selected reactor's component key
     * @return the encoded status, empty when the ship has never been stepped or has no such reactor
     */
    default Optional<int[]> engineeringStatus(ShipKey ship, long reactor) {
        return engineeringStatus(ship);
    }

    /** Whether automatic Nullstar fire is enabled for this ship. */
    default boolean engageNullstarEnabled(ShipKey ship) {
        return false;
    }

    /**
     * ENGAGE ALL's state for one ship, as its Tactical console shows it (ADR-0087).
     *
     * @param ship the ship
     * @return the state; never engaged for a source that knows no automation
     */
    default EngageAllWords.Status engageStatus(ShipKey ship) {
        return EngageAllWords.Status.NEVER;
    }

    /**
     * What one ship's PURSUE or ENGAGE ALL follow through warp does or why it does not, as her Tactical consoles show
     * it (ADR-0187 D18).
     *
     * @param ship the ship
     * @return the report, {@link WarpFollowReport#NONE} with nothing to say
     */
    default WarpFollowReport warpFollow(ShipKey ship) {
        return WarpFollowReport.NONE;
    }

    /**
     * Every sensor array a Science console can select, in a stable order (Issue #272, ADR-0071): every array but the
     * fire-control arrays, whose mode is Tactical's (ADR-0192).
     *
     * @param ship the ship
     * @return the arrays' component keys; the primary array alone when a source knows no other
     */
    default java.util.List<Long> sensorArrayComponentKeys(ShipKey ship) {
        return primarySensorArrayComponentKey(ship).map(java.util.List::of).orElse(java.util.List.of());
    }

    /**
     * Every fire-control array a Tactical console's fire-control keys command, in a stable order (ADR-0192): the
     * arrays Science's {@link #sensorArrayComponentKeys} leaves out.
     *
     * @param ship the ship
     * @return the arrays' component keys, empty when a source knows none
     */
    default java.util.List<Long> fireControlArrayComponentKeys(ShipKey ship) {
        return java.util.List.of();
    }

    /**
     * The ship's fire-control arrays in one word: how many, and the mode they share (ADR-0192).
     *
     * @param ship the ship
     * @return a {@link FireControlStatusWord} word; 0 when a source knows none
     */
    default int fireControlStatusWord(ShipKey ship) {
        return 0;
    }
}
