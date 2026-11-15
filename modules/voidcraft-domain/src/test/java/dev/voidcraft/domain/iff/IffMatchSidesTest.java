package dev.voidcraft.domain.iff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #314: inside a match, IFF's allegiance is the ship's side. Two ships of one side read FRIENDLY both ways with
 * nobody seated aboard either, the scoreboard is not read for a match ship, and a hit between allies is never
 * remembered as an attack. Outside a match {@code IffAssessorTest} pins the behaviour, unchanged.
 */
class IffMatchSidesTest {

    private static final ShipKey A1 = SweepFixtures.OBSERVER_SHIP;
    private static final ShipKey A2 = SweepFixtures.ALLY_SHIP;
    private static final ShipKey B1 = SweepFixtures.TARGET_SHIP;
    private static final ShipKey OUTSIDER = new ShipKey(900L);

    private final SweepFixtures.World fixture = new SweepFixtures.World();
    private final LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
    private final Map<ActorKey, String> teams = new HashMap<>();
    private final MatchSideRegistry sides = new MatchSideRegistry();
    private final IffAssessor iff = new IffAssessor(fixture.ledger, locks, new TargetDesignationRegistry(),
            () -> Map.copyOf(teams), sides, IffTuning.DEFAULTS);

    private void match() {
        sides.assignShip(A1, new SideId("A"));
        sides.assignShip(A2, new SideId("A"));
        sides.assignShip(B1, new SideId("B"));
    }

    private IffRelation assess(ShipKey target, ShipKey observer, long tick) {
        iff.refresh(new TickStamp(tick));
        return iff.assess(target, observer);
    }

    @Test
    @DisplayName("two bot-crewed allies with nobody seated read FRIENDLY both ways; the other side HOSTILE")
    void alliesAreFriendlyWithNobodySeated() {
        match();
        assertEquals(0, fixture.ledger.all().size(), "no player, no seat: allegiance comes from the ship alone");
        assertEquals(IffRelation.FRIENDLY, assess(A2, A1, 1L));
        assertEquals(IffRelation.FRIENDLY, assess(A1, A2, 1L));
        assertEquals(IffRelation.HOSTILE, assess(B1, A1, 1L), "the other side is the enemy before it does anything");
        assertEquals(IffRelation.HOSTILE, assess(A1, B1, 1L));
        assertEquals(IffRelation.NEUTRAL, assess(OUTSIDER, A1, 1L), "a ship outside the match has no side");
    }

    @Test
    @DisplayName("an ally's lock or stray round does not make her hostile, and the round is not remembered")
    void alliedConductNeverReadsHostile() {
        match();
        iff.onDamageSubmitted(IffAssessorTest.shot(A2, A1), new TickStamp(1L));
        assertEquals(0, iff.rememberedAttacks(), "friendly fire is refused, never return fire's business");
        ObserverContext seat = SweepFixtures.observer(5L, A2, SweepFixtures.tactical());
        fixture.ledger.register(seat);
        locks.put(new LockRecord(seat.id(), A1, new ContactToken(7L), new LockCycle(LockState.LOCKED, 1000, 0, 0),
                0, 0, Optional.empty(), LockCause.PROGRESS, new TickStamp(1L), new TickStamp(1L), 1L));
        assertEquals(IffRelation.FRIENDLY, assess(A2, A1, 1L));
        iff.onDamageSubmitted(IffAssessorTest.shot(B1, A1), new TickStamp(2L));
        assertEquals(IffRelation.HOSTILE, assess(B1, A1, 2L), "the enemy's hit is remembered as before");
    }

    @Test
    @DisplayName("inside a match the scoreboard is a mirror: shared teams across sides are not friendly")
    void theScoreboardIsNotReadForMatchShips() {
        ObserverContext ours = SweepFixtures.observer(1L, A1, SweepFixtures.tactical());
        ObserverContext theirs = SweepFixtures.observer(2L, B1, SweepFixtures.tactical());
        ObserverContext outside = SweepFixtures.observer(3L, OUTSIDER, SweepFixtures.tactical());
        fixture.ledger.register(ours);
        fixture.ledger.register(theirs);
        fixture.ledger.register(outside);
        teams.put(ours.actor(), "blue");
        teams.put(theirs.actor(), "blue");
        teams.put(outside.actor(), "blue");
        assertEquals(IffRelation.FRIENDLY, assess(B1, A1, 1L), "before the match, the scoreboard decides");
        match();
        assertEquals(IffRelation.HOSTILE, assess(B1, A1, 2L));
        assertNotEquals(IffRelation.FRIENDLY, assess(OUTSIDER, A1, 2L));
        assertNotEquals(IffRelation.FRIENDLY, assess(A1, OUTSIDER, 2L));
        sides.clear();
        assertEquals(IffRelation.FRIENDLY, assess(B1, A1, 3L), "and decides again once the match is reset");
    }
}
