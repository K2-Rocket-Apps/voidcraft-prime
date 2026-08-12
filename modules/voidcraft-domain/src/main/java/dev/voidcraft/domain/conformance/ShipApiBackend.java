package dev.voidcraft.domain.conformance;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * One adapter, plus the few fixture facts a contract check cannot discover for itself.
 *
 * <p>Issue #7 requires the same suite to run against the deterministic fake and against a live
 * Valkyrien Skies server. Those two backends cannot be set up the same way — ADR-0001 found no
 * public API to create a ship, and ADR-0005 confirmed against a running server that a ship exists
 * because a player used the assembler — so the suite cannot build its own fixture. What it can do is
 * be told where the fixture is and then assert the contract against it identically on both.
 *
 * <p>The line this interface draws is deliberate: it hands over <b>ports and coordinates</b>, never
 * outcomes. Nothing here lets a backend tell the suite what an answer should be. A backend that
 * points at the wrong cell fails the checks; a backend that could declare its own expected results
 * would be grading its own homework, which is the failure mode a shared contract suite exists to
 * prevent.
 *
 * <p><b>Capabilities are optional and their absence is reported, never hidden.</b> A live server
 * cannot be asked for a scaled ship on demand, and a headless fixture has no player standing at a
 * station. Those checks return {@link CheckOutcome#SKIPPED} with the reason attached rather than
 * quietly passing — {@code AGENTS.md} prohibits a hard-coded demo success path, and a check that
 * silently vanishes on the live backend is exactly that.
 */
public interface ShipApiBackend {

    /** Identifies this backend in the report, e.g. {@code fake} or {@code valkyrien-skies}. */
    String name();

    ShipDirectory directory();

    ShipStatePort state();

    ShipBlockPort blocks();

    ShipLocatorPort locator();

    ShipPhysicsPort physics();

    ShipProximityPort proximity();

    ShipLifecyclePort lifecycle();

    /** The ship every check runs against. */
    ShipHandle fixtureShip();

    /** A cell of {@link #fixtureShip()} that holds a block. */
    BlockCell occupiedCell();

    /**
     * A cell inside the fixture ship's chunk claim that holds nothing.
     *
     * <p>ADR-0006 D6's claim-is-not-occupancy check needs one of these, and it is the check most
     * likely to catch a real adapter treating a chunk-claim lookup as a hit.
     */
    BlockCell vacantCellInsideClaim();

    /** The server tick the backend is currently on. */
    TickStamp currentTick();

    /**
     * A frame version strictly greater than any this backend has already published for the fixture
     * ship, so the suite's own publishes cannot collide with a running tick driver's.
     */
    long nextFrameVersion();

    /** A key no ship holds. Fabricated by default; a backend may override if it mints keys densely. */
    default ShipKey unknownShipKey() {
        return new ShipKey(Long.MAX_VALUE);
    }

    /** An actor standing on {@link #stationCell()}, when the fixture has one. */
    default Optional<ActorKey> stationedActor() {
        return Optional.empty();
    }

    /** The cell {@link #stationedActor()} is standing on or beside. */
    default BlockCell stationCell() {
        return occupiedCell();
    }

    /** An actor that is not on this ship at all, when the fixture can produce one. */
    default Optional<ActorKey> absentActor() {
        return Optional.empty();
    }

    /**
     * A ship whose scale is not exactly one, when the backend can produce one.
     *
     * <p>ADR-0006 D3 refuses these with {@code UNSUPPORTED_SHIP_SCALE} and D3's containment is the
     * rule a reviewer already found to be dead code once. On the live backend it is normally absent,
     * and the report says so.
     */
    default Optional<ShipHandle> scaledShip() {
        return Optional.empty();
    }

    /**
     * Whether a physics result is queued in the fixture ship's bridge right now.
     *
     * <p>Two checks — that a stale handle drains nothing, and that a drain reports a bounded summary
     * — assert what happens to a queued result. Against an <b>empty</b> ring they assert
     * {@code 0 == 0} and cannot fail: a reviewer proved exactly that by deleting the handle guard in
     * {@code ShipPhysicsBridge} and watching all 45 rows still pass, while the bridge's own suite
     * caught it. A backend that can guarantee a queued result says so here, and those checks then
     * additionally require the ring to have been non-empty.
     *
     * <p>The fake produces one synchronously. The live adapter cannot — its results arrive from the
     * engine's physics thread — so the harness arranges it instead, by pausing its tick driver's
     * drain for a moment before running the suite.
     */
    default boolean physicsResultIsPending() {
        return false;
    }

    /**
     * A dimension this backend really has, that the fixture ship is not in.
     *
     * <p>Distinct from a fabricated one. A check that queries a dimension which does not exist is
     * answered "no ship" by any adapter that maps a {@link DimensionKey} to a level at all, so it
     * cannot catch the bug it is written for: an adapter that ignores the dimension when the
     * dimension is <b>real</b>.
     */
    default Optional<DimensionKey> otherRealDimension() {
        return Optional.empty();
    }
}
